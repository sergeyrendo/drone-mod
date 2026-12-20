package dev.kvn;

/** Holds the drive and turret state between Minecraft ticks. */
final class SkyDrive {
    // Speed, turn rate, traction.
    private final double[] drive = new double[3];
    // Traverse and elevation rates, feed-forward terms, previous angles and lock flag.
    private final double[] turret = new double[7];
    double speed, turn;

    void follow(boolean locked, float yaw, float pitch) {
        NativeCore.follow(turret, locked, yaw, pitch);
    }

    void step(int throttle, int steer, double slope, boolean grounded) {
        // Collision handling may have changed the velocity since the last tick.
        drive[0] = speed;
        drive[1] = turn;
        NativeCore.drive(drive, throttle, steer, slope, grounded);
        speed = drive[0];
        turn = drive[1];
    }

    void stop() { drive[2] = speed = 0; }

    float traverse(float current, float target) {
        return NativeCore.track(turret, true, current, target, -180, 180);
    }

    float elevate(float current, float target) {
        return NativeCore.track(turret, false, current, target, SkyRanger.MIN_ELEVATION, SkyRanger.MAX_ELEVATION);
    }

    void parkTurret() { java.util.Arrays.fill(turret, 0); }

    void stopAtContact(boolean yaw, boolean pitch) {
        if (yaw) turret[0] = 0;
        if (pitch) turret[1] = 0;
    }
}
