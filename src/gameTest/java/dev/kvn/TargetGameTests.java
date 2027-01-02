package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class TargetGameTests {
    private static void run(GameTestHelper test, String command) {
        var server = test.getLevel().getServer();
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(test.getLevel()).withSuppressedOutput(), command);
    }

    // Commands do not accept the exponent in large coordinates.
    private static String text(Vec3 p) {
        return String.format(java.util.Locale.ROOT, "%.3f %.3f %.3f", p.x, p.y, p.z);
    }

    private static List<Drone> targets(GameTestHelper test) {
        var center = Vec3.atCenterOf(test.absolutePos(new BlockPos(7, 7, 7)));
        return test.getLevel().getEntitiesOfClass(Drone.class, AABB.ofSize(center, 16, 24, 16));
    }

    private static Drone spawn(GameTestHelper test, String model) {
        var at = Vec3.atCenterOf(test.absolutePos(new BlockPos(7, 7, 7)));
        run(test, "kvn spawn " + model + " " + text(at) + " 35");
        var found = targets(test);
        test.assertTrue(found.size() == 1, model + " was not spawned");
        return found.getFirst();
    }

    /** A real arrow, including vanilla's own search for the entity on its path. */
    private static Arrow shoot(Drone craft, OrientedBox part) {
        var arrow = new Arrow(craft.level(), 0, 0, 0, new ItemStack(Items.ARROW), null);
        Vec3 up = OrientedBox.rotate(part.rotation, new Vec3(0, 1, 0));
        arrow.setPos(part.center.add(up));
        arrow.setDeltaMovement(up.scale(-2));
        arrow.tick();
        return arrow;
    }

    private static OrientedBox part(Drone craft, OrientedBox.Part part, int index) {
        return new Airframe(craft, 1).boxes().stream().filter(b -> b.part == part && b.index == index)
                .findFirst().orElseThrow();
    }

    @GameTest(template = "flight")
    public static void targetsHangUntilShotDown(GameTestHelper test) {
        for (var model : TargetCommand.models().keySet()) {
            var craft = spawn(test, model);
            Vec3 start = craft.position();
            for (int i = 0; i < 40; i++) craft.tick();
            test.assertTrue(craft.isAlive() && craft.hanging() && craft.position().equals(start), model + " drifted");
            test.assertTrue(craft.getBoundingBox() instanceof ModelBounds && craft.telemetry()[12] > 0, model + " idle");

            if (craft instanceof Hornet wing) {
                shoot(craft, part(craft, OrientedBox.Part.BODY, 0));
                test.assertTrue(wing.holes().length == 4, model + " was not punctured");
                craft.tick();
                test.assertTrue(craft.hanging() == !wing.burning(), model + " first hole");
                for (int i = 0; i < 3 && !wing.burning(); i++) wing.puncture(craft.position(), 1);
                test.assertTrue(wing.burning(), model + " does not burn");
            } else {
                int blades = craft instanceof Mavic ? 2 : 1;
                for (int i = 0; i < blades; i++) {
                    test.assertTrue(craft.hanging(), model + " fell too early");
                    shoot(craft, part(craft, OrientedBox.Part.BLADE, i));
                    test.assertTrue(craft.brokenRotor(i), model + " missed blade " + i);
                    craft.tick();
                }
            }
            for (int i = 0; i < 8 && craft.isAlive(); i++) craft.tick();
            test.assertTrue(!craft.hanging() && craft.getY() < start.y - .1, model + " did not fall");
            run(test, "kvn clear");
            test.assertTrue(craft.isRemoved(), model + " was not cleared");
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void targetPayloadExplodes(GameTestHelper test) {
        for (var model : List.of("geran_4", "geran_2_white", "swift", "mavic_promo")) {
            var craft = spawn(test, model);
            var pod = new Airframe(craft, 1).boxes().stream()
                    .filter(b -> b.part == OrientedBox.Part.POD).findFirst().orElseThrow();
            if (craft instanceof Hornet wing) wing.intercept(pod.center, pod.part, 2);
            else {
                var arrow = new Arrow(craft.level(), 0, 0, 0, new ItemStack(Items.ARROW), null);
                arrow.setPos(pod.center.subtract(0, .01, 0));
                arrow.setDeltaMovement(0, .02, 0);
                craft.hurt(craft.damageSources().arrow(arrow, null), 9);
            }
            test.assertTrue(craft.isRemoved(), model + " payload did not go off");
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void targetSurvivesReload(GameTestHelper test) {
        var craft = spawn(test, "geran_2_black");
        var saved = craft.saveWithoutId(new CompoundTag());
        craft.discard();
        var loaded = WingVariant.GERAN_2_BLACK.aircraftType().create(test.getLevel());
        loaded.load(saved);
        test.getLevel().addFreshEntity(loaded);
        Vec3 start = loaded.position();
        for (int i = 0; i < 20; i++) loaded.tick();
        test.assertTrue(loaded.hanging() && loaded.position().equals(start), "Fell after reload");
        run(test, "kvn clear");
        test.assertTrue(loaded.isRemoved(), "Tag lost after reload");

        // No room inside terrain.
        test.setBlock(new BlockPos(7, 7, 7), Blocks.STONE);
        var at = Vec3.atCenterOf(test.absolutePos(new BlockPos(7, 7, 7)));
        run(test, "kvn spawn geran_4 " + text(at));
        test.assertTrue(targets(test).isEmpty(), "Spawned inside a block");
        test.succeed();
    }

    // TaCZ clips the bounds after moving them five ticks back along the flight path.
    @GameTest(template = "flight")
    public static void gunshotsReachMovingAircraft(GameTestHelper test) {
        for (var model : TargetCommand.models().keySet()) {
            var craft = spawn(test, model);
            craft.refreshHull();
            var velocity = new Vec3(3, .5, 4);
            var bounds = craft.getBoundingBox().expandTowards(velocity).move(velocity.scale(-5));
            var body = new Airframe(craft, 1).boxes().getFirst();
            Vec3 up = OrientedBox.rotate(body.rotation, new Vec3(0, 1, 0));
            Vec3 from = body.center.add(up), to = body.center.subtract(up);
            test.assertTrue(bounds.clip(from, to).isPresent(), model + " bullet passed through");
            Vec3 shift = velocity.scale(-5);
            test.assertTrue(bounds.clip(from.add(shift), to.add(shift)).isEmpty(), model + " hit in empty air");
            craft.discard();
        }
        test.succeed();
    }
}
