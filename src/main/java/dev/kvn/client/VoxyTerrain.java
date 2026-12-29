package dev.kvn.client;

import com.mojang.logging.LogUtils;
import dev.kvn.KvnMod;
import dev.kvn.TerrainUpdate;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;

/** Import real section snapshots into the optional Voxy cache, never into the live client level. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class VoxyTerrain {
    private record Pending(long readyAt,int retries) {}
    private static final LinkedHashMap<ChunkPos,Pending> pending = new LinkedHashMap<>();
    private static Method worldId, ingest, ingestChunk;
    private static boolean unavailable;

    private static boolean ready() {
        if (unavailable || !VoxyView.active()) return false;
        if (ingest != null) return true;
        try {
            var id = Class.forName("me.cortex.voxy.commonImpl.WorldIdentifier");
            var service = Class.forName("me.cortex.voxy.common.world.service.VoxelIngestService");
            worldId = id.getMethod("of", Level.class);
            ingestChunk = service.getMethod("tryAutoIngestChunk",LevelChunk.class);
            ingest = service.getMethod("rawIngest",id,LevelChunkSection.class,int.class,int.class,int.class,
                    DataLayer.class,DataLayer.class);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            disable(e);
            return false;
        }
    }

    private static void disable(Throwable e) {
        unavailable = true;
        pending.clear();
        LogUtils.getLogger().warn("Voxy live updates unavailable, keeping normal chunk rendering",e);
    }

    public static void receive(TerrainUpdate update) {
        var level = Minecraft.getInstance().level;
        if (level == null || !update.dimension().equals(level.dimension().location()) || !ready()) return;
        var pos = update.pos();
        if (level.isOutsideBuildHeight(pos.minBlockY())) return;
        var buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(update.data()));
        try {
            var section = new LevelChunkSection(level.registryAccess().registryOrThrow(Registries.BIOME));
            section.read(buf);
            var block = readLight(buf);
            var sky = readLight(buf);
            ingest.invoke(null,worldId.invoke(null,level),section,pos.x(),pos.y(),pos.z(),block,sky);
        } catch (ReflectiveOperationException | LinkageError e) {
            disable(e);
        } finally {
            buf.release();
        }
    }

    private static DataLayer readLight(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) return null;
        byte[] bytes = new byte[2048];
        buf.readBytes(bytes);
        return new DataLayer(bytes);
    }

    // Cache both ends of the video link, including chunks received before
    // Voxy starts rendering. Wait for light and never hold a chunk reference.
    @SubscribeEvent public static void loaded(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ClientLevel level) || unavailable || !ModList.get().isLoaded("voxy")) return;
        var pos = event.getChunk().getPos();
        pending.remove(pos);
        pending.put(pos,new Pending(level.getGameTime()+3,0));
        if (pending.size()>6144) pending.pollFirstEntry();
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel) pending.clear();
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        pending.clear();
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var level = Minecraft.getInstance().level;
        if (pending.isEmpty() || level == null || !ready()) return;
        int budget=pending.size()>96 ? 9 : 5;
        int scans=budget*3;
        while (budget>0 && scans-->0 && !pending.isEmpty()) {
            var work=pending.firstEntry().getValue();
            if (work.readyAt()>level.getGameTime()) break;
            var pos = pending.pollFirstEntry().getKey();
            var chunk = level.getChunkSource().getChunkNow(pos.x,pos.z);
            if (chunk == null) continue;
            // A chunk packet can arrive long before its light task runs. Ingesting
            // it then persistently bakes a dark column into the distant terrain.
            if (!lit(level,chunk)) {
                // A missing layer in a custom dimension must not keep the queue busy forever.
                if (work.retries()<40) pending.put(pos,new Pending(level.getGameTime()+3,work.retries()+1));
                continue;
            }
            budget--;
            try {
                ingestChunk.invoke(null,chunk);
            } catch (ReflectiveOperationException | LinkageError e) {
                disable(e);
                return;
            }
        }
    }

    private static boolean lit(ClientLevel level, LevelChunk chunk) {
        var sky=level.getLightEngine().getLayerListener(LightLayer.SKY);
        var block=level.getLightEngine().getLayerListener(LightLayer.BLOCK);
        var sections=chunk.getSections();
        for (int i=0;i<sections.length;i++) {
            if (sections[i].hasOnlyAir()) continue;
            var pos=SectionPos.of(chunk.getPos(),level.getSectionYFromSectionIndex(i));
            if (level.dimensionType().hasSkyLight() && sky.getDataLayerData(pos)==null) return false;
            if (block.getDataLayerData(pos)==null) return false;
        }
        return true;
    }
}
