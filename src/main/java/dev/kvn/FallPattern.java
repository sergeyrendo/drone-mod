package dev.kvn;

import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/** How a fixed wing comes down after it was shot. native/src/flight/fall.rs flies the patterns in this order. */
enum FallPattern {
    DIVE, SPIRAL, SPIN, FLAT_SPIN, ROLL, TUMBLE, LEAF, ZOOM;

    static final int SHOT_DOWN = 16;
    /** Above this airspeed the flow rolls or throws the aircraft, below it the wing stalls. Metres per second. */
    private static final double FAST = 22;

    int mask(boolean left, int vigour) {
        return SHOT_DOWN | ordinal() << 5 | (left ? 256 : 0) | (vigour & 3) << 9;
    }

    static FallPattern of(int mask) { return values()[mask >> 5 & 7]; }

    /**
     * @param hit model-space point of the last hit, X to the left and Z to the nose
     * @param lost the wing that is gone: 1 left, -1 right, 0 none
     */
    static int choose(Vec3 hit, int lost, boolean wing, double tail, double speed, RandomSource random) {
        boolean fast = speed > FAST;
        FallPattern pattern;
        // The damaged side drops first.
        boolean left = random.nextBoolean();
        if (lost != 0) {
            left = lost > 0;
            pattern = fast ? pick(random, ROLL, 45, SPIRAL, 25, SPIN, 30) : pick(random, SPIN, 55, ROLL, 25, SPIRAL, 20);
        } else if (wing) {
            left = hit.x > 0;
            pattern = fast ? pick(random, ROLL, 40, SPIRAL, 30, SPIN, 20, LEAF, 10)
                    : pick(random, SPIN, 45, FLAT_SPIN, 25, SPIRAL, 15, LEAF, 15);
        } else if (hit.z < tail) {
            pattern = fast ? pick(random, TUMBLE, 35, ZOOM, 20, DIVE, 30, FLAT_SPIN, 15)
                    : pick(random, FLAT_SPIN, 35, SPIN, 30, DIVE, 35);
        } else {
            pattern = fast ? pick(random, DIVE, 35, SPIRAL, 20, ZOOM, 15, TUMBLE, 15, ROLL, 15)
                    : pick(random, DIVE, 40, SPIN, 30, LEAF, 30);
        }
        return pattern.mask(left, random.nextInt(4));
    }

    private static FallPattern pick(RandomSource random, Object... weighted) {
        int roll = random.nextInt(100);
        for (int i = 0; i < weighted.length; i += 2)
            if ((roll -= (Integer)weighted[i + 1]) < 0) return (FallPattern)weighted[i];
        return (FallPattern)weighted[0];
    }

    static int random(RandomSource random) {
        return values()[random.nextInt(values().length)].mask(random.nextBoolean(), random.nextInt(4));
    }

    static boolean valid(int mask) { return mask == 0 || (mask & ~2047) == 0 && (mask & 31) == SHOT_DOWN; }
}
