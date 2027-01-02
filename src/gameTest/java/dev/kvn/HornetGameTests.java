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
    public static void hornetPuncturesFollowModel(GameTestHelper test) {
        var craft = test.spawn(KvnMod.HORNET_ENTITY.get(), 5, 6, 5);
        var rotation = new org.joml.Quaternionf().rotationY(1.31f).rotateZ(.51f);
        craft.getEntityData().set(Drone.ROTATION, rotation);
        Vec3 center = craft.position().add(0,Hornet.PIVOT,0);
        Vec3 wing = center.add(OrientedBox.rotate(rotation,new Vec3(.75,.08,0)));
        craft.puncture(wing,2);
        int[] cuts = craft.holes();
        test.assertTrue(cuts.length==4 && cuts[0]==3072 && cuts[2]==0, "Cut must stay in wing coordinates");
        var saved=craft.saveWithoutId(new CompoundTag());
        craft.puncture(center,2);
        craft.puncture(center,2);
        test.assertTrue(craft.burning() && craft.damaged() && !craft.isRemoved(),"Expected burning stage");
        craft.readAdditionalSaveData(saved);
        test.assertTrue(!craft.burning() && craft.damagePoints()==0 && craft.wingDamage(1)==2 && java.util.Arrays.equals(craft.holes(),cuts),
                "Reload lost the original hole");
        craft.setInvulnerable(true);
        craft.puncture(wing,2);
        test.assertTrue(craft.wingDamage(1)==2,"Invulnerability did not protect skin");
        craft.setInvulnerable(false);
        for (int i=0;i<3;i++) craft.puncture(center,2);
        test.assertTrue(craft.isRemoved(),"Fatal hit should remove the aircraft");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void hornetRightDrift(GameTestHelper test) {
        var level = test.getLevel();
        var craft = test.spawn(KvnMod.HORNET_ENTITY.get(), 5, 6, 5);
        var saved = craft.saveWithoutId(new CompoundTag());
        saved.putLong("Start", level.getGameTime() - 90);
        craft.readAdditionalSaveData(saved);
        // Wind is world-relative, so its lateral component changes sign on a reciprocal heading.
        for (int yaw : new int[]{0, 90, 180, -90, 37}) {
            for (int power : new int[]{0, 1, 25, 65, 100}) {
                craft.readAdditionalSaveData(saved);
                craft.setYRot(yaw);
                craft.getEntityData().set(Drone.ROTATION, new org.joml.Quaternionf().rotationY((float)-Math.toRadians(yaw)));
                Vec3 right = Vec3.directionFromRotation(0, yaw + 90);
                craft.getEntityData().set(Drone.POWER, power);
                Vec3 velocity = craft.flightVelocity(craft.getLookAngle(), true);
                double wind = craft.crosswind();
                double initial = velocity.dot(right) * 20;
                if (yaw == 0 || yaw == 180) {
                    test.assertTrue(wind * Math.cos(Math.toRadians(yaw)) > 1, "Wind turned with airframe");
                    test.assertTrue(initial * wind > 0 && Math.abs(initial) < Math.abs(wind) / 4, "Wind must build gradually");
                }
                double drift = 0;
                for (int i = 0; i < 40; i++) {
                    velocity = craft.flightVelocity(velocity, true);
                    drift += velocity.dot(right);
                }
                test.assertTrue(Double.isFinite(drift) && Math.abs(drift) < 14, "Unbounded drift at " + yaw + " / " + power);
                if (yaw == 0 || yaw == 180) test.assertTrue(drift * wind > 0, "Inverted drift");
            }
        }
        saved.putLong("Start", level.getGameTime() - 2);
        craft.readAdditionalSaveData(saved);
        craft.setYRot(0);
        craft.getEntityData().set(Drone.ROTATION, new org.joml.Quaternionf());
        test.assertTrue(Math.abs(craft.flightVelocity(Vec3.ZERO, true).x) < 0.0001, "Drift on launch rail");
        craft.discard();
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void hornetWindDoesNotAddThrust(GameTestHelper test) {
        var craft = test.spawn(KvnMod.HORNET_ENTITY.get(), 5, 6, 5);
        var saved = craft.saveWithoutId(new CompoundTag());
        saved.putLong("Start", test.getLevel().getGameTime() - 7);
        craft.readAdditionalSaveData(saved);
        craft.setYRot(0);
        craft.setXRot(0);
        craft.getEntityData().set(Drone.POWER, 100);
        Vec3 velocity = new Vec3(0, 0, 2.2);
        for (int i = 0; i < 300; i++) velocity = craft.flightVelocity(velocity, true);
        Vec3 wind = NativeFlight.vector(craft.telemetry(), 23).scale(.05);
        double speed = velocity.subtract(wind).length() * 20;
        test.assertTrue(Math.abs(speed-36.26*1.5)<1.5 && Math.abs(velocity.y)<.04,
                "Unstable airspeed or altitude in a crosswind " + velocity);
        Vec3 coast = craft.flightVelocity(velocity, false);
        test.assertTrue(coast.dot(velocity) > .95 * velocity.lengthSqr() && craft.power() == 0,
                "Lost momentum on laptop exit");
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
        craft.getEntityData().set(Drone.ROTATION, new org.joml.Quaternionf().rotationX((float)Math.toRadians(55)));
        craft.designate(pilot, craft.position().add(0, Hornet.PIVOT - 35, 2));
        test.assertTrue(craft.waypoint() != null, "Nearby downward click was rejected");
        Vec3 velocity = craft.getLookAngle().scale(1.55);
        for (int tick = 0; tick < 30; tick++) {
            Vec3 next = craft.flightVelocity(velocity, true);
            test.assertTrue(next.subtract(velocity).length() < .18 && next.y < 0, "Discontinuous dive on tick " + tick);
            test.assertTrue(next.dot(Vec3.directionFromRotation(0, craft.getYRot() + 90)) > 0,
                    "Wind reversed in a diving turn");
            craft.setPos(craft.position().add(next));
            velocity = next;
        }
        test.assertTrue(craft.waypoint() == null, "Passed waypoint did not release");
        test.assertTrue(craft.power() == 65 && velocity.length() > 1.55, "Unexpected loss of thrust or speed");
        craft.steer(pilot, -1, 0, 0, 0);
        for (int tick = 0; tick < 1200; tick++) {
            velocity = craft.flightVelocity(velocity, true);
        }
        test.assertTrue(craft.power() == 0 && velocity.y < 0 && velocity.y > -0.14
                && velocity.horizontalDistance() > 0.55, "Failed to settle into an unpowered glide");
        craft.discard();
        test.succeed();
    }
}
