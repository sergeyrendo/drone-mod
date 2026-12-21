package dev.kvn;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;

/** Run through the packaged JNI library, including array and boolean arguments. */
public final class NativeCommonTest {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        double[] springs = new double[18];
        springs[4] = -0.125;
        long wheels = NativeCommon.packWheels(springs, 0);
        check(NativeCommon.wheelHeight(0, wheels, 4, 1) == -2, "Negative wheel height");
        check(NativeCommon.beltLift(0, wheels, 0, 0.5f) == -1, "Track follows wheel");
        check(NativeCommon.engineLoad(0.1, -1, 1) == 62, "Braking during turn");
        check(NativeCommon.advanceHatches(1, 31, 24, 24) == (1 << 27), "Driver hatch end stop");
        int layout = NativeCommon.legacyLayout(3);
        check(NativeCommon.drumCount(layout) == 3 && NativeCommon.slotType(layout, 2) == 3, "Legacy drum");
        check(NativeCommon.selectContact(new double[]{0,0,20, 0,0,8}, 0,0,1) == 1, "Radar selection");
        double[] history = new double[6];
        int samples = NativeCommon.trackContact(history, 0, 0, 0, 5, 0, 0, 0);
        samples = NativeCommon.trackContact(history, samples, 1, 0, 5, 0, 0, 0);
        check(samples == 2 && history[3] == 1, "Measured velocity");
        check(NativeCommon.sightState(6, true, false, 0, 0, 10, 0, 0, 1) == SkyRanger.READY, "Aligned sight");

        double[] launch = new double[6];
        NativeCommon.launchNet(launch, -1, 1, 0, 0, 0, 1);
        check(launch[0] == -0.14 && launch[5] == 1.25, "Left hand net launch");
        double[] motion = new double[3];
        NativeCommon.advanceNet(motion, 0, 0, launch[5]);
        check(motion[1] == -0.018 && motion[2] == 1.2, "Net motion");
        check(NativeCommon.lockScore(0, 0, 8, 0, 0, 1, 128, false) == 1, "Acquire");
        motion[0] = motion[1] = 0;
        motion[2] = 4;
        check(!NativeCommon.missileStep(motion, 0, 0, 0) && motion[2] == 1.65, "First projectile step");
        check(NativeCommon.missileStep(motion, 0, 0, 1), "Final projectile step");
        NativeCommon.grenadeVelocity(motion, 0, -2, 0, 0.125);
        check(motion[0] == 0 && motion[1] == -1.6 && motion[2] == 0, "Vertical drop with drag");

        check(SkyArmor.hatch(1, 100).degrees() == 180, "Hatch upper limit");
        check(SkyArmor.coverAngle(-10, 4) == 0, "Cover lower limit");
        check(Math.abs(SkyArmor.coverAngle(80, 4) - 54.789526f) < 1e-5, "Cover upper limit");
        legacyDevice();
        System.out.println("Common gameplay JNI checks passed");
    }

    private static void legacyDevice() {
        SharedConstants.tryDetectVersion();
        var stack = new CompoundTag();
        stack.putString("id", "kvn:laptop");
        stack.putByte("Count", (byte) 1);
        var link = new CompoundTag();
        var drone = new java.util.UUID(123, 456);
        link.putUUID("Drone", drone);
        stack.put("tag", link);
        var converted = StackData.upgradeNested(stack);
        check(converted.getString("id").equals("kvn:laptop") && converted.getInt("count") == 1, "Legacy device");
        var data = converted.getCompound("components").getCompound("minecraft:custom_data");
        check(drone.equals(data.getUUID("Drone")), "Preserve 1.20.1 pairing");
        check(StackData.upgradeNested(converted) == converted, "Modern stack already upgraded");
    }
}
