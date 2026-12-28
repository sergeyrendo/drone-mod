package dev.kvn.client;

import dev.kvn.KvnMod;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import ru.player.firesystem.fire.ScorchData;
import ru.player.firesystem.fire.ScorchPayload;

/** Immutable snapshots for chunk workers. Never submit independent faces or read live AFS maps off-thread. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class FireScorch {
    private static volatile Long2ObjectOpenHashMap<Long2ByteOpenHashMap> visible = new Long2ObjectOpenHashMap<>();
    private static final LongLinkedOpenHashSet changed = new LongLinkedOpenHashSet();
    private static final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();

    private FireScorch() {}

    public static boolean nearby(BlockPos pos) {
        var snapshot = visible;
        if (snapshot.isEmpty()) return false;
        for (int x=(pos.getX()-1)>>4;x<=(pos.getX()+1)>>4;x++)
            for (int z=(pos.getZ()-1)>>4;z<=(pos.getZ()+1)>>4;z++)
                if (snapshot.containsKey(ChunkPos.asLong(x,z))) return true;
        return false;
    }

    // Adjacent quads must agree at shared corners, including across section
    // seams. One uniform multiplier per block left a grid under every flame.
    public static float shade(BlockPos pos,float vx,float vy,float vz) {
        int x=pos.getX()+Math.round(vx),y=pos.getY()+Math.round(vy),z=pos.getZ()+Math.round(vz);
        var snapshot=visible;
        int sum=0;
        for(int i=x-1;i<=x;i++) for(int k=z-1;k<=z;k++) {
            var marks=snapshot.get(ChunkPos.asLong(i>>4,k>>4));
            if (marks==null) continue;
            sum+=marks.get(BlockPos.asLong(i,y-1,k))+marks.get(BlockPos.asLong(i,y,k));
        }
        return 1-Math.min(.65f,sum*.041f);
    }

    private static void invalidate(long key) {
        SectionPos.aroundAndAtBlockPos(key,dirty::add);
    }

    public static void changed(ScorchPayload packet) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(packet.dimension())) return;
        changed.add(packet.chunk());
        for (long key : packet.positions()) invalidate(key);
        if (packet.replace()) {
            var previous = visible.get(packet.chunk());
            if (previous != null) previous.keySet().forEach((long key) -> invalidate(key));
        }
    }

    @SubscribeEvent public static void unload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ClientLevel)) return;
        long chunk=event.getChunk().getPos().toLong();
        var old=visible.get(chunk);
        if (old!=null) {
            old.keySet().forEach((long key)->invalidate(key));
            changed.add(chunk);
        }
    }

    @SubscribeEvent public static void reset(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ClientLevel)) return;
        changed.clear();
        dirty.clear();
        visible = new Long2ObjectOpenHashMap<>();
    }

    @SubscribeEvent public static void publish(ClientTickEvent.Post event) {
        if (changed.isEmpty() && dirty.isEmpty()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (!changed.isEmpty()) {
            var chunks = ScorchData.clientView(mc.level);
            var next = visible.clone();
            while (!changed.isEmpty()) {
                long key = changed.removeFirstLong();
                var marks = chunks.get(key);
                if (marks == null || marks.isEmpty()) next.remove(key);
                else next.put(key, marks.clone());
            }
            visible = next;
        }
        // Coalesce all marks in a section and bound rebuilds when receiving a large fire.
        for (int i=0; i<8 && !dirty.isEmpty(); i++) {
            long key = dirty.removeFirstLong();
            int x = SectionPos.x(key), y = SectionPos.y(key), z = SectionPos.z(key);
            if (!mc.level.hasChunk(x,z)) continue;
            mc.levelRenderer.setSectionDirty(x,y,z);
            Display.updateSection(x,y,z);
        }
    }
}
