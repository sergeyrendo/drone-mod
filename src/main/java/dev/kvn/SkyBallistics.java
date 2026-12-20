package dev.kvn;

import net.minecraft.world.phys.Vec3;

/** SkyRanger's in-game round. Distances in blocks, time in Minecraft ticks. */
public final class SkyBallistics {
    public static final double MUZZLE = 4.33;
    static final double SPEED = 10;
    static final double GRAVITY = 0.024;
    public static final double LIFETIME = (SkyRadar.RANGE - MUZZLE) / SPEED;

    record Solution(Vec3 aim, double ticks) {
        boolean inRange() { return ticks <= LIFETIME; }
    }

    public static Vec3 position(Vec3 muzzle, Vec3 velocity, double age) {
        double[] xyz = { muzzle.x, muzzle.y, muzzle.z };
        NativeCore.position(xyz, velocity.x, velocity.y, velocity.z, age, GRAVITY);
        return new Vec3(xyz[0], xyz[1], xyz[2]);
    }

    static Solution solve(Vec3 pivot, Vec3 carrier, Vec3 target, Vec3 motion) {
        Vec3 drift = motion.subtract(carrier);
        double[] xyz = { target.x, target.y, target.z };
        double ticks = NativeCore.solve(xyz, pivot.x, pivot.y, pivot.z,
                drift.x, drift.y, drift.z, MUZZLE, SPEED, GRAVITY, LIFETIME);
        return new Solution(new Vec3(xyz[0], xyz[1], xyz[2]), ticks);
    }
}
