package dev.kvn;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class FlightGameTests {
    @GameTest(template = "flight")
    public static void fleetHold(GameTestHelper test) {
        // Real server entity ticks including voxel queries, persistence and JNI.
        var fleet = new Mavic[25];
        for (int i = 0; i < fleet.length; i++) {
            var d = test.spawn(KvnMod.MAVIC_ENTITY.get(), 1 + 2 * (i % 5), 5, 1 + 2 * (i / 5));
            d.setPos(d.position().add(0, 40, 0));
            CompoundTag tag = d.saveWithoutId(new CompoundTag());
            tag.putBoolean("Hovering", true);
            d.readAdditionalSaveData(tag);
            fleet[i] = d;
        }
        Vec3 start = fleet[0].position();
        test.runAfterDelay(60, () -> {
            double cost = 0;
            for (var d : fleet) {
                test.assertTrue(d.isAlive() && d.telemetry()[27] < 1 && d.telemetry()[27] > .98, "Fleet battery state");
                test.assertTrue(Math.abs(d.getY() - start.y) < .5 && d.getDeltaMovement().length() < .03, "Fleet unstable");
                cost += d.telemetry()[26];
                d.discard();
            }
            com.mojang.logging.LogUtils.getLogger().info("KVN 25 hovering craft, current native tick sum {} us", cost);
            test.succeed();
        });
    }

    @GameTest(template = "flight")
    public static void depletedBattery(GameTestHelper test) {
        var mavic = test.spawn(KvnMod.MAVIC_ENTITY.get(), 5, 6, 5);
        var battery = new ItemStack(KvnMod.MAVIC.get());
        StackData.update(battery, tag -> tag.putDouble("Charge", 0.));
        mavic.loadCharge(battery);
        test.assertTrue(!mavic.signal() && mavic.flightVelocity(Vec3.ZERO, true).y < 0 && mavic.power() == 0,
                "Empty battery powered a motor");
        mavic.discard();
        test.succeed();
    }
}
