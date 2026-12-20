package dev.kvn;

/** Fixed 20 Hz drive and turret response. Distances are blocks, angles degrees.
 * Engine force, resistance and braking are game tuning values in SI units. */
final class SkyDrive {
    private static final double MASS = 36_000;
    private static final double DT = 1.0/20;
    private static final double INERTIA = MASS*(7.8*7.8+3.6*3.6)/12;
    private double traction;
    double speed, turn;
    private double traverseRate, elevationRate;
    private boolean following;
    private float lastYaw, lastPitch, yawFeed, pitchFeed;

    // Control the tracking error in the moving sight frame. This avoids
    // falling several ticks behind an aircraft crossing at constant speed.
    void follow(boolean locked,float yaw,float pitch) {
        yawFeed = locked && following ? (float)Math.IEEEremainder(yaw-lastYaw,360) : 0;
        pitchFeed = locked && following ? pitch-lastPitch : 0;
        if (Math.abs(yawFeed)>2.5 || Math.abs(pitchFeed)>2.5) yawFeed = pitchFeed = 0;
        lastYaw = yaw;
        lastPitch = pitch;
        following = locked;
    }

    void step(int throttle, int steer, double slope, boolean grounded) {
        if (!grounded) {
            traction = 0;
            turn *= 0.985;
            return;
        }
        double velocity = speed/DT;
        boolean brake = throttle*velocity < 0;
        double drive = brake ? 0 : throttle * (throttle > 0 ? 116000 : 89000);
        traction = approach(traction,drive,throttle == 0 || brake ? 36000 : 16000);
        double drag = 17500 + 1100*velocity*velocity + Math.abs(turn)*7500;
        double force = traction - MASS*9.81*Math.sin(slope);
        if (brake) {
            velocity = approach(velocity,0,DT*215000/MASS);
            traction = 0;
        } else {
            // Rolling resistance and the automatic parking brake act against motion.
            double resistance = throttle == 0 ? 93000 : drag;
            velocity = approach(velocity + force*DT/MASS,0,resistance*DT/MASS);
        }
        speed = Math.max(-0.29,Math.min(0.47,velocity*DT));
        double limit = 1.55 - Math.abs(speed)*1.38;
        double torque = steer == 0 ? 185000 : 135000;
        // Taper the steering torque instead of hitting the rate limit abruptly.
        double wanted = steer*limit;
        double torqueStep = Math.toDegrees(torque/INERTIA)*DT*DT;
        turn = approach(turn,wanted,Math.min(torqueStep,Math.abs(wanted-turn)*0.22));
        if (steer==0 && Math.abs(turn)<0.004) turn = 0;
    }

    void stop() {
        traction = speed = 0;
    }

    float traverse(float current, float target) {
        double delta = Math.IEEEremainder(target-current,360);
        traverseRate = trackingServo(traverseRate,delta,yawFeed,1.8,0.14);
        return (float)Math.IEEEremainder(current+traverseRate,360);
    }

    float elevate(float current, float target) {
        elevationRate = trackingServo(elevationRate,target-current,pitchFeed,1.3,0.115);
        return (float)Math.max(SkyRanger.MIN_ELEVATION,Math.min(SkyRanger.MAX_ELEVATION,current+elevationRate));
    }

    void parkTurret() {
        traverseRate = elevationRate = 0;
        follow(false,0,0);
    }

    void stopAtContact(boolean yaw,boolean pitch) {
        if (yaw) traverseRate=0;
        if (pitch) elevationRate=0;
    }

    private static double trackingServo(double rate,double error,double feed,double max,double acceleration) {
        double next = feed+servo(rate-feed,error-feed,max,acceleration);
        return Math.max(-max,Math.min(max,next));
    }

    // Discrete braking distance includes the current tick. Ease through
    // small mouse corrections, where full motor torque causes jitter.
    private static double servo(double rate, double error, double max, double acceleration) {
        double remaining = Math.abs(error);
        if (remaining<0.006 && Math.abs(rate)<acceleration) return error;
        double braking = Math.sqrt(2*acceleration*remaining + acceleration*acceleration/4) - acceleration/2;
        double target = Math.copySign(Math.min(Math.min(max,braking*0.96),remaining*0.36),error);
        return approach(rate,target,acceleration);
    }

    private static double approach(double value, double target, double change) {
        return value + Math.max(-change,Math.min(change,target-value));
    }
}
