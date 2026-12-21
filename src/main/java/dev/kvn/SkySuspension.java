package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Per-vehicle suspension state. Distances in blocks, velocities per tick. */
final class SkySuspension {
    static final int STATIONS = 9;
    static final double TRAVEL = 0.29;
    static final double EDGE = 1.08;
    static final double BELT_DROP = 0.215;
    final double[] floor = new double[2 * STATIONS];
    final double[] compression = new double[2 * STATIONS];
    // Pitch, roll, vertical velocity, two angular rates, ground contact,
    // water support, equilibrium height, trim and heel.
    private final double[] state = new double[10];
    private static final double DRAFT = 1.34;
    private final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
    private double entryLimit = Double.NEGATIVE_INFINITY;
    double pitch, roll, vertical;
    boolean grounded;

    static double forward(int wheel) { return NativeCore.forward(wheel); }
    static double lateral(int side) { return NativeCore.lateral(side); }

    static double gap(double dx, double dz, double halfX, double halfZ, double fx, double fz) {
        return NativeCore.gap(dx, dz, halfX, halfZ, fx, fz);
    }

    static double edgeHeight(double top, double gap) { return NativeCore.edgeHeight(top, gap); }
    double lift(int side, int wheel) { return NativeCore.lift(side, wheel, pitch, roll); }

    double immersion() { return state[6]; }
    double waterHeight() { return state[7]; }
    double entryLimit() { return entryLimit; }
    double pitchRate() { return state[3]; }
    double rollRate() { return state[4]; }

    void resetRates() {
        state[3]=state[4]=0;
    }

    // Compare the two contact patches in the current chassis plane. A ramp
    // under *both* tracks must never be mistaken for a missing side.
    boolean lostSupport(double y) {
        if (immersion()>0.05 || Double.isFinite(entryLimit)) return false;
        if (!grounded && Math.abs(roll+rollRate())>=0.395) return true;
        // The middle pair usually carries load. Avoid any extra station
        // transforms on flat ground and ordinary continuous inclines.
        if (floor[4]>y-0.38 && floor[4+STATIONS]>y-0.38 && Math.abs(roll)<0.06) return false;
        double right=Double.NEGATIVE_INFINITY, left=right;
        int rightContacts=0, leftContacts=0;
        double reach=Math.max(0.26,0.135-vertical);
        for (int i=1;i<STATIONS-1;i++) {
            double r=floor[i]-y-lift(0,i);
            double l=floor[i+STATIONS]-y-lift(1,i);
            if (r>=-reach) rightContacts++;
            if (l>=-reach) leftContacts++;
            right=Math.max(right,r);
            left=Math.max(left,l);
        }
        boolean impact=vertical < -0.85;
        if (Math.max(rightContacts,leftContacts)<(impact ? 1 : 3)) return false;
        double supported=Math.max(right,left);
        return supported-Math.min(right,left)>(impact ? 0.78 : 1.48)
                && Math.min(right,left)<-0.48 && supported<1.05;
    }

    // Read the six corners/midpoints at the keel. A bounded search also lets
    // a vehicle saved below the surface rise without scanning the whole column.
    void sampleWater(Level level, Vec3 center, Vec3 forward, double speed) {
        entryLimit=Double.NEGATIVE_INFINITY;
        double surface=0, depth=0, fore=0, across=0;
        double sinPitch=Math.sin(pitch), cosPitch=Math.cos(pitch), sinRoll=Math.sin(roll);
        int wet=0;
        for (int i=-1;i<=1;i++) for (int j=-1;j<=1;j+=2) {
            double z=i*2.85, x=j*1.34;
            double bottom=center.y+z*sinPitch+x*sinRoll*cosPitch;
            probe.set(center.x+forward.x*z*cosPitch-forward.z*x,bottom,
                    center.z+forward.z*z*cosPitch+forward.x*x);
            var fluid=level.getFluidState(probe);
            // Sweep through the next tick on a fast drop. A surface between
            // the two positions should absorb the impact before the deck sinks.
            if (vertical < -0.18) {
                int low=Mth.floor(bottom+vertical-0.14);
                while (!fluid.is(FluidTags.WATER) && probe.getY()>low) {
                    probe.move(0,-1,0);
                    fluid=level.getFluidState(probe);
                }
                if (fluid.is(FluidTags.WATER) && probe.getY()<Mth.floor(bottom)) {
                    double top=probe.getY()+fluid.getHeight(level,probe);
                    // An entering corner absorbs vertical momentum without
                    // lifting the whole vehicle by the height of its pitch.
                    entryLimit=Math.max(entryLimit,Math.min(center.y,top-0.55+Math.min(0.55,center.y-bottom)));
                    continue;
                }
            }
            if (!fluid.is(FluidTags.WATER)) continue;
            for (int k=0;k<8;k++) {
                probe.move(0,1,0);
                var above=level.getFluidState(probe);
                if (!above.is(FluidTags.WATER)) {
                    probe.move(0,-1,0);
                    break;
                }
                fluid=above;
            }
            double top=probe.getY()+fluid.getHeight(level,probe);
            if (top<=bottom) continue;
            if (vertical < -0.18)
                entryLimit=Math.max(entryLimit,Math.min(center.y,top-DRAFT-0.35));
            double submerged=Math.min(2,top-bottom);
            wet++;
            surface+=top;
            depth+=submerged;
            fore+=submerged*i;
            across+=submerged*j;
        }
        state[6]=Math.min(1,depth/5.4);
        if (wet==0) return;
        state[7]=surface/wet-DRAFT;
        state[8]=Mth.clamp(speed*0.20+fore*0.032,-0.12,0.12);
        state[9]=Mth.clamp(across*0.037,-0.105,0.105);
    }

    // A bank level with the water is reachable by the raised leading sprocket.
    // Keep higher walls subject to the normal pitched armour collision test.
    double stepCeiling(double normal) {
        return immersion()>0.15 ? Math.max(normal,Math.min(normal+0.50,state[7]+DRAFT+0.125)) : normal;
    }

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
        if (!grounded && next<entryLimit) {
            vertical=-0.12;
            return entryLimit;
        }
        return next;
    }

    static double travel(double distance, double turnRadians, int side) {
        return NativeCore.travel(distance, turnRadians, side);
    }
}
