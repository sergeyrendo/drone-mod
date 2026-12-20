package dev.kvn;

/** Distances in blocks, velocities per tick. Positive pitch raises the nose,
 * positive roll raises the driver's side (+X in the Blockbench model). */
final class SkySuspension {
    static final double HALF_GAUGE = 21.8 / 16;
    static final double SPACING = 12.4 / 16;
    static final int STATIONS = 9;
    static final double TRAVEL = 0.29;
    static final double EDGE = 1.08;
    static final double BELT_DROP = 0.215;
    final double[] floor = new double[2 * STATIONS];
    final double[] compression = new double[2 * STATIONS];
    double pitch, roll, vertical;
    private double pitchRate, rollRate;
    boolean grounded;

    static double forward(int wheel) {
        return switch (wheel) {
            case 0 -> 50.6 / 16;
            case 8 -> -50.6 / 16;
            default -> (4 - wheel) * SPACING;
        };
    }

    static double lateral(int side) {
        return side == 0 ? HALF_GAUGE : -HALF_GAUGE;
    }

    // Distance along the track from the axle to the nearest point of a
    // collision box within the tread width. Four separating axes: X, Z,
    // longitudinal, lateral. Also works on diagonal and reverse approaches.
    static double gap(double dx,double dz,double halfX,double halfZ,double fx,double fz) {
        double width = 0.23;
        double x = Math.abs(fx), z = Math.abs(fz);
        if (Math.abs(dx*fz-dz*fx)>width+halfX*z+halfZ*x) return Double.POSITIVE_INFINITY;
        double distance = Math.abs(dx*fx+dz*fz)-halfX*x-halfZ*z;
        if (x>1e-6) distance = Math.max(distance,(Math.abs(dx)-halfX-width*z)/x);
        if (z>1e-6) distance = Math.max(distance,(Math.abs(dz)-halfZ-width*x)/z);
        return Math.max(0,distance);
    }

    static double edgeHeight(double top,double gap) {
        return top - 1.28*gap*gap;
    }

    double lift(int side, int wheel) {
        return forward(wheel) * Math.sin(pitch) + lateral(side) * Math.sin(roll) * Math.cos(pitch);
    }

    // The raised sprocket and idler lead the road wheels onto a step.
    private double support(int side, int wheel) {
        return floor[side * STATIONS + wheel] - (wheel == 0 || wheel == 8 ? 0.56 : 0);
    }

    double step(double y, double acceleration, double lateralAcceleration) {
        double sum = 0, fore = 0, across = 0, inertia = 0, highest = -Double.MAX_VALUE;
        for (int side = 0; side < 2; side++) {
            for (int i = 0; i < STATIONS; i++) {
                double z = forward(i);
                double h = support(side, i);
                highest = Math.max(highest, h - lift(side, i));
                // A hanging wheel can only extend by its available stroke.
                // End wheels exert a force only when they meet a step.
                double base = y + lift(side, i);
                h = Math.max(h, base - (i == 0 || i == 8 ? 0 : 0.48));
                sum += h - y;
                fore += (h - y) * z;
                across += (h - y) * lateral(side);
                inertia += z * z;
            }
        }
        grounded = highest >= y - TRAVEL && vertical <= 0.24;
        if (grounded) {
            double angle = limit(Math.atan(fore / inertia) + acceleration * 3.6, 0.54);
            double bank = limit(Math.atan(across / (floor.length * HALF_GAUGE * HALF_GAUGE))
                    + lateralAcceleration * 3.1, 0.40);
            pitchRate += (angle - pitch) * 0.082 - 0.37 * pitchRate;
            rollRate += (bank - roll) * 0.095 - 0.39 * rollRate;
        } else {
            pitchRate *= 0.91;
            rollRate *= 0.91;
        }
        pitch = limit(pitch + pitchRate, 0.54);
        roll = limit(roll + rollRate, 0.40);

        highest = -Double.MAX_VALUE;
        for (int side = 0; side < 2; side++) {
            for (int i = 0; i < STATIONS; i++) {
                highest = Math.max(highest, support(side, i) - lift(side, i));
            }
        }
        if (grounded) {
            double target = Math.max(y + sum / floor.length, highest - TRAVEL * 0.68);
            vertical += (target - y) * 0.135 - vertical * 0.44;
        } else {
            vertical = Math.max(vertical - 0.08, -2.5);
        }
        double next = y + vertical;
        if (next < highest - TRAVEL) {
            next = highest - TRAVEL;
            vertical = Math.min(0.15, Math.max(0,vertical));
            grounded = true;
        }
        for (int side = 0; side < 2; side++) {
            for (int i = 1; i <= 7; i++) {
                int index = side * STATIONS + i;
                double target = limit(floor[index] - next - lift(side, i), TRAVEL);
                // A belt can bridge a narrow gap. Release the spring gradually
                // after the obstacle has passed the wheel.
                compression[index] = Math.max(target,compression[index]-0.075);
            }
            int first = side*STATIONS+1;
            for (int j=first+1;j<=first+6;j++) {
                compression[j] = Math.max(compression[j],compression[j-1]-BELT_DROP);
            }
            for (int j=first+5;j>=first;j--) {
                compression[j] = Math.max(compression[j],compression[j+1]-BELT_DROP);
            }
        }
        return next;
    }

    static double travel(double distance, double turnRadians, int side) {
        return distance - lateral(side) * turnRadians;
    }

    private static double limit(double value, double max) {
        return Math.max(-max, Math.min(value, max));
    }
}
