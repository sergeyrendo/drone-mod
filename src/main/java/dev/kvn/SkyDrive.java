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
        step(throttle,steer,slope,grounded,0);
    }

    void step(int throttle, int steer, double slope, boolean grounded, double water) {
        // Collision handling may have changed the velocity since the last tick.
        drive[0] = speed;
        drive[1] = turn;
        NativeCore.drive(drive, throttle, steer, slope, grounded);
        if (water>0) {
            // Water drag dissipates entry speed gradually. Differential track
            // thrust still works in deep water, including reverse and pivoting.
            double mix=grounded ? water*0.58 : water;
            double target=throttle>0 ? 0.20 : throttle<0 ? -0.115 : 0;
            double drag=(throttle==0 ? 0.072 : 0.042)+Math.max(0,Math.abs(speed)-0.20)*0.21;
            double afloat=speed+(target-speed)*drag;
            drive[0]+=(afloat-drive[0])*mix;
            drive[1]+=(turn+(steer*0.82-turn)*0.105-drive[1])*mix;
            if (throttle==0 && Math.abs(drive[0])<0.0008) drive[0]=0;
            if (steer==0 && Math.abs(drive[1])<0.002) drive[1]=0;
        }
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
