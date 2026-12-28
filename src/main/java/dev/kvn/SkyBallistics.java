package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;

/** SkyRanger's in-game round. Distances in blocks, time in Minecraft ticks. */
public final class SkyBallistics {
    public static final double MUZZLE = 4.33;
    public static final double SPEED = 10;
    public static final double PANTSIR_SPEED = 960.0 / 20;

    static double speed(SkyRanger sky) {
        return sky instanceof Pantsir ? PANTSIR_SPEED : SPEED;
    }
    static final double GRAVITY = 0.024;
    public static final int RANGE = SkyRadar.RANGE;
    // A steep shot takes longer than a horizontal one. Distance, not
    // elapsed ticks, ends the flight. This is a safety limit for stalled rounds.
    public static final int LIFETIME = 150;

    static boolean timber(BlockState state) {
        return state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES) || state.is(Blocks.BAMBOO)
                || state.is(Blocks.MANGROVE_ROOTS) || state.getBlock() instanceof ru.player.firesystem.block.CharredBlocks.Log;
    }

    /** Only the SkyRanger round can pass through timber. */
    public static ClipContext prediction(Vec3 from, Vec3 to, Entity source) {
        return new Path(from,to,source,false);
    }

    // Vanilla walks voxels front-to-back. Collect contacts lazily during that
    // same traversal. Resolve them only after the first entity hit is known.
    static final class Path extends ClipContext {
        private final boolean collect,penetrateTimber;
        ArrayList<BlockHitResult> crossed;

        Path(Vec3 from,Vec3 to,Entity source,boolean collect) {
            super(from,to,Block.COLLIDER,Fluid.NONE,source);
            this.collect=collect;
            this.penetrateTimber=!(source instanceof Pantsir);
        }

        @Override public VoxelShape getBlockShape(BlockState state,BlockGetter level,BlockPos pos) {
            VoxelShape shape=super.getBlockShape(state,level,pos);
            if (!penetrateTimber || shape.isEmpty() || !timber(state) || state.getDestroySpeed(level,pos)<0) return shape;
            if (collect) {
                BlockHitResult hit=shape.clip(getFrom(),getTo(),pos.immutable());
                if (hit!=null) {
                    if (crossed==null) crossed=new ArrayList<>(4);
                    crossed.add(hit);
                }
            }
            return Shapes.empty();
        }
    }

    record Solution(Vec3 aim, double ticks, boolean inRange) {}

    /** Return the original endpoint only while strictly inside the range sphere.
     * Both tracer and server use the clipped endpoint to end the same tick. */
    public static Vec3 limit(Vec3 origin, Vec3 from, Vec3 to) {
        if (to.distanceToSqr(origin) < RANGE*RANGE) return to;
        Vec3 delta = to.subtract(from);
        Vec3 start = from.subtract(origin);
        double a = delta.lengthSqr(), b = start.dot(delta);
        double c = start.lengthSqr() - RANGE*RANGE;
        if (a < 1e-12 || c >= 0) return from;
        return from.lerp(to,Math.clamp((-b + Math.sqrt(b*b-a*c))/a,0,1));
    }

    public static Vec3 position(Vec3 muzzle, Vec3 velocity, double age) {
        double[] xyz = { muzzle.x, muzzle.y, muzzle.z };
        NativeCore.position(xyz, velocity.x, velocity.y, velocity.z, age, GRAVITY);
        return new Vec3(xyz[0], xyz[1], xyz[2]);
    }

    static Solution solve(Vec3 pivot, Vec3 carrier, Vec3 target, Vec3 motion) {
        return solve(pivot,carrier,target,motion,SPEED);
    }

    static Solution solve(Vec3 pivot,Vec3 carrier,Vec3 target,Vec3 motion,double speed) {
        Vec3 drift = motion.subtract(carrier);
        double[] xyz = { target.x, target.y, target.z };
        double ticks = NativeCore.solve(xyz, pivot.x, pivot.y, pivot.z,
                drift.x, drift.y, drift.z, MUZZLE, speed, GRAVITY, LIFETIME);
        boolean inRange = ticks <= LIFETIME && target.add(motion.scale(ticks)).distanceToSqr(pivot) <= RANGE*RANGE;
        return new Solution(new Vec3(xyz[0], xyz[1], xyz[2]), ticks, inRange);
    }
}
