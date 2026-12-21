package dev.kvn;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** Optional integrated-server measurement, excluded from the release JAR. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class FlightClientBenchmark {
    private static final boolean ENABLED = Boolean.getBoolean("kvn.flight.benchmark");
    private static final int[] SIZES = {0, 1, 10, 25, 50, 100, 200, 1};
    private static final AtomicLong FRAMES = new AtomicLong();
    private static final ArrayList<Mavic> FLEET = new ArrayList<>();
    private static int stage, ticks, x, z;
    private static long start, frames, deadline;
    private static volatile int visible;
    private static volatile boolean telemetry, done;
    private static volatile String capture;
    private static volatile boolean checkKeys, sport;

    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if (!ENABLED) return;
        var mc = Minecraft.getInstance();
        if (deadline == 0) deadline = System.nanoTime() + 210_000_000_000L;
        if (done || System.nanoTime() > deadline) {
            mc.stop();
            return;
        }
        if (mc.level == null || mc.player == null) return;
        if (checkKeys) {
            checkKeys = false;
            KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(org.lwjgl.glfw.GLFW.GLFW_KEY_F6));
            KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(org.lwjgl.glfw.GLFW.GLFW_KEY_F7));
        }
        if (capture != null) {
            net.minecraft.client.Screenshot.grab(mc.gameDirectory, capture, mc.getMainRenderTarget(),
                    message -> com.mojang.logging.LogUtils.getLogger().info("KVN benchmark {}", message.getString()));
            capture = null;
        }
        if (FRAMES.incrementAndGet() % 15 == 0) {
            int count = 0;
            for (var e : mc.level.entitiesForRendering()) if (e instanceof Mavic m) {
                count++;
                if (m.telemetry()[29] > 0) telemetry = true;
                if (m.telemetry()[30] == 5) sport = true;
            }
            visible = count;
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (!ENABLED || done || server.isDedicatedServer() || server.getPlayerCount() != 1
                || !server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString().equals("FlightBench")) return;
        var level = server.overworld();
        var pilot = server.getPlayerList().getPlayers().getFirst();
        if (ticks == 0 && stage == 0) {
            x = pilot.getBlockX();
            z = pilot.getBlockZ();
            for (var old : level.getAllEntities()) if (old instanceof Mavic) old.discard();
            level.setBlockAndUpdate(new BlockPos(x, 149, z), Blocks.STONE.defaultBlockState());
            pilot.teleportTo(level, x + .5, 150., z + .5, 0, 0);
            pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        if (ticks == 0) {
            FLEET.forEach(Drone::discard);
            FLEET.clear();
            for (int i = 0; i < SIZES[stage]; i++) {
                var d = KvnMod.MAVIC_ENTITY.get().create(level);
                if (d == null) throw new IllegalStateException("Mavic creation failed");
                d.setPos(x + .5 + 2 * ((i + 5) % 10 - 5), 152. + 2 * ((i / 10) % 5), z + 15. + 3 * (i / 50));
                CompoundTag save = d.saveWithoutId(new CompoundTag());
                save.putBoolean("Hovering", true);
                d.readAdditionalSaveData(save);
                level.addFreshEntity(d);
                FLEET.add(d);
            }
            if (stage == SIZES.length - 1) {
                Mavic d = FLEET.getFirst();
                var radio = new ItemStack(KvnMod.RC_PRO.get());
                StackData.update(radio, tag -> tag.putUUID("Drone", d.getUUID()));
                pilot.setItemInHand(InteractionHand.MAIN_HAND, radio);
                FlightControl.activate(pilot, radio, d);
            }
        }
        int warmup = stage == 0 ? 160 : 50;
        if (++ticks == warmup - 10 && (stage == 2 || stage == 7)) capture = "kvn-stage-" + stage + ".png";
        if (stage == 7 && ticks == warmup + 10) checkKeys = true;
        if (stage == 7 && ticks == warmup + 75) capture = "kvn-sport-hud.png";
        if (ticks == warmup) {
            start = System.nanoTime();
            frames = FRAMES.get();
        }
        if (ticks == warmup + 100) {
            double elapsed = (System.nanoTime() - start) * 1e-9;
            if (stage == 7) com.mojang.logging.LogUtils.getLogger().info(
                    "KVN benchmark F6 client SPORT={} server mode={}", sport, FLEET.getFirst().telemetry()[30]);
            com.mojang.logging.LogUtils.getLogger().info("KVN benchmark stage={} n={} tracked={} fps={} tps={} mspt={} telemetry={}",
                    stage, FLEET.size(), visible, (FRAMES.get() - frames) / elapsed, 100. / elapsed,
                    server.getAverageTickTimeNanos() / 1e6, telemetry);
            ticks = 0;
            if (++stage == SIZES.length) {
                FLEET.forEach(Drone::discard);
                done = true;
            }
        }
    }
}
