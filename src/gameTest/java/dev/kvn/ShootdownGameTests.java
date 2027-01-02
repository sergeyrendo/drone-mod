package dev.kvn;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Warhead, wings, fists, missiles and the wreck of a Geran. */
@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class ShootdownGameTests {
    private static final WingVariant[] GERANS = {WingVariant.GERAN_2_WHITE, WingVariant.GERAN_2_BLACK, WingVariant.GERAN_4};

    private static Hornet hang(GameTestHelper test, WingVariant variant) {
        var craft = test.spawn(variant.aircraftType(), 7, 6, 7);
        craft.hang(craft.position(), 0);
        craft.refreshHull();
        return craft;
    }

    private static Vec3 at(Hornet craft, double x, double y, double z) {
        return craft.position().add(0, craft.variant().pivot(), 0).add(OrientedBox.rotate(craft.modelPose(1).rotation(), new Vec3(x, y, z)));
    }

    /** A round of 9 damage, like a rifle bullet, along the given path. */
    private static boolean fire(Hornet craft, Vec3 from, Vec3 to) {
        var shot = new Arrow(craft.level(), 0, 0, 0, new ItemStack(Items.ARROW), null);
        shot.setPos(from);
        shot.setDeltaMovement(to.subtract(from));
        return craft.hurt(craft.damageSources().arrow(shot, null), 9);
    }

    private static List<GeranWreck> wrecks(GameTestHelper test) {
        var center = Vec3.atCenterOf(test.absolutePos(new BlockPos(7, 4, 7)));
        return test.getLevel().getEntitiesOfClass(GeranWreck.class, AABB.ofSize(center, 15, 14, 15));
    }

    private static GeranWreck wreck(GameTestHelper test, WingVariant variant) {
        for (int i = 1; i < 14; i++) for (int j = 1; j < 14; j++) test.setBlock(i, 1, j, Blocks.STONE);
        var craft = hang(test, variant);
        craft.setDud(true);
        craft.shatter();
        for (int i = 0; i < 120 && craft.isAlive(); i++) craft.tick();
        test.assertTrue(craft.isRemoved(), variant + " did not reach the ground");
        var found = wrecks(test);
        test.assertTrue(found.size() == 1, variant + " left " + found.size() + " wrecks");
        var wreck = found.getFirst();
        for (int i = 0; i < 80 && !wreck.resting(); i++) wreck.tick();
        test.assertTrue(wreck.resting(), variant + " wreck does not come to rest");
        return wreck;
    }

    @GameTest(template = "flight")
    public static void warheadGoesOffFromOneRound(GameTestHelper test) {
        for (var variant : GERANS) {
            // From the front, from the side and from above into the nose.
            for (var path : new Vec3[][]{{new Vec3(0, 0, 3.4), new Vec3(0, 0, 1.6)}, {new Vec3(1, 0, 1.9), new Vec3(-1, 0, 1.9)},
                    {new Vec3(.05, 1, 1.4), new Vec3(.05, -1, 1.4)}}) {
                var craft = hang(test, variant);
                fire(craft, at(craft, path[0].x, path[0].y, path[0].z), at(craft, path[1].x, path[1].y, path[1].z));
                test.assertTrue(craft.isRemoved() && wrecks(test).isEmpty(), variant + " warhead survived " + path[0]);
            }
            var tail = hang(test, variant);
            fire(tail, at(tail, .1, 1, -.9), at(tail, .1, -1, -.9));
            test.assertTrue(tail.isAlive() && tail.holes().length == 4, variant + " exploded from a round in the tail");
            tail.discard();
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void wingTakesMoreRoundsAndTearsOff(GameTestHelper test) {
        for (var variant : WingVariant.values()) for (int side = -1; side <= 1; side += 2) {
            var craft = hang(test, variant);
            double x = side * (variant.wingRoot() + .3), z = switch (variant) {
                case DARTS_WHITE, DARTS_BLACK, DARTS_TWIN_WHITE, DARTS_TWIN_BLACK -> .75;
                case MOLNIYA_1_LITE -> .3;
                case GERAN_2_WHITE, GERAN_2_BLACK, GERAN_4 -> -.8;
                default -> 0;
            };
            int parts = new Airframe(craft, 1).boxes().size(), rounds = 0;
            double width = craft.getBoundingBox().getXsize();
            while (!craft.burning() && rounds < 20) {
                craft.puncture(at(craft, x, 0, z), 2);
                rounds++;
            }
            test.assertTrue(rounds == variant.wingStrength() / 2 && rounds > 2, variant + " wing fell after " + rounds);
            test.assertTrue(craft.isAlive() && craft.torn() == (side > 0 ? 1 : 2) && craft.power() == 0, variant + " kept its wing");
            var hull = new Airframe(craft, 1);
            test.assertTrue(hull.boxes().size() < parts && craft.getBoundingBox().getXsize() < width - .2, variant + " hitbox kept the wing");
            Vec3 up = at(craft, x, 1.3, z), down = at(craft, x, -1.3, z);
            if (variant != WingVariant.LANCET && variant != WingVariant.BULAVA)
                test.assertTrue(hull.pick(craft, up, down) == null, variant + " ray hit the lost wing");
            Vec3 other = at(craft, -x, 1.3, z), below = at(craft, -x, -1.3, z);
            if (variant != WingVariant.LANCET && variant != WingVariant.BULAVA)
                test.assertTrue(hull.pick(craft, other, below) != null, variant + " lost both wings");
            int mask = craft.fallMask();
            test.assertTrue(FallPattern.valid(mask) && mask != 0 && ((mask & 256) != 0) == (side > 0), variant + " falls to the wrong side");
            craft.readAdditionalSaveData(craft.saveWithoutId(new CompoundTag()));
            test.assertTrue(craft.torn() == (side > 0 ? 1 : 2) && craft.fallMask() == mask, variant + " forgot its damage");
            craft.discard();
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void fistsLeaveNoHoles(GameTestHelper test) {
        var player = player(test);
        for (var variant : WingVariant.values()) {
            var craft = hang(test, variant);
            int hits = 0;
            for (var point : List.of(at(craft, 0, 0, 0), at(craft, 0, 0, -.5), at(craft, .8, 0, -.3), at(craft, 0, 0, 1.2))) {
                player.setPos(point.add(0, 1.2 - player.getEyeHeight(), 0));
                player.setXRot(90);
                player.setYRot(0);
                for (int i = 0; i < 8; i++) if (craft.hurt(craft.damageSources().playerAttack(player), 9)) hits++;
            }
            test.assertTrue(hits > 0, variant + " was never touched");
            test.assertTrue(craft.isAlive() && craft.holes().length == 0 && !craft.scarred() && !craft.burning(), variant + " was damaged by hand");
            craft.discard();
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void missileLeavesNoAircraft(GameTestHelper test) {
        for (var variant : WingVariant.values()) for (int i = 0; i < 6; i++) {
            var craft = hang(test, variant);
            craft.missile(at(craft, 0, 0, -1), OrientedBox.Part.BODY, new Vec3(0, 0, 2));
            test.assertTrue(craft.isRemoved() && wrecks(test).isEmpty(), variant + " survived a missile");
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void fallPatternsDiffer(GameTestHelper test) {
        var random = test.getLevel().random;
        var fast = new HashSet<FallPattern>();
        var slow = new HashSet<FallPattern>();
        for (int i = 0; i < 400; i++) for (double x : new double[]{0, 1.2}) for (double z : new double[]{-1.5, .5}) {
            fast.add(FallPattern.of(FallPattern.choose(new Vec3(x, 0, z), 0, x != 0, -1, 60, random)));
            slow.add(FallPattern.of(FallPattern.choose(new Vec3(x, 0, z), 0, x != 0, -1, 5, random)));
        }
        // The aircraft goes down nose first. It neither flutters nor drops flat.
        var dives = java.util.EnumSet.of(FallPattern.DIVE, FallPattern.SPIRAL, FallPattern.ROLL);
        for (var seen : List.of(fast, slow)) {
            test.assertTrue(seen.containsAll(dives), "Too few patterns: " + seen);
            for (var flat : List.of(FallPattern.LEAF, FallPattern.TUMBLE, FallPattern.FLAT_SPIN))
                test.assertTrue(!seen.contains(flat), "No dive: " + flat);
        }
        // Every pattern takes a real aircraft down from its cruise.
        for (var pattern : FallPattern.values()) {
            var craft = hang(test, WingVariant.GERAN_2_BLACK);
            craft.moveTo(craft.getX(), 300, craft.getZ());
            Vec3 from = craft.position();
            craft.shootDown(pattern);
            // All ticks run at once here, so the path must stay inside the loaded chunks.
            craft.setDeltaMovement(craft.getDeltaMovement().scale(.4));
            test.assertTrue(craft.burning() && FallPattern.of(craft.fallMask()) == pattern, "Wrong pattern " + pattern);
            for (int i = 0; i < 200 && craft.isAlive(); i++) {
                craft.tick();
                // Stay over the loaded chunks of the test.
                if (craft.isAlive()) craft.setPos(from.x, craft.getY(), from.z);
            }
            test.assertTrue(craft.getY() < 285, pattern + " stayed at " + craft.getY());
            craft.discard();
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void wreckIsSolidAndCanBeDefused(GameTestHelper test) {
        for (var variant : GERANS) {
            var wreck = wreck(test, variant);
            double floor = test.absolutePos(new BlockPos(0, 2, 0)).getY();
            test.assertTrue(Math.abs(wreck.getY() - floor) < .15, variant + " rests at " + (wreck.getY() - floor));
            // A box dropped on the fuselage stops on it, like the feet of a player.
            var feet = AABB.ofSize(wreck.position().add(0, 1.9, 0), .6, 1.8, .6);
            Vec3 fall = net.minecraft.world.entity.Entity.collideBoundingBox(null, new Vec3(0, -3, 0), feet, test.getLevel(),
                    test.getLevel().getEntityCollisions(null, feet.expandTowards(0, -3, 0)));
            test.assertTrue(feet.minY + fall.y > floor + .2, variant + " is not solid: " + (feet.minY + fall.y - floor));

            var player = player(test);
            player.setPos(wreck.position().add(1.5, 0, 0));
            // The cover comes off by hand. The wires under it need a tool, and the charge stays live until they are cut.
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            work(test, wreck, player, GeranWreck.State.OPEN);
            wreck.interact(player, InteractionHand.MAIN_HAND);
            test.assertTrue(wreck.state() == GeranWreck.State.OPEN && wreck.progress() == 0, variant + " was defused by hand");
            test.assertTrue(wreck.state().live(), variant + " lost its fuse with the cover");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(KvnMod.CUTTERS.get()));
            work(test, wreck, player, GeranWreck.State.SAFE);
            test.assertTrue(player.getInventory().countItem(KvnMod.GERAN_WARHEAD.get()) == 0, "Warhead came out too early");
            var saved = wreck.saveWithoutId(new CompoundTag());
            wreck.load(saved);
            test.assertTrue(wreck.state() == GeranWreck.State.SAFE && wreck.variant() == variant && wreck.resting(), variant + " forgot the fuse");
            // Without its fuse the charge ignores rounds.
            Vec3 nose = wreck.center().add(OrientedBox.rotate(wreck.orientation(1), new Vec3(0, 0, 1.8)));
            shoot(wreck, nose);
            test.assertTrue(wreck.isAlive(), variant + " went off after it was defused");
            work(test, wreck, player, GeranWreck.State.EMPTY);
            test.assertTrue(player.getInventory().countItem(KvnMod.GERAN_WARHEAD.get()) == 1, variant + " gave no warhead");
            test.assertTrue(wreck.parts().stream().noneMatch(box -> box.part == OrientedBox.Part.POD), variant + " kept its payload");
            // The nose and the hull behind it stay solid.
            for (double z : new double[]{2.2, 1.8, 1.4, .5}) {
                Vec3 hull = wreck.center().add(OrientedBox.rotate(wreck.orientation(1), new Vec3(0, .03, z)));
                test.assertTrue(wreck.parts().stream().anyMatch(box -> box.contains(hull)), variant + " hole in the hull at " + z);
            }
            wreck.discard();
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void liveWreckExplodes(GameTestHelper test) {
        var wreck = wreck(test, WingVariant.GERAN_4);
        Vec3 tail = wreck.center().add(OrientedBox.rotate(wreck.orientation(1), new Vec3(0, 0, -1)));
        shoot(wreck, tail);
        test.assertTrue(wreck.isAlive(), "A round in the tail set off the wreck");
        shoot(wreck, wreck.center().add(OrientedBox.rotate(wreck.orientation(1), new Vec3(0, 0, 1.8))));
        test.assertTrue(wreck.isRemoved(), "The live warhead ignored a round");
        // An open cover does not make it safe.
        var open = wreck(test, WingVariant.GERAN_2_WHITE);
        var player = player(test);
        player.setPos(open.position().add(1.5, 0, 0));
        work(test, open, player, GeranWreck.State.OPEN);
        shoot(open, open.center().add(OrientedBox.rotate(open.orientation(1), new Vec3(0, 0, 1.8))));
        test.assertTrue(open.isRemoved(), "The warhead under the open cover ignored a round");
        test.succeed();
    }

    /** Shoots a target down and reports whether its charge went off on the ground. */
    private static boolean crash(GameTestHelper test, String model, boolean dud) {
        for (int i = 1; i < 14; i++) for (int j = 1; j < 14; j++) for (int y = 0; y < 2; y++) test.setBlock(i, y, j, Blocks.STONE);
        var craft = TargetCommand.models().get(model).apply(test.getLevel());
        craft.hang(Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(7, 8, 7))), 0);
        test.getLevel().addFreshEntity(craft);
        craft.setDud(dud);
        int[] blasts = {0};
        java.util.function.Consumer<net.neoforged.neoforge.event.level.ExplosionEvent.Start> count = event -> {
            if (event.getExplosion().getDirectSourceEntity() == craft
                    || event.getExplosion().center().distanceTo(craft.position()) < 3) blasts[0]++;
        };
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.ExplosionEvent.Start.class, count);
        try {
            if (craft instanceof Hornet wing) {
                for (int i = 0; i < 6 && !wing.shotDown(); i++) wing.puncture(wing.position(), 1);
            } else for (int i = 0; i < 2; i++) {
                int index = i;
                var blade = new Airframe(craft, 1).boxes().stream().filter(b -> b.part == OrientedBox.Part.BLADE && b.index == index).findFirst().orElseThrow();
                var shot = new Arrow(craft.level(), 0, 0, 0, new ItemStack(Items.ARROW), null);
                Vec3 up = OrientedBox.rotate(blade.rotation, new Vec3(0, 1, 0));
                shot.setPos(blade.center.add(up));
                shot.setDeltaMovement(up.scale(-2));
                craft.tick();
                craft.hurt(craft.damageSources().arrow(shot, null), 9);
            }
            test.assertTrue(craft.isAlive() && blasts[0] == 0, model + " exploded in the air");
            // The state of the fall has to survive a save.
            craft.load(craft.saveWithoutId(new CompoundTag()));
            test.assertTrue(craft.dud() == dud, model + " forgot its charge");
            for (int i = 0; i < 200 && craft.isAlive(); i++) craft.tick();
        } finally {
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(count);
        }
        test.assertTrue(blasts[0] < 2, model + " exploded " + blasts[0] + " times");
        test.assertTrue(blasts[0] == 0 || craft.isRemoved(), model + " survived its own explosion");
        if (blasts[0] == 0) test.assertTrue(craft.isRemoved() == craft instanceof Hornet, model + " removed without an explosion");
        craft.discard();
        return blasts[0] == 1;
    }

    @GameTest(template = "flight")
    public static void shotDownDronesExplodeOnTheGround(GameTestHelper test) {
        for (var model : TargetCommand.models().keySet()) {
            boolean geran = model.startsWith("geran");
            test.assertTrue(crash(test, model, false) == !model.equals("mavic") && wrecks(test).isEmpty(), model + " did not explode");
            test.assertTrue(!crash(test, model, true), model + " exploded with a failed charge");
            test.assertTrue(wrecks(test).size() == (geran ? 1 : 0), model + " left " + wrecks(test).size() + " wrecks");
            wrecks(test).forEach(GeranWreck::discard);
        }
        // One charge in ten fails.
        int failed = 0;
        for (int i = 0; i < 2000; i++) {
            var craft = KvnMod.FLYING_DRONE.get().create(test.getLevel());
            if (craft.dud()) failed++;
        }
        test.assertTrue(failed > 140 && failed < 260, "Failed charges: " + failed + " of 2000");
        test.succeed();
    }

    // The tail touches the ground in the same tick as the nose. It must not turn a hit into a wreck.
    @GameTest(template = "flight")
    public static void intactGeranAlwaysExplodesOnTheGround(GameTestHelper test) {
        int broken = 0, dives = 0;
        for (var variant : new WingVariant[]{WingVariant.GERAN_2_WHITE, WingVariant.GERAN_4}) {
            for (int pitch : new int[]{40, 52, 62, 75, 88}) for (int phase = 0; phase < 6; phase++) {
                for (int i = 1; i < 14; i++) for (int j = 1; j < 14; j++) test.setBlock(i, 1, j, Blocks.STONE);
                var course = Vec3.directionFromRotation(pitch, 0);
                double speed = variant == WingVariant.GERAN_4 ? 4 : 2.1;
                var craft = variant.aircraftType().create(test.getLevel());
                craft.moveTo(Vec3.atCenterOf(test.absolutePos(new BlockPos(7, 2, 7)))
                        .subtract(course.scale(5.5 + phase * speed / 6)), 0, pitch);
                var saved = craft.saveWithoutId(new net.minecraft.nbt.CompoundTag());
                saved.putLong("Start", test.getLevel().getGameTime() - 90);
                saved.putUUID("Launcher", java.util.UUID.randomUUID());
                saved.remove("NetQw");
                craft.readAdditionalSaveData(saved);
                craft.setDeltaMovement(course.scale(speed));
                test.getLevel().addFreshEntity(craft);
                for (int i = 0; i < 30 && craft.isAlive(); i++) craft.tick();
                test.assertTrue(craft.isRemoved(), variant + " did not reach the ground at " + pitch);
                test.assertTrue(wrecks(test).isEmpty(), variant + " left a wreck after a dive at " + pitch + ", phase " + phase);
                dives++;
                if (craft.downed()) broken++;
            }
        }
        com.mojang.logging.LogUtils.getLogger().info("Tail broken by the impact itself in {} of {} dives", broken, dives);
        test.succeed();
    }

    @GameTest(template = "flight", timeoutTicks = 200)
    public static void fallCommand(GameTestHelper test) {
        var craft = hang(test, WingVariant.GERAN_4);
        var server = test.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withLevel(test.getLevel())
                .withPosition(craft.position()).withSuppressedOutput(), "kvn fall spin");
        test.assertTrue(craft.burning() && FallPattern.of(craft.fallMask()) == FallPattern.SPIN, "Command did not shoot down the target");
        craft.discard();
        test.succeed();
    }

    private static void shoot(GeranWreck wreck, Vec3 at) {
        var shot = new Arrow(wreck.level(), 0, 0, 0, new ItemStack(Items.ARROW), null);
        shot.setPos(at.add(0, 1, 0));
        shot.setDeltaMovement(0, -1.6, 0);
        wreck.hurt(wreck.damageSources().arrow(shot, null), 9);
    }

    /** The button stays down: the client repeats the click every four ticks. */
    private static void work(GameTestHelper test, GeranWreck wreck, FakePlayer player, GeranWreck.State goal) {
        var data = (net.minecraft.world.level.storage.ServerLevelData)test.getLevel().getLevelData();
        long start = data.getGameTime();
        int clicks = 0;
        for (; clicks < 40 && wreck.state() != goal; clicks++) {
            wreck.interact(player, InteractionHand.MAIN_HAND);
            data.setGameTime(data.getGameTime() + 4);
        }
        data.setGameTime(start);
        test.assertTrue(wreck.state() == goal && clicks > 9, goal + " after " + clicks + " clicks");
    }

    private static FakePlayer player(GameTestHelper test) {
        return new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "sapper"));
    }
}
