package dev.kvn;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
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

/** Burning falls, a torn wing, a missile hit and the work on a wreck, as the player sees them. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class ShootdownBench {
    private static final boolean ENABLED = Boolean.getBoolean("kvn.shootdown.benchmark");
    private static final int X = 112, Y = 90, Z = 224;
    private static int tick = -1, id = -1;
    private static long deadline;
    private static String capture;
    private static Vec3 view = new Vec3(-4.6, 1.8, 5.4), focus;
    private static volatile Hornet craft;

    private static void server(BiConsumer<ServerLevel, ServerPlayer> action) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        server.execute(() -> action.accept(server.overworld(), server.getPlayerList().getPlayers().getFirst()));
    }

    private static void spawn(WingVariant variant, double height, java.util.function.Consumer<Hornet> then) {
        server((level, player) -> {
            var plane = variant.aircraftType().create(level);
            plane.hang(new Vec3(X + .5, Y + height, Z + .5), 0);
            level.addFreshEntity(plane);
            if (then != null) then.accept(plane);
            craft = plane;
        });
    }

    private static Vec3 wing(Hornet plane, double x, double z) {
        return plane.position().add(0, plane.variant().pivot(), 0)
                .add(OrientedBox.rotate(plane.modelPose(1).rotation(), new Vec3(x, 0, z)));
    }

    private static GeranWreck wreck(Minecraft mc) {
        var found = mc.level.getEntitiesOfClass(GeranWreck.class, new AABB(X - 60, Y - 4, Z - 60, X + 60, Y + 20, Z + 60));
        return found.isEmpty() ? null : found.getLast();
    }

    private static void look(Minecraft mc, Vec3 target, Vec3 from) {
        Vec3 d = target.subtract(from);
        mc.player.setPos(from.x, from.y - mc.player.getEyeHeight(), from.z);
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-d.x, d.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
        mc.player.setOldPosAndRot();
        mc.player.setDeltaMovement(Vec3.ZERO);
    }

    private static void expect(boolean ok, String message) {
        if (!ok) throw new AssertionError(message + " at " + tick);
    }

    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if (!ENABLED) return;
        var mc = Minecraft.getInstance();
        if (deadline == 0) deadline = System.nanoTime() + 240_000_000_000L;
        if (System.nanoTime() > deadline) throw new IllegalStateException("ShootdownBench timed out at " + tick);
        if (tick < 0 && mc.player != null && mc.level != null && mc.screen == null && mc.getOverlay() == null) tick = 0;
        if (capture != null) {
            Screenshot.grab(mc.gameDirectory, capture, mc.getMainRenderTarget(), m -> {});
            capture = null;
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (!ENABLED || tick < 0) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        tick++;
        if (tick < 250) mc.options.hideGui = true;
        switch (tick) {
            case 1 -> server((level, player) -> {
                level.setDayTime(4000);
                level.setWeatherParameters(100000, 0, false, false);
                for (int i = -30; i <= 30; i++) for (int k = -30; k <= 30; k++) {
                    level.setBlock(new BlockPos(X + i, Y - 1, Z + k), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                    level.setBlock(new BlockPos(X + i, Y - 2, Z + k), Blocks.STONE.defaultBlockState(), 2);
                }
                // The world is kept between runs.
                level.getEntitiesOfClass(GeranWreck.class, new AABB(X, Y, Z, X, Y, Z).inflate(80)).forEach(Entity::discard);
                player.getInventory().clearContent();
                player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                player.setNoGravity(true);
                player.getAbilities().flying = true;
                player.getAbilities().mayfly = true;
                player.onUpdateAbilities();
                player.teleportTo(level, X - 7, Y + 30, Z + 8, 180, 4);
            });
            case 40 -> spawn(WingVariant.GERAN_2_WHITE, 46, null);
            // A cruising target loses its wing and rolls away.
            case 60 -> server((level, player) -> {
                craft.setDeltaMovement(0, 0, 1.4);
                for (int i = 0; i < 6; i++) craft.puncture(wing(craft, 1.1 + .1 * i, -.9 + .09 * i), 2);
            });
            case 62 -> { capture = "wing-02.png"; expect(plane(mc) != null && plane(mc).torn() == 1, "Wing did not tear off"); }
            case 66 -> capture = "wing-06.png";
            case 75 -> mc.getEntityRenderDispatcher().setRenderHitBoxes(true);
            case 78 -> capture = "wing-hitbox.png";
            case 79 -> mc.getEntityRenderDispatcher().setRenderHitBoxes(false);
            case 440 -> mc.getEntityRenderDispatcher().setRenderHitBoxes(true);
            case 72 -> capture = "wing-12.png";
            case 84 -> capture = "wing-24.png";
            case 100 -> { craft.getServer().execute(() -> craft.discard()); spawn(WingVariant.GERAN_4, 60, null); }
            case 116 -> server((level, player) -> {
                craft.shootDown(FallPattern.DIVE);
                craft.setDeltaMovement(craft.getDeltaMovement().scale(.5));
            });
            case 124 -> capture = "dive-08.png";
            case 132 -> capture = "dive-16.png";
            case 145 -> { craft.getServer().execute(() -> craft.discard()); spawn(WingVariant.GERAN_2_BLACK, 24, null); }
            case 160 -> server((level, player) -> craft.breakApart(level, HornetBurst.Damage.SCRAPS));
            case 163 -> capture = "missile-03.png";
            case 172 -> capture = "missile-12.png";
            case 186 -> capture = "missile-26.png";
            case 200 -> spawn(WingVariant.GERAN_4, 9, plane -> {
                plane.setYRot(35);
                for (int i = 0; i < 6; i++) plane.puncture(wing(plane, -1.1 - .1 * i, -.7), 2);
            });
            case 262 -> {
                expect(wreck(mc) != null && wreck(mc).resting(), "No wreck on the ground");
                capture = "wreck-fresh.png";
                server((level, player) -> player.getInventory().setItem(0, ItemStack.EMPTY));
            }
            case 275 -> capture = "wreck-hint.png";
            case 280 -> server((level, player) -> {
                player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                player.getAbilities().mayfly = player.getAbilities().flying = true;
                player.onUpdateAbilities();
                player.getInventory().setItem(player.getInventory().selected, new ItemStack(KvnMod.CUTTERS.get()));
            });
            case 290 -> mc.options.keyUse.setDown(true);
            case 320 -> { capture = "wreck-cutting.png"; expect(wreck(mc).progress() > 20, "No progress on the fuse"); }
            case 372 -> {
                expect(wreck(mc).state() != GeranWreck.State.LIVE, "Fuse was not cut by holding the button");
                capture = "wreck-pull.png";
            }
            case 430 -> {
                mc.options.keyUse.setDown(false);
                expect(wreck(mc).state() == GeranWreck.State.EMPTY, "Warhead was not taken out");
                expect(mc.player.getInventory().countItem(KvnMod.GERAN_WARHEAD.get()) == 1, "No warhead in the inventory");
                capture = "wreck-empty.png";
                mc.player.getInventory().selected = mc.player.getInventory().findSlotMatchingItem(new ItemStack(KvnMod.GERAN_WARHEAD.get()));
            }
            case 445 -> capture = "warhead-item.png";
            case 455 -> {
                LogUtils.getLogger().info("SHOOTDOWN scenes finished");
                mc.stop();
            }
            default -> {}
        }
        camera(mc);
    }

    private static Hornet plane(Minecraft mc) {
        return craft != null && mc.level.getEntity(craft.getId()) instanceof Hornet found ? found : null;
    }

    private static void camera(Minecraft mc) {
        if (tick < 42) return;
        Entity target = plane(mc);
        if (tick >= 250 || tick > 215 && target == null) target = wreck(mc);
        if (target != null) focus = target.position().add(0, .4, 0);
        if (focus == null) return;
        boolean work = tick >= 264;
        Vec3 from = focus.add(tick >= 145 && tick < 200 ? new Vec3(-9, 3, 10) : work ? new Vec3(-2.3, 1.4, 1.9) : tick > 215 ? new Vec3(-4, 2.6, 4) : view);
        look(mc, focus.add(work ? new Vec3(0, -.3, 0) : Vec3.ZERO), from);
        if (tick >= 264) mc.options.hideGui = false;
    }
}
