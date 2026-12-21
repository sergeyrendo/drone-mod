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
        test.assertTrue(drone.power() == 62, "Throttle not set");
        var orientation = drone.orientation(1);
        var start = drone.position();
        FlightControl.stop(radio, level);
        for (int i = 0; i < 50; i++) {
            drone.tickCount++;
            drone.tick();
        }
        test.assertTrue(!drone.controlledBy(pilot) && drone.power() == 62, "TX12 exit changed power");
        test.assertTrue(Math.abs(orientation.dot(drone.orientation(1))) > 0.99999, "Held steering after exit");
        test.assertTrue(drone.getY() > start.y && drone.position().subtract(start).horizontalDistance() > 0.5,
                "Powered flight stopped or levelled on exit");
        FlightControl.activate(pilot, radio, drone);
        test.assertTrue(drone.controlledBy(pilot) && drone.power() == 62, "Reconnect reset power");
        drone.steer(pilot, -1, 0, 0, 0);
        drone.tick();
        test.assertTrue(drone.power() == 61, "Control did not resume");
        pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        drone.tick();
        test.assertTrue(!drone.controlledBy(pilot) && drone.power() == 61, "Item switch reset power");
        port.release();
        drone.tick();
        test.assertTrue(drone.power() == 0 && !drone.signal(), "Held power after cable loss");
        drone.discard();
    }
}
