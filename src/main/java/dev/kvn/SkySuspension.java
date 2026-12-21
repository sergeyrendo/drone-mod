package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Per-vehicle suspension state. Distances in blocks, velocities per tick. */
final class SkySuspension {
    static final double EDGE=1.08;
    private double water,waterY,trim,heel;
    private static final double DRAFT = 1.34;
    private final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
    private double entryLimit = Double.NEGATIVE_INFINITY;
    double pitch, roll, vertical;

    static double forward(int wheel) { return NativeCore.forward(wheel); }
    static double lateral(int side) { return NativeCore.lateral(side); }

    static double gap(double dx, double dz, double halfX, double halfZ, double fx, double fz) {
        return NativeCore.gap(dx, dz, halfX, halfZ, fx, fz);
    }

    static double edgeHeight(double top, double gap) { return NativeCore.edgeHeight(top, gap); }
    double lift(int side, int wheel) { return NativeCore.lift(side, wheel, pitch, roll); }

    double immersion() { return water; }
    double waterHeight() { return waterY; }
    double entryLimit() { return entryLimit; }
    double trim() { return trim; }
    double heel() { return heel; }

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
        water=Math.min(1,depth/5.4);
        if (wet==0) return;
        waterY=surface/wet-DRAFT;
        trim=Mth.clamp(speed*0.20+fore*0.032,-0.12,0.12);
        heel=Mth.clamp(across*0.037,-0.105,0.105);
    }

    // A bank level with the water is reachable by the raised leading sprocket.
    // Keep higher walls subject to the normal pitched armour collision test.
    double stepCeiling(double normal) {
        return immersion()>0.15 ? Math.max(normal,Math.min(normal+0.50,waterY+DRAFT+0.125)) : normal;
    }

    static double travel(double distance, double turnRadians, int side) {
        return NativeCore.travel(distance, turnRadians, side);
    }
}
