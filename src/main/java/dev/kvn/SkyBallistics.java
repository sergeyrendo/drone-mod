package dev.kvn;

import net.minecraft.world.phys.Vec3;

/** SkyRanger's in-game round. Distances in blocks, time in Minecraft ticks. */
public final class SkyBallistics {
    public static final double MUZZLE = 4.33;
    static final double SPEED = 10;
    static final double GRAVITY = 0.024;
    public static final double LIFETIME = (SkyRadar.RANGE-MUZZLE)/SPEED;

    record Solution(Vec3 aim, double ticks) {
        boolean inRange() { return ticks <= LIFETIME; }
    }

    public static Vec3 position(Vec3 muzzle, Vec3 velocity, double age) {
        return muzzle.add(velocity.scale(age)).add(0,-0.5*GRAVITY*age*age,0);
    }

    // The gunner aims from the trunnion. Only travel beyond the muzzle
    // takes time. Each pass recomputes the flight duration to the new point.
    static Solution solve(Vec3 pivot, Vec3 carrier, Vec3 target, Vec3 motion) {
        Vec3 drift = motion.subtract(carrier);
        double ticks = Math.max(0,(target.distanceTo(pivot)-MUZZLE)/SPEED);
        Vec3 aim = target;
        for (int i=0; i<10; i++) {
            aim = target.add(drift.scale(ticks)).add(0,0.5*GRAVITY*ticks*ticks,0);
            double next = Math.max(0,(aim.distanceTo(pivot)-MUZZLE)/SPEED);
            if (Math.abs(next-ticks)<1e-5) return new Solution(aim,next);
            if (next>2*LIFETIME) break;
            ticks = next;
        }
        return new Solution(target,Double.POSITIVE_INFINITY);
    }
}
