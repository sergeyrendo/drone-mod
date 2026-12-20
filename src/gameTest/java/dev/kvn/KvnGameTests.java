package dev.kvn;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTest;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.nbt.CompoundTag;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class KvnGameTests {
    @GameTest(template = "flight")
    public static void aircraft(GameTestHelper test) {
        var drone = test.spawn(KvnMod.FLYING_DRONE.get(), 2, 4, 2);
        var mavic = test.spawn(KvnMod.MAVIC_ENTITY.get(), 5, 4, 5);
        var sky = test.spawn(KvnMod.SKYRANGER_ENTITY.get(), 9, 2, 9);
        var radio = new ItemStack(KvnMod.CONTROLLER.get());
        StackData.update(radio, tag -> tag.putUUID("Drone", drone.getUUID()));
        test.assertTrue(FlightControl.paired(radio.copy(), drone), "radio link");
        test.assertTrue(!sky.armor().boxes().isEmpty(), "empty SkyArmor");
        var pos = drone.getY();
        test.assertTrue(mavic.getPickResult().is(KvnMod.MAVIC.get()), "default Mavic item");
        test.assertTrue(drone.flightVelocity(Vec3.ZERO, false).y < 0, "native gravity");
        test.runAfterDelay(3, () -> {
            test.assertTrue(drone.isAlive() && mavic.isAlive() && sky.isAlive(), "spawn failure");
            test.assertTrue(drone.getY() < pos && mavic.getY() < pos, "no motion");
            test.assertTrue(new Airframe(drone, 1).bounds().getXsize() > 0, "missing hull");
            test.succeed();
        });
    }

    @GameTest(template = "flight")
    public static void netAndPersistence(GameTestHelper test) {
        var mavic = test.spawn(KvnMod.MAVIC_ENTITY.get(), 3, 5, 3);
        mavic.catchInNet(mavic.position().add(0.25, 0, 0), new Vec3(0, 0, 0.3));
        CompoundTag saved = mavic.saveWithoutId(new CompoundTag());
        var copy = new Mavic(KvnMod.MAVIC_ENTITY.get(), test.getLevel());
        copy.load(saved);
        test.assertTrue(copy.netted() && copy.damaged(), "net state did not survive loading");
        test.assertTrue(!copy.analogVideo(), "trapped camera should not transmit");
        test.runAfterDelay(3, () -> {
            test.assertTrue(mavic.isAlive() && mavic.getDeltaMovement().y < 0, "no net tumble");
            test.succeed();
        });
    }

    @GameTest(template = "flight")
    public static void cargoAndAirframes(GameTestHelper test) {
        var mavic = test.spawn(KvnMod.MAVIC_ENTITY.get(), 4, 4, 4);
        var original = new ItemStack(KvnMod.MAVIC_PROMO.get());
        mavic.loadItem(original);
        test.assertTrue(mavic.load() == Drum.SIZE, "empty default rack");
        mavic.drum.setItem(1, new ItemStack(KvnMod.FINNED.get()));
        mavic.drum.setItem(2, new ItemStack(KvnMod.VOG.get()));
        mavic.drum.removeItem(4, 1);
        var packed = mavic.getPickResult();
        var copy = new Mavic(KvnMod.MAVIC_ENTITY.get(), test.getLevel());
        copy.loadItem(packed);
        test.assertTrue(copy.layout() == mavic.layout() && copy.load() == 4, "rack layout changed");
        test.assertTrue(copy.drum.getItem(2).is(KvnMod.VOG.get()), "lost variant in slot 2");
        var hull = new Airframe(mavic, 1);
        var first = hull.boxes().getFirst().center;
        test.assertTrue(hull.pick(mavic, first.add(0, 3, 0), first.add(0, -3, 0)) != null, "ray missed the frame");

        var hornet = test.spawn(KvnMod.HORNET_ENTITY.get(), 9, 5, 9);
        test.assertTrue(new Airframe(hornet, 1).boxes().size() == 15, "missing Hornet parts");
        test.assertTrue(hornet.flightVelocity(Vec3.ZERO, false).lengthSqr() > 0, "stationary Hornet");
        test.succeed();
    }
}
