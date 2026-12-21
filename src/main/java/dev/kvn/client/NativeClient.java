package dev.kvn.client;

import dev.kvn.NativeLoader;

/** Mesh and cloth computations. Minecraft owns model loading, poses and draw calls. */
final class NativeClient {
    static { NativeLoader.load(); }
    private NativeClient() {}

    // Seven persistent mixer values followed by idle, load and track gain/pitch pairs.
    static native int engine(float[] state, boolean occupied, boolean enabled, boolean cabin,
                             float load, double leftTravel, double rightTravel);

    static native void cue(double distance, boolean shot, boolean airburst, float[] result);

    static final int MAP_WIDTH = 192;
    static native void shade(int[] scanline, int row, int z, double originX, int range);

    // Yaw, pitch and bank in degrees, followed by vertical field of view in radians.
    static native void lens(float qx, float qy, float qz, float qw, float zoom, float[] result);

    static native void routeLook(float[] state, float yaw, float pitch, float zoom, boolean cursor);

    static final int RADAR_COLUMNS = 9;
    static native int radar(double[] rows, double vx, double vy, double vz, int filter, int column, boolean reverse);

    static native float[] normals(float[] vertices);

    static final int FIBER_NODES = 192;
    // Interleaved XYZ and previous XYZ for each node. Java pins both ends before each step.
    static native void fiber(double[] state, double[] floors, int count, double step);

    static final int SHOES = 84;
    // Wheel angles (road, drive, roller), then one Y/Z/angle triple per shoe.
    static native void belt(float[] path, long previousWheels, long currentWheels,
                            float partial, double travel, float[] result);

    // State contains 14 current pin positions followed by 14 previous positions (XYZ).
    static native void sling(float[] state, float[] rest, float ax, float ay, float az,
                             float qx, float qy, float qz, float qw);
}
