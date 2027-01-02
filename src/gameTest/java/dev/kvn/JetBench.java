package dev.kvn;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.util.function.BiConsumer;

/** The exhaust of the Geran-4 from every side, then a start on the rail and the whole throttle range in flight. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class JetBench {
    private static final boolean ENABLED = Boolean.getBoolean("kvn.jet.benchmark");
    private static final int X = 112, Y = 90, Z = 224;
    private static final Vec3 NOZZLE = new Vec3(0, -.0115, -2.62);
    // Camera places in blocks from the nozzle: right, up, forward. Then the field of view.
    private static final Object[][] VIEWS = {
            {"side", 1.9, .05, -.35, 40}, {"quarter", 1.3, .55, -1.9, 45}, {"behind", .05, .12, -2.6, 45},
            {"front", 2.2, .7, 2.4, 50}, {"near", 7., 1.5, -2., 50}, {"mid", 26., 3., -4., 50}, {"far", 90., 8., -20., 50},
            {"along", 3.1, .35, -.9, 62}};
    private static int tick = -1, view, shots;
    private static long deadline;
    private static String capture;
    private static volatile Hornet craft;
    private static volatile String failure;

    private static void server(BiConsumer<ServerLevel, ServerPlayer> action) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        server.execute(() -> {
            try {
                action.accept(server.overworld(), server.getPlayerList().getPlayers().getFirst());
            } catch (Throwable error) {
                LogUtils.getLogger().error("JET bench", error);
                failure = error.toString();
            }
        });
    }

    private static void clear(ServerLevel level) {
        var pad = new AABB(X, Y, Z, X, Y, Z).inflate(120);
        level.getEntitiesOfClass(Hornet.class, pad).forEach(Entity::discard);
        level.getEntitiesOfClass(Launcher.class, pad).forEach(Entity::discard);
    }

    private static Hornet seen(Minecraft mc) {
        return craft != null && mc.level.getEntity(craft.getId()) instanceof Hornet found ? found : null;
    }

    @SubscribeEvent public static void before(RenderFrameEvent.Pre event) {
        var mc = Minecraft.getInstance();
        if (!ENABLED || tick < 42 || mc.level == null || mc.player == null) return;
        var wing = seen(mc);
        if (wing == null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        var turn = wing.modelPose(partial).rotation();
        Vec3 nozzle = wing.getPosition(partial).add(0, wing.variant().pivot(), 0).add(OrientedBox.rotate(turn, NOZZLE));
        var place = VIEWS[view];
        Vec3 from = nozzle.add(OrientedBox.rotate(turn, new Vec3((double)place[1], (double)place[2], (double)place[3])));
        Vec3 target = nozzle.add(OrientedBox.rotate(turn, new Vec3(0, 0, view < 3 ? -.35 : view == 3 ? .1 : view == 7 ? .25 : 1)));
        Vec3 d = target.subtract(from);
        mc.options.fov().set((int)place[4]);
        // The pilot steers by looking around, so the pictures are taken by another entity.
        if (camera == null) camera = new Marker(EntityType.MARKER, mc.level);
        if (mc.getCameraEntity() != camera) mc.setCameraEntity(camera);
        camera.setPos(from.x, from.y - camera.getEyeHeight(), from.z);
        camera.setYRot((float)Math.toDegrees(Math.atan2(-d.x, d.z)));
        camera.setXRot((float)-Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
        camera.setOldPosAndRot();
        mc.player.setPos(wing.getX() - 30, wing.getY() + 20, wing.getZ() - 20);
        mc.player.setDeltaMovement(Vec3.ZERO);
    }

    @SubscribeEvent public static void after(RenderFrameEvent.Post event) {
        if (!ENABLED) return;
        var mc = Minecraft.getInstance();
        if (deadline == 0) deadline = System.nanoTime() + 150_000_000_000L;
        if (failure != null) throw new IllegalStateException(failure);
        if (System.nanoTime() > deadline) throw new IllegalStateException("JetBench timed out at " + tick);
        if (tick < 0 && mc.player != null && mc.level != null && mc.screen == null && mc.getOverlay() == null) tick = 0;
        if (capture != null) {
            Screenshot.grab(mc.gameDirectory, capture, mc.getMainRenderTarget(), m -> {});
            capture = null;
        }
    }

    private static void shoot(String scene) {
        capture = scene + "-" + VIEWS[view][0] + ".png";
        shots++;
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (!ENABLED || tick < 0) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        tick++;
        mc.options.hideGui = true;
        if (tick >= 60 && tick < 60 + 8 * 7) around("day", tick - 60);
        if (tick >= 150 && tick < 150 + 8 * 7) around("night", tick - 150);
        switch (tick) {
            case 1 -> server((level, player) -> {
                level.setDayTime(4000);
                level.setWeatherParameters(100000, 0, false, false);
                for (int i = -24; i <= 24; i++) for (int k = -24; k <= 24; k++)
                    level.setBlock(new BlockPos(X + i, Y - 1, Z + k), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                clear(level);
                player.getInventory().clearContent();
                player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
                player.teleportTo(level, X - 7, Y + 30, Z + 8, 0, 0);
            });
            case 40 -> server((level, player) -> {
                var wing = WingVariant.GERAN_4.aircraftType().create(level);
                wing.hang(new Vec3(X + .5, Y + 40, Z + .5), 0);
                level.addFreshEntity(wing);
                craft = wing;
            });
            case 120 -> server((level, player) -> level.setDayTime(18000));
            case 210 -> server((level, player) -> {
                level.setDayTime(4000);
                clear(level);
                var rail = WingVariant.GERAN_4.launcherType().create(level);
                rail.setPos(X + .5, Y, Z + .5);
                level.addFreshEntity(rail);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(WingVariant.GERAN_4.aircraftItem()));
                rail.interact(player, InteractionHand.MAIN_HAND);
                var laptop = new ItemStack(KvnMod.LAPTOP.get());
                player.setItemInHand(InteractionHand.MAIN_HAND, laptop);
                rail.launch(player, laptop);
                craft = (Hornet)FlightControl.find(level, laptop);
                if (craft == null) throw new AssertionError("No launch");
            });
            case 240 -> server((level, player) -> new FlightControl.StartWing(craft.getId()).handle(player));
            default -> {}
        }
        if (tick > 240) flight(mc);
    }

    private static void around(String scene, int step) {
        view = step / 8;
        if (step % 8 == 6) shoot(scene);
    }

    private static long last = Long.MIN_VALUE;
    private static int lost;
    private static Entity camera;

    private static void flight(Minecraft mc) {
        var wing = seen(mc);
        if (wing == null && last != Long.MIN_VALUE && ++lost == 40) {
            LogUtils.getLogger().error("JET lost {} {} {} pilot {}", craft.isRemoved(), craft.getRemovalReason(), craft.position(),
                    mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst().position());
            mc.stop();
        }
        if (wing == null || wing.awaitingStart()) return;
        long time = wing.flightTicks();
        view = time < 30 ? 3 : time % 20 < 10 ? 7 : 4;
        if (time < 30 && time % 8 > 3) view = 1;
        if (time == last) return;
        last = time;
        if (time % 4 == 2 || time > -50 && time < -30 && time % 2 == 0 && time % 8 <= 3) {
            var t = wing.telemetry();
            LogUtils.getLogger().info(String.format(java.util.Locale.ROOT,
                    "JET %d revs %.3f flame %.3f fuel %.3f power %d speed %.1f", time, wing.jetRevs(), wing.jetFlame(),
                    wing.jetFuel(), wing.power(), NativeFlight.vector(craft.telemetry(), 0).length() * 3.6));
            if (time < 30 || time % 20 == 6 || time % 20 == 18) shoot(String.format("start%+04d", time));
        }
        int power = time < 120 ? 65 : time < 220 ? 100 : time < 300 ? 0 : 65;
        if (time > 20 && power != wing.power()) server((level, player) -> craft.getEntityData().set(Drone.POWER, power));
        if (time > 360) {
            LogUtils.getLogger().info("JET scenes finished, {} pictures", shots);
            mc.stop();
        }
    }
}
