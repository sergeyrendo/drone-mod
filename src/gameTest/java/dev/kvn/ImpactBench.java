package dev.kvn;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.io.File;
import java.util.UUID;
import java.util.function.BiConsumer;

/** A Geran-4 dives into the ground. Every tick of the blast is saved as a frame. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class ImpactBench {
    private static final boolean ENABLED = Boolean.getBoolean("kvn.impact.benchmark");

    /** The ground, the dive angle and the place of the camera in relation to the point of impact. */
    private record Scene(String name, Block ground, float pitch, Vec3 eye, double aim, int ticks, int every) {}
    private static final Scene[] SCENES = java.util.stream.Stream.of(
            new Scene("grass", Blocks.GRASS_BLOCK, 62, new Vec3(-24, 2.6, 15), 8.5, 320, 1),
            new Scene("close", Blocks.GRASS_BLOCK, 40, new Vec3(-13, 2.2, 8), 4, 40, 2),
            new Scene("sand", Blocks.SAND, 50, new Vec3(-22, 3, 16), 7, 40, 2),
            new Scene("stone", Blocks.STONE, 80, new Vec3(-22, 3, 16), 7, 40, 2),
            new Scene("far", Blocks.GRASS_BLOCK, 50, new Vec3(-120, 12, 60), 9, 120, 10))
            .filter(s -> ("," + System.getProperty("kvn.impact.scenes", "") + ",").matches(",,|,true,|.*," + s.name + ",.*"))
            .toArray(Scene[]::new);
    private static final int WARMUP = 50, GAP = 160, SLOW = 5;
    private static int tick = -1, scene, step, burst = -1, frames;
    private static long deadline, last;
    private static double frameTime, worst;
    private static String capture;
    private static volatile Hornet craft;
    private static volatile Vec3 point = Vec3.ZERO;

    private static void server(BiConsumer<ServerLevel, ServerPlayer> action) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        server.execute(() -> action.accept(server.overworld(), server.getPlayerList().getPlayers().getFirst()));
    }

    private static Vec3 target(int index) { return new Vec3(200.5 + GAP * index, -60, 200.5); }

    private static java.util.List<GeranWreck> wrecks(ServerLevel level, Vec3 at) {
        return level.getEntitiesOfClass(GeranWreck.class, new AABB(at, at).inflate(20));
    }

    private static void prepare(Scene s, Vec3 at) {
        server((level, player) -> {
            level.setDayTime(3000);
            level.setWeatherParameters(100000, 0, false, false);
            level.getServer().tickRateManager().setTickRate(20);
            player.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
            var eye = at.add(s.eye);
            player.teleportTo(level, eye.x, eye.y, eye.z, 0, 0);
            // Fill the craters of the previous run.
            var base = BlockPos.containing(at);
            for (int i = -22; i <= 22; i++) for (int k = -22; k <= 22; k++) for (int y = 1; y <= 3; y++)
                level.setBlock(base.offset(i, -y, k), (s.ground == Blocks.GRASS_BLOCK && y > 1 ? Blocks.DIRT : s.ground).defaultBlockState(), 2);
        });
    }

    private static void dive(Scene s, Vec3 at) {
        server((level, player) -> {
            var course = Vec3.directionFromRotation(s.pitch, 20);
            var plane = WingVariant.GERAN_4.aircraftType().create(level);
            plane.moveTo(at.subtract(course.scale(22)).subtract(0, plane.variant().pivot(), 0), 20, s.pitch);
            var saved = plane.saveWithoutId(new CompoundTag());
            saved.putLong("Start", level.getGameTime() - 90);
            saved.putUUID("Launcher", UUID.randomUUID());
            saved.remove("NetQw");
            plane.readAdditionalSaveData(saved);
            plane.setDeltaMovement(course.scale(4));
            level.addFreshEntity(plane);
            craft = plane;
        });
    }

    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if (!ENABLED || scene >= SCENES.length) return;
        var mc = Minecraft.getInstance();
        if (deadline == 0) deadline = System.nanoTime() + 900_000_000_000L;
        if (System.nanoTime() > deadline) throw new IllegalStateException("ImpactBench timed out at " + tick);
        if (tick < 0 && mc.player != null && mc.level != null && mc.screen == null && mc.getOverlay() == null) tick = 0;
        if (burst >= 0) {
            org.lwjgl.opengl.GL11.glFinish();
            long now = System.nanoTime();
            if (last != 0 && capture == null) {
                double time = (now - last) * 1e-6;
                frameTime += time;
                worst = Math.max(worst, time);
                frames++;
            }
            last = now;
        }
        if (capture != null) {
            new File(mc.gameDirectory, "screenshots/" + SCENES[scene].name).mkdirs();
            Screenshot.grab(mc.gameDirectory, capture, mc.getMainRenderTarget(), m -> {});
            capture = null;
            last = 0;
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (!ENABLED || tick < 0) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || scene >= SCENES.length) return;
        tick++;
        mc.options.hideGui = true;
        var s = SCENES[scene];
        var at = target(scene);
        if (step == 0) {
            mc.options.renderDistance().set(12);
            mc.options.simulationDistance().set(12);
            prepare(s, at);
        }
        step++;
        look(mc, at.add(0, s.aim, 0), at.add(s.eye));
        // Slow the game down so that a software renderer can draw every tick.
        if (step == WARMUP - 10) server((level, player) -> {
            // The world is kept between runs.
            wrecks(level, at).forEach(net.minecraft.world.entity.Entity::discard);
            level.getServer().tickRateManager().setTickRate(SLOW);
        });
        if (step == WARMUP) dive(s, at);
        if (step <= WARMUP) return;
        if (burst < 0) {
            if (craft != null && craft.isRemoved()) {
                burst = 0;
                point = craft.position();
                server((level, player) -> {
                    if (!wrecks(level, at).isEmpty()) throw new AssertionError("The warhead did not go off in " + s.name);
                });
                LogUtils.getLogger().info("IMPACT {} at {} of {}", s.name, point, at);
            } else if (step > WARMUP + 60) throw new AssertionError("No impact: " + (craft == null ? null : craft.position()));
            else if (s.every == 1) capture = s.name + "/a" + String.format("%03d", step - WARMUP) + ".png";
            return;
        }
        burst++;
        if (burst == 80) server((level, player) -> level.getServer().tickRateManager().setTickRate(20));
        if (burst % s.every == 0 && (burst <= 80 || burst % 8 == 0))
            capture = s.name + "/b" + String.format("%03d", burst) + ".png";
        if (burst < s.ticks) return;
        LogUtils.getLogger().info(String.format(java.util.Locale.ROOT, "IMPACT %s frame=%.1fms worst=%.1fms of %d",
                s.name, frameTime / Math.max(1, frames), worst, frames));
        scene++;
        step = frames = 0;
        frameTime = worst = 0;
        last = 0;
        burst = -1;
        craft = null;
        if (scene == SCENES.length) mc.stop();
    }

    private static void look(Minecraft mc, Vec3 target, Vec3 from) {
        Vec3 d = target.subtract(from);
        mc.player.setPos(from.x, from.y - mc.player.getEyeHeight(), from.z);
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-d.x, d.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
        mc.player.setOldPosAndRot();
        mc.player.setDeltaMovement(Vec3.ZERO);
    }
}
