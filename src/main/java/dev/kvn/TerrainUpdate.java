package dev.kvn;

import io.netty.buffer.Unpooled;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** A completed blast can be visible in Voxy long after vanilla stopped tracking its chunks. */
@EventBusSubscriber(modid = KvnMod.ID)
public record TerrainUpdate(ResourceLocation dimension, SectionPos pos, byte[] data) implements CustomPacketPayload {
    static final Type<TerrainUpdate> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"voxy_section"));
    private static final Map<ServerLevel,LinkedHashMap<SectionPos,Long>> DIRTY = new IdentityHashMap<>();
    @Override public Type<TerrainUpdate> type() { return TYPE; }

    static TerrainUpdate read(FriendlyByteBuf buf) {
        return new TerrainUpdate(buf.readResourceLocation(),SectionPos.of(buf.readLong()),buf.readByteArray(32768));
    }

    void write(FriendlyByteBuf buf) {
        buf.writeResourceLocation(dimension).writeLong(pos.asLong());
        buf.writeByteArray(data);
    }

    public static void afterBlast(ServerLevel level, Explosion blast) {
        if (!blast.interactsWithBlocks() || blast.getToBlow().isEmpty()
                || level.players().stream().noneMatch(p -> DroneView.distant(p,blast.center()))) return;
        var queue = DIRTY.computeIfAbsent(level, key -> new LinkedHashMap<>());
        for (var block : blast.getToBlow()) {
            if (queue.size() >= 512) break;
            if (!level.isOutsideBuildHeight(block)) queue.putIfAbsent(SectionPos.of(block),level.getGameTime()+2);
        }
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) DIRTY.remove(level);
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var queue = DIRTY.get(level);
        if (queue == null || queue.isEmpty()) return;
        var iterator = queue.entrySet().iterator();
        for (int budget=12; budget>0 && iterator.hasNext(); budget--) {
            var entry = iterator.next();
            if (entry.getValue() > level.getGameTime()) break;
            var pos = entry.getKey();
            iterator.remove();
            // Never create a ticket or wait for terrain just to send a visual update.
            var chunk = level.getChunkSource().getChunkNow(pos.x(),pos.z());
            if (chunk == null) continue;
            TerrainUpdate packet = null;
            for (var player : level.players()) {
                if (!DroneView.distant(player,pos.center().getCenter()) || !FlightControl.supports(player,TYPE)) continue;
                if (packet == null) packet = snapshot(level,chunk,pos);
                PacketDistributor.sendToPlayer(player,packet);
            }
        }
    }

    private static TerrainUpdate snapshot(ServerLevel level, LevelChunk chunk, SectionPos pos) {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            // Keep the actual block palettes, biome tints and both light channels.
            // An empty section is significant when the last block was destroyed.
            chunk.getSection(level.getSectionIndexFromSectionY(pos.y())).write(buf);
            var light = level.getLightEngine();
            writeLight(buf,light.getLayerListener(LightLayer.BLOCK).getDataLayerData(pos));
            writeLight(buf,light.getLayerListener(LightLayer.SKY).getDataLayerData(pos));
            byte[] bytes = new byte[buf.readableBytes()];
            buf.readBytes(bytes);
            return new TerrainUpdate(level.dimension().location(),pos,bytes);
        } finally {
            buf.release();
        }
    }

    private static void writeLight(FriendlyByteBuf buf, DataLayer layer) {
        buf.writeBoolean(layer != null);
        if (layer != null) buf.writeBytes(layer.copy().getData());
    }
}
