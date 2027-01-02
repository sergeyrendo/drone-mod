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
    private static final WingVariant[] GERANS = {WingVariant.GERAN_2_WHITE, WingVariant.GERAN_2_BLACK, WingVariant.GERAN_4};
    private static final int STEPS = 245;
    private static final int X = 112, Y = 90, Z = 224;
    private static final int DIVES = 200 + GERANS.length * STEPS;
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
        if (tick >= 200) defuse(mc, (tick - 200) / STEPS, (tick - 200) % STEPS);
        switch (tick) {
            case 1 -> server((level, player) -> {
                level.setDayTime(4000);
                level.setWeatherParameters(100000, 0, false, false);
                // The dives start farther away than the simulation distance of the bench.
                for (int cx = X - 48 >> 4; cx <= X + 48 >> 4; cx++) for (int cz = Z - 160 >> 4; cz <= Z + 96 >> 4; cz++) level.setChunkForced(cx, cz, true);
                for (int i = -30; i <= 30; i++) for (int k = -30; k <= 30; k++) {
                    level.setBlock(new BlockPos(X + i, Y - 1, Z + k), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                    level.setBlock(new BlockPos(X + i, Y - 2, Z + k), Blocks.STONE.defaultBlockState(), 2);
                }
                // The world is kept between runs.
                level.getEntitiesOfClass(GeranWreck.class, new AABB(X, Y, Z, X, Y, Z).inflate(80)).forEach(Entity::discard);
                level.getEntitiesOfClass(Hornet.class, new AABB(X, Y, Z, X, Y, Z).inflate(200)).forEach(Entity::discard);
                player.getInventory().clearContent();
                player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                player.setNoGravity(true);
                player.getAbilities().flying = true;
                player.getAbilities().mayfly = true;
                player.onUpdateAbilities();
                player.teleportTo(level, X - 7, Y + 30, Z + 8, 180, 4);
            });
            case 39 -> { 
                // "dives" skips to the dives, the id of an aircraft to its dive.
                String scenes = System.getProperty("kvn.shootdown.scenes", "");
                for (int i = 0; i < FALLS.length; i++) if (FALLS[i].variant.id().equals(scenes)) dive = i;
                if (scenes.equals("dives") || dive > 0) tick = DIVES - 1;
            }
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
            default -> {}
        }
        camera(mc);
    }

    private record Dive(WingVariant variant, FallPattern pattern, double height, double ahead) {}
    private static final Dive[] FALLS = {new Dive(WingVariant.GERAN_2_WHITE, FallPattern.DIVE, 62, 100),
            new Dive(WingVariant.GERAN_2_BLACK, FallPattern.ROLL, 62, 75), new Dive(WingVariant.LANCET, FallPattern.SPIRAL, 62, 85),
            new Dive(WingVariant.GERAN_4, FallPattern.DIVE, 62, 140)};
    private static int dive, age, gone;

    /** Shot down at the cruising speed. From the hit to the explosion on the ground, seen from one place. */
    private static void dive(Minecraft mc, int step) {
        if (step == 0) server((level, player) -> {
            player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
        });
        if (step < 30) return;
        mc.options.hideGui = true;
        if (dive == FALLS.length) {
            LogUtils.getLogger().info("SHOOTDOWN scenes finished");
            mc.stop();
            return;
        }
        var s = FALLS[dive];
        if (age++ == 0) {
            craft = null;
            gone = 0;
            server((level, player) -> {
                // Fill the crater of the previous dive.
                for (int i = -24; i <= 24; i++) for (int k = -30; k <= 75; k++) for (int y = 1; y <= 3; y++)
                    level.setBlock(new BlockPos(X + i, Y - y, Z + k), (y == 1 ? Blocks.GRASS_BLOCK : Blocks.STONE).defaultBlockState(), 2);
                var plane = s.variant.aircraftType().create(level);
                plane.hang(new Vec3(X + .5, Y + s.height, Z + .5 - s.ahead), 0);
                plane.setDud(false);
                level.addFreshEntity(plane);
                plane.shootDown(s.pattern);
                craft = plane;
            });
            return;
        }
        if (craft == null) return;
        String name = "fall-" + s.variant.id() + "-";
        if (!craft.isRemoved()) {
            if (age % 8 == 0) capture = name + String.format("%03d", age) + ".png";
            if (age % 4 == 0) LogUtils.getLogger().info("DIVE {} {} y={} z={} speed={} nose={}", s.variant.id(), age, Math.round(craft.getY() - Y),
                    Math.round(craft.getZ() - Z), Math.round(craft.getDeltaMovement().length() * 20),
                    Math.round(Math.toDegrees(-Math.asin(OrientedBox.rotate(craft.modelPose(1).rotation(), new Vec3(0, 0, 1)).y))));
            expect(age < 250, name + " does not come down");
            return;
        }
        if (gone++ == 0) LogUtils.getLogger().info("DIVE {} hit the ground at z={}", s.variant.id(), craft.getZ() - Z);
        if (gone == 3 || gone == 9 || gone == 22) capture = name + "blast-" + String.format("%02d", gone) + ".png";
        if (gone == 24) server((level, player) -> expect(level.getEntitiesOfClass(GeranWreck.class, new AABB(X, Y, Z, X, Y, Z).inflate(80)).isEmpty(), "A wreck instead of an explosion"));
        if (gone < 30) return;
        dive++;
        age = 0;
    }

    /** Every Geran goes down and is taken apart with the button held, in the order of the real work. */
    private static void defuse(Minecraft mc, int index, int step) {
        if (index >= GERANS.length) {
            dive(mc, tick - DIVES);
            return;
        }
        String name = GERANS[index].id();
        var wreck = wreck(mc);
        switch (step) {
            case 0 -> {
                server((level, player) -> level.getEntitiesOfClass(GeranWreck.class, new AABB(X, Y, Z, X, Y, Z).inflate(80)).forEach(Entity::discard));
                spawn(GERANS[index], 9, plane -> {
                    plane.setDud(true);
                    plane.setYRot(35);
                    for (int i = 0; i < 6; i++) plane.puncture(wing(plane, index == 1 ? 1.1 + .1 * i : -1.1 - .1 * i, -.7), 2);
                });
            }
            case 60 -> {
                expect(wreck != null && wreck.resting() && wreck.variant() == GERANS[index], "No wreck on the ground");
                capture = name + "-1-wreck.png";
                server((level, player) -> {
                    player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                    player.getAbilities().mayfly = player.getAbilities().flying = true;
                    player.onUpdateAbilities();
                    player.getInventory().clearContent();
                });
            }
            case 72 -> mc.options.keyUse.setDown(true);
            case 92 -> { if (until(wreck.progress() > 45)) capture = name + "-2-cover.png"; }
            case 112 -> {
                if (until(wreck.state() == GeranWreck.State.OPEN)) mc.options.keyUse.setDown(false);
            }
            case 128 -> {
                capture = name + "-3-open.png";
                server((level, player) -> player.getInventory().setItem(player.getInventory().selected, new ItemStack(KvnMod.CUTTERS.get())));
            }
            case 140 -> mc.options.keyUse.setDown(true);
            case 160 -> { if (until(wreck.progress() > 55)) capture = name + "-4-wires.png"; }
            case 180 -> until(wreck.state() == GeranWreck.State.SAFE);
            case 185 -> capture = name + "-5-safe.png";
            case 195 -> { if (until(wreck.progress() > 65)) capture = name + "-6-pull.png"; }
            case 215 -> {
                if (!until(wreck.state() == GeranWreck.State.EMPTY)) return;
                mc.options.keyUse.setDown(false);
            }
            case 222 -> {
                expect(mc.player.getInventory().countItem(KvnMod.GERAN_WARHEAD.get()) == 1, "No warhead in the inventory");
                capture = name + "-7-empty.png";
            }
            case 236 -> capture = name + "-8-side.png";
            default -> {}
        }
    }

    // The server may run behind a slow renderer. Stay on this tick until it has caught up.
    private static boolean until(boolean ok) {
        if (!ok) tick--;
        return ok;
    }

    private static Hornet plane(Minecraft mc) {
        return craft != null && mc.level.getEntity(craft.getId()) instanceof Hornet found ? found : null;
    }

    private static void camera(Minecraft mc) {
        if (tick < 42) return;
        if (tick >= DIVES) {
            Entity plane = plane(mc);
            if (plane != null) focus = plane.position();
            else if (craft != null && craft.isRemoved()) focus = craft.position().add(0, 5, 0);
            if (focus == null) focus = new Vec3(X, Y + 20, Z);
            look(mc, focus, new Vec3(X - 34, Y + 9, Z - 14));
            return;
        }
        int step = tick < 200 ? -1 : (tick - 200) % STEPS;
        if (step >= 58 && wreck(mc) != null) {
            var wreck = wreck(mc);
            // Over the nose while working, farther back to see the whole hull.
            boolean far = step < 64 || step >= 226;
            Vec3 at = nose(wreck, far ? new Vec3(0, 0, .6) : new Vec3(.1, .08, 1.78));
            look(mc, at, nose(wreck, far ? new Vec3(-2.6, 2.2, 4) : new Vec3(-.75, 1.52, 2.35)));
            mc.options.hideGui = false;
            return;
        }
        Entity target = plane(mc);
        if (step > 15 && target == null) target = wreck(mc);
        if (target != null) focus = target.position().add(0, .4, 0);
        if (focus == null) return;
        // Close behind the broken wing, then farther away.
        look(mc, focus, focus.add(tick >= 145 ? new Vec3(-9, 3, 10) : tick < 68 ? new Vec3(2.6, 1.8, 1.6) : view));
    }

    private static Vec3 nose(GeranWreck wreck, Vec3 local) {
        return wreck.center().add(OrientedBox.rotate(wreck.orientation(1), local));
    }
}
