package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class ControllerGameTests {
    @GameTest(template = "flight")
    public static void fpvKeyboardThrottleFallsToZero(GameTestHelper test) {
        var pilot = KvnGameTests.crewMember(test);
        for (var drone : new Drone[]{test.spawn(KvnMod.FLYING_DRONE.get(), 3, 5, 5),
                test.spawn(KvnMod.SWIFT_ENTITY.get(), 7, 5, 5)}) {
            drone.connect(pilot);
            // Advance the actual flight controller without moving outside the test structure.
            checkPower(test, drone, pilot, 0, 50);
            for (int power = 52; power <= 100; power += 2) checkPower(test, drone, pilot, 1, power);
            checkPower(test, drone, pilot, 1, 100);
            checkPower(test, drone, pilot, 0, 99);
            checkPower(test, drone, pilot, 1, 100);
            for (int power = 99; power >= 0; power--) checkPower(test, drone, pilot, 0, power);
            checkPower(test, drone, pilot, 0, 0);
            checkPower(test, drone, pilot, 1, 2);
            checkPower(test, drone, pilot, -1, 0);
            drone.controls(new FlightControl.Keys(false, false, 0, 0, 0, 0, 0, false,
                    0, .5f, 0, 0, 0, 0, 0, 1, 1, 1));
            checkPower(test, drone, pilot, 0, 75);
            checkPower(test, drone, pilot, 0, 75);
            drone.discard();
        }
        test.succeed();
    }

    private static void checkPower(GameTestHelper test, Drone drone, ServerPlayer pilot, int key, int expected) {
        drone.tickCount++;
        drone.steer(pilot, key, 0, 0, 0);
        drone.flightVelocity(Vec3.ZERO, true);
        test.assertTrue(drone.power() == expected, drone.getType() + " throttle expected " + expected
                + ", got " + drone.power() + " on tick " + drone.tickCount);
    }

    @GameTest(template = "flight")
    public static void kvnLeavesGround(GameTestHelper test) {
        var level = test.getLevel();
        var pilot = KvnGameTests.crewMember(test);
        pilot.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(2, 3, 2))));
        level.addNewPlayer(pilot);
        try {
            for (int x = 3; x <= 7; x++) for (int z = 3; z <= 7; z++)
                test.setBlock(x, 2, z, net.minecraft.world.level.block.Blocks.STONE);
            var drone = test.spawn(KvnMod.FLYING_DRONE.get(), 5, 3, 5);
            var start = drone.getY();
            var pos = test.absolutePos(new BlockPos(2, 2, 2));
            level.setBlockAndUpdate(pos, KvnMod.FIBER_MODEM.get().defaultBlockState());
            var port = (FiberModem.Port) level.getBlockEntity(pos);
            test.assertTrue(port.connect(pilot, drone, 5000), "Cannot wire KVN on pad");
            var radio = new ItemStack(KvnMod.CONTROLLER.get());
            StackData.update(radio, tag -> tag.putUUID("Drone", drone.getUUID()));
            pilot.setItemInHand(InteractionHand.MAIN_HAND, radio);
            FlightControl.activate(pilot, radio, drone);
            for (int i = 0; i < 20; i++) {
                drone.steer(pilot, i < 10 ? 1 : 0, 0, 0, 0);
                drone.tick();
            }
            test.assertTrue(drone.power() == 60 && drone.isAlive() && !drone.damaged() && !drone.onGround()
                    && drone.getY() > start + .15 && drone.getDeltaMovement().y > 0,
                    "KVN failed to lift off after a short throttle pulse, height=" + (drone.getY() - start));
            port.release();
            drone.discard();
        } finally {
            level.removePlayerImmediately(pilot, Entity.RemovalReason.DISCARDED);
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void kvnHoldsThrottleAfterExit(GameTestHelper test) {
        var level = test.getLevel();
        // Make the owner discoverable without a client login and its mod payload handshake.
        var pilot = KvnGameTests.crewMember(test);
        pilot.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(2, 3, 2))));
        level.addNewPlayer(pilot);
        try {
            checkThrottle(test, pilot);
        } finally {
            level.removePlayerImmediately(pilot, Entity.RemovalReason.DISCARDED);
        }
        test.succeed();
    }

    private static void checkThrottle(GameTestHelper test, ServerPlayer pilot) {
        var level = test.getLevel();
        var drone = test.spawn(KvnMod.FLYING_DRONE.get(), 5, 6, 5);
        // Full thrust can now reach the test enclosure's barrier roof in under two seconds.
        // Exercise the held radio in open air above the structure.
        drone.setPos(drone.position().add(0, 40, 0));
        var pos = test.absolutePos(new BlockPos(2, 2, 2));
        level.setBlockAndUpdate(pos, KvnMod.FIBER_MODEM.get().defaultBlockState());
        var port = (FiberModem.Port) level.getBlockEntity(pos);
        test.assertTrue(port.connect(pilot, drone, 5000), "Cannot wire KVN");
        var radio = new ItemStack(KvnMod.CONTROLLER.get());
        StackData.update(radio, tag -> tag.putUUID("Drone", drone.getUUID()));
        pilot.setItemInHand(InteractionHand.MAIN_HAND, radio);
        FlightControl.activate(pilot, radio, drone);
        for (int i = 0; i < 12; i++) {
            drone.steer(pilot, 1, 1, 0.6f, -0.5f);
            drone.tick();
        }
        test.assertTrue(drone.power() == 74, "Throttle not set");
        double yawSpeed = Math.abs(drone.telemetry()[7]);
        var start = drone.position();
        FlightControl.stop(radio, level);
        for (int i = 0; i < 50; i++) {
            drone.tickCount++;
            drone.tick();
        }
        test.assertTrue(!drone.controlledBy(pilot) && drone.power() == 74, "TX12 exit changed power "
                + drone.power() + " at " + drone.position() + " damaged=" + drone.damaged() + " signal=" + drone.signal()
                + " alive=" + drone.isAlive() + " velocity=" + drone.getDeltaMovement() + " winding=" + drone.winding());
        test.assertTrue(yawSpeed > 0 && Math.abs(drone.telemetry()[7]) < .2 * yawSpeed, "Held steering after exit");
        test.assertTrue(drone.getY() > start.y && drone.position().subtract(start).horizontalDistance() > 0.5,
                "Powered flight stopped or levelled on exit");
        FlightControl.activate(pilot, radio, drone);
        test.assertTrue(drone.controlledBy(pilot) && drone.power() == 74, "Reconnect reset power");
        drone.steer(pilot, -1, 0, 0, 0);
        drone.tick();
        test.assertTrue(drone.power() == 72, "Control did not resume");
        pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        drone.tick();
        test.assertTrue(!drone.controlledBy(pilot) && drone.power() == 72, "Item switch reset power");
        port.release();
        drone.tick();
        test.assertTrue(drone.power() == 0 && !drone.signal(), "Held power after cable loss");
        drone.discard();
    }
}
