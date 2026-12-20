package dev.kvn;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** One JNI transition per flight step. Each call only borrows its arrays for the duration of the tick. */
final class FlightPhysics {
    static { NativeLoader.load(); }

    private FlightPhysics() {}

    // Velocity, quaternion, power, motor, yaw rate, pending mouse deltas, cable angles and winding.
    static native void fpv(double[] input, double[] result);
    // Velocity, body angles, gimbal target, camera yaw, power.
    static native void mavic(double[] input, double[] result);
    // Speed, body angles, bank, turn rate, pitch rate, release flag.
    static native void hornet(double[] input, double[] result);
    // Impact and bounce return linear motion then angular motion.
    static native void catchNet(double[] input, double[] result);
    static native void tumble(double[] input, double[] result);
    static native void rebound(double[] input, double[] result);
    // Velocity, quaternion and yaw rate after rotor failure.
    static native void damaged(double[] input, double[] result);
    static native void body(double[] velocityAndYaw, double[] quaternion);
    static native float pan(float x, float y, float z, float w);
    static native void lens(double[] orientationAndPivots, double[] origin);
    static native void motor(float[] phaseAndPower, float angle, int power, boolean mavic);
    static native void interpolateRotor(float[] phaseAndStep, float serverAngle);
    static native void viewRings(int[] offsets);
    static native int route(int[] columns, double x, double z, double vx, double vz, int lookahead);
    private static native void unpowered(double[] input, double[] result);

    static Vec3 fall(Vec3 velocity, boolean landed) {
        double[] next = new double[3];
        unpowered(new double[]{velocity.x, velocity.y, velocity.z, landed ? 1 : 0}, next);
        return velocity(next);
    }

    static Vec3 spin(double[] result) {
        return new Vec3(result[3], result[4], result[5]);
    }

    static Quaternionf rotation(double[] result) {
        return new Quaternionf((float) result[3], (float) result[4], (float) result[5], (float) result[6]);
    }

    static Vec3 velocity(double[] result) {
        return new Vec3(result[0], result[1], result[2]);
    }
}
