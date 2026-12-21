package dev.kvn;

import net.minecraft.world.phys.Vec3;

/** One JNI transition per flight step. Each call only borrows its arrays for the duration of the tick. */
final class FlightPhysics {
    static { NativeLoader.load(); }

    private FlightPhysics() {}

    // Impact and bounce return linear motion then angular motion.
    static native void catchNet(double[] input, double[] result);
    static native void gimbal(double[] bodyAndTarget, double[] camera);
    static native void joint(double[] bodyAndCamera, double[] panRoll);
    static native void lens(double[] orientationAndPivots, double[] origin);
    static native void viewRings(int[] offsets);
    static native int route(int[] columns, double x, double z, double vx, double vz, int lookahead);
    static Vec3 spin(double[] result) {
        return new Vec3(result[3], result[4], result[5]);
    }

    static Vec3 velocity(double[] result) {
        return new Vec3(result[0], result[1], result[2]);
    }
}
