package dev.kvn;

/** Shared gameplay calculations. Java owns the arrays, entities and level access. */
final class NativeCommon {
    static { NativeLoader.load(); }
    private NativeCommon() {}

    static native long packWheels(double[] compression, int side);
    static native float wheelHeight(long previous, long current, int index, float partial);
    static native float beltLift(long previous, long current, float z, float partial);
    static native int advanceHatches(int state, int driverDuration, int gunnerDuration, int commanderDuration);
    static native byte engineLoad(double speed, int throttle, int steer);
    static native int selectContact(double[] relativePositions, double lookX, double lookY, double lookZ);
    static native int trackContact(double[] positionAndVelocity, int samples, double x, double y, double z,
                                   double vx, double vy, double vz);
    static native int sightState(int samples, boolean inRange, boolean obstructed,
                                 double x, double y, double z, double barrelX, double barrelY, double barrelZ);

    static native int drumCount(int layout);
    static native int slotType(int layout, int slot);
    static native int legacyLayout(int load);

    static native void launchNet(double[] offsetAndVelocity, double side, double rightX, double rightZ,
                                 double lookX, double lookY, double lookZ);
    static native void advanceNet(double[] velocity, double vx, double vy, double vz);
    static native double lockScore(double dx, double dy, double dz, double lookX, double lookY, double lookZ,
                                   double range, boolean tracking);
    static native boolean missileStep(double[] destination, double x, double y, double z);
    static native void grenadeVelocity(double[] result, double vx, double vy, double vz, double drag, boolean guided);
}
