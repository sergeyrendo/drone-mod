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

    public static float shade(BlockPos pos) {
        var snapshot = visible;
        if (snapshot.isEmpty()) return 1;
        var marks = snapshot.get(ChunkPos.asLong(pos));
        if (marks == null) return 1;
        return switch (marks.get(pos.asLong())) {
            case 0 -> 1f;
            case 1 -> 0.85f;
            case 2 -> 0.67f;
            case 3 -> 0.47f;
            default -> 0.35f;
        };
    }

    public static void changed(ScorchPayload packet) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(packet.dimension())) return;
        changed.add(packet.chunk());
        for (long key : packet.positions()) dirty.add(SectionPos.blockToSection(key));
        if (packet.replace()) {
            var previous = visible.get(packet.chunk());
            if (previous != null) previous.keySet().forEach((long key) -> dirty.add(SectionPos.blockToSection(key)));
        }
    }

    @SubscribeEvent public static void unload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel && visible.containsKey(event.getChunk().getPos().toLong()))
            changed.add(event.getChunk().getPos().toLong());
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
