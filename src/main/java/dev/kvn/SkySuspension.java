package dev.kvn;

/** Per-vehicle suspension state. Distances in blocks, velocities per tick. */
final class SkySuspension {
    static final int STATIONS = 9;
    static final double TRAVEL = 0.29;
    static final double EDGE = 1.08;
    static final double BELT_DROP = 0.215;
    final double[] floor = new double[2 * STATIONS];
    final double[] compression = new double[2 * STATIONS];
    // Pitch, roll, vertical velocity, two angular rates, ground contact.
    private final double[] state = new double[6];
    double pitch, roll, vertical;
    boolean grounded;

    static double forward(int wheel) { return NativeCore.forward(wheel); }
    static double lateral(int side) { return NativeCore.lateral(side); }

    static double gap(double dx, double dz, double halfX, double halfZ, double fx, double fz) {
        return NativeCore.gap(dx, dz, halfX, halfZ, fx, fz);
    }

    static double edgeHeight(double top, double gap) { return NativeCore.edgeHeight(top, gap); }
    double lift(int side, int wheel) { return NativeCore.lift(side, wheel, pitch, roll); }

    double step(double y, double acceleration, double lateralAcceleration) {
        // The entity can restore the hull angles from NBT before the first tick.
        state[0] = pitch;
        state[1] = roll;
        state[2] = vertical;
        double next = NativeCore.suspension(state, floor, compression, y, acceleration, lateralAcceleration);
        pitch = state[0];
        roll = state[1];
        vertical = state[2];
        grounded = state[5] != 0;
        return next;
    }

    static double travel(double distance, double turnRadians, int side) {
        return NativeCore.travel(distance, turnRadians, side);
    }
}
