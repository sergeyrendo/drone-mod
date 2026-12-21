package dev.kvn;

/** JNI boundary. Arrays hold per-instance data owned by Java, never native handles. */
final class NativeCore {
    static { NativeLoader.load(); }
    private NativeCore() {}

    static native int frequency(int channel);
    static native int channel(int identity);
    static native int sweep(long age);
    static native void toggle(int[] scan, int band);
    static native void tune(int[] scan, int direction);
    static native void begin(int[] scan);
    static native void add(int[] scan, int channel, int id, double distanceSquared);
    static native int finish(int[] scan);

    static native double forward(int wheel);
    static native double lateral(int side);
    static native double gap(double dx, double dz, double halfX, double halfZ, double fx, double fz);
    static native double edgeHeight(double top, double gap);
    static native double lift(int side, int wheel, double pitch, double roll);
    static native double suspension(double[] state, double[] floor, double[] compression,
                                    double y, double acceleration, double lateralAcceleration);
    static native double travel(double distance, double turnRadians, int side);

    static native void drive(double[] state, int throttle, int steer, double slope, boolean grounded);
    static native void follow(double[] turret, boolean locked, float yaw, float pitch);
    static native float track(double[] turret, boolean yaw, float current, float target, float min, float max);
    static native void whip(float[] state, int side, float x, float y, float z);

    static native void position(double[] xyz, double vx, double vy, double vz, double age, double gravity);
    static native double solve(double[] target, double px, double py, double pz,
                               double dx, double dy, double dz, double muzzle, double speed,
                               double gravity, double lifetime);
    static native void sample(float[] keys, float time, float[] result);

    static native void rotors(int model, float[] rotors);
    static native float damagedRadius();
    static native int airframe(int model, int layout, int broken,
                               float spin0, float spin1, float spin2, float spin3, float scale,
                               float x, float y, float z, float w, float[] mounts, double[] parts);
    static native int pickAirframe(double[] parts, int count, boolean sockets,
                                   double x, double y, double z, double ex, double ey, double ez, double[] fraction);
    static native void moveAirframe(double[] parts, int count, double[] blocks, double[] travel);

    static native void bounds(double[] box);
    static native boolean initHull(float[] vertices);
    static native double hullContact(double[] box, double[] other, double[] track,
                                     double dx, double dy, double dz, double vx, double vy, double vz,
                                     double hx, double hy, double hz);
    static native boolean contains(double[] box, double[] planes, double x, double y, double z);
    static native double pick(double[] box, double[] planes, double x, double y, double z,
                              double endX, double endY, double endZ);
    static native double contact(double[] box, double[] other, double[] planes,
                                 double dx, double dy, double dz, double vx, double vy, double vz,
                                 double hx, double hy, double hz);
    static native boolean edgeOverlap(double[] box, double[] edges, double dx, double dy, double dz,
                                      double hx, double hy, double hz);
}
