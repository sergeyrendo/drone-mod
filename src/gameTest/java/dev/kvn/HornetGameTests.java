package dev.kvn;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class HornetGameTests {
    @GameTest(template = "flight")
    public static void hornetRightDrift(GameTestHelper test) {
        var level = test.getLevel();
        var craft = test.spawn(KvnMod.HORNET_ENTITY.get(), 5, 6, 5);
        var saved = craft.saveWithoutId(new CompoundTag());
        saved.putLong("Start", level.getGameTime() - 90);
        craft.readAdditionalSaveData(saved);
        for (int yaw : new int[]{0, 90, 180, -90}) {
            craft.setYRot(yaw);
            Vec3 right = Vec3.directionFromRotation(0, yaw + 90);
            for (int power : new int[]{0, 1, 25, 65, 100}) {
                craft.getEntityData().set(Drone.POWER, power);
                Vec3 velocity = craft.flightVelocity(craft.getLookAngle(), true);
                double drift = velocity.dot(right) / velocity.horizontalDistance();
                test.assertTrue(drift > 0.008 && drift < 0.0095, "Incorrect drift at " + yaw + " / " + power);
                test.assertTrue(craft.getYRot() == yaw, "Sideslip accumulated into yaw");
            }
        }
        saved.putLong("Start", level.getGameTime() - 2);
        craft.readAdditionalSaveData(saved);
        craft.setYRot(0);
        test.assertTrue(Math.abs(craft.flightVelocity(Vec3.ZERO, true).x) < 0.0001, "Drift on launch rail");
        craft.discard();
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void hornetDive(GameTestHelper test) {
        var level = test.getLevel();
        var pilot = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "hornet-test"));
        var craft = test.spawn(KvnMod.HORNET_ENTITY.get(), 5, 6, 5);
        var saved = craft.saveWithoutId(new CompoundTag());
        saved.putLong("Start", level.getGameTime() - 90);
        craft.readAdditionalSaveData(saved);
        craft.setPos(craft.position().add(0, 100, 0));
        pilot.moveTo(craft.getX(), craft.getY() - 10, craft.getZ(), 0, 0);
        craft.connect(pilot);
        craft.setYRot(0);
        craft.setXRot(55);
        craft.designate(pilot, craft.position().add(0, Hornet.PIVOT - 35, 2));
        test.assertTrue(craft.waypoint() != null, "Nearby downward click was rejected");
        Vec3 velocity = craft.getLookAngle().scale(1.55);
        for (int tick = 0; tick < 30; tick++) {
            Vec3 next = craft.flightVelocity(velocity, true);
            test.assertTrue(next.length() > velocity.length() && next.y < 0, "Dive braked on tick " + tick);
            craft.setPos(craft.position().add(next));
            velocity = next;
        }
        test.assertTrue(craft.waypoint() == null, "Passed waypoint did not release");
        test.assertTrue(craft.power() == 65 && velocity.length() > 1.9, "Unexpected loss of thrust or speed");
        craft.steer(pilot, -1, 0, 0, 0);
        for (int tick = 0; tick < 1200; tick++) {
            velocity = craft.flightVelocity(velocity, true);
        }
        test.assertTrue(craft.power() == 0 && velocity.y < 0 && velocity.y > -0.06
                && velocity.horizontalDistance() > 0.55, "Failed to settle into an unpowered glide");
        craft.discard();
        test.succeed();
    }
}
