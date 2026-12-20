package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

final class SkySight {
    private static final float SHELL_POWER = 0.3f * 4.0f; // 30% of vanilla TNT
    record Hit(Vec3 point, Entity entity, BlockHitResult block) {}
    private final List<Round> rounds = new ArrayList<>();

    static Hit trace(SkyRanger sky, Vec3 start, Vec3 direction) {
        var level = sky.level();
        int range = 0;
        while (range < 192 && level.hasChunkAt(BlockPos.containing(start.add(direction.scale(range + 8))))) range += 8;
        Vec3 end = start.add(direction.scale(range));
        Hit hit = segment(sky,start,end,false);
        return hit == null ? new Hit(end,null,null) : hit;
    }

    // First impact along this tick's segment, including an aircraft crossing
    // between ticks. Clip in its moving frame and convert the fraction back
    // to world space before comparing with the nearest block.
    private static Hit segment(SkyRanger sky, Vec3 start, Vec3 end, boolean moving) {
        var level = sky.level();
        var block = level.clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,sky));
        Vec3 point = block.getLocation();
        Entity target = null;
        for (var entity : level.getEntities(sky, new AABB(start, point).inflate(moving ? 5 : 1.5),
                e -> e.isPickable() && e.isAlive() && !e.isSpectator() && !e.isPassengerOfSameVehicle(sky))) {
            var step = moving ? entity.position().subtract(entity.getPosition(0)) : Vec3.ZERO;
            Vec3 from = step.lengthSqr()<=25 ? start.add(step) : start;
            var bounds = entity.getBoundingBox();
            // Airframe.Target.clip tests the drone's individual OBBs.
            var hit = bounds.clip(from,end).orElse(null);
            if (hit == null || from.distanceToSqr(end)<1e-12) continue;
            Vec3 impact = start.lerp(end,from.distanceTo(hit)/from.distanceTo(end));
            if (start.distanceToSqr(impact)<start.distanceToSqr(point)) {
                target = entity;
                point = impact;
            }
        }
        return target == null && block.getType()==HitResult.Type.MISS ? null :
                new Hit(point,target,target==null ? block : null);
    }

    static boolean clear(SkyRanger sky,Vec3 pivot,Vec3 direction,double ticks) {
        Vec3 muzzle = pivot.add(direction.scale(SkyBallistics.MUZZLE));
        Vec3 velocity = direction.scale(SkyBallistics.SPEED).add(sky.getDeltaMovement());
        Vec3 start = pivot;
        for (int age=0;age<=Math.ceil(ticks);age++) {
            var end = SkyBallistics.position(muzzle,velocity,Math.min(ticks,age));
            if (!sky.level().hasChunkAt(BlockPos.containing(end)) || sky.level().clip(new ClipContext(
                    start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,sky)).getType()!=HitResult.Type.MISS) return false;
            start = end;
        }
        return true;
    }

    void fire(ServerLevel level, SkyRanger sky, Player gunner, Vec3 pivot, Vec3 direction) {
        Vec3 muzzle = pivot.add(direction.scale(SkyBallistics.MUZZLE));
        var obstruction = segment(sky,pivot,muzzle,false);
        if (obstruction != null) muzzle = obstruction.point();
        var velocity = direction.scale(SkyBallistics.SPEED).add(sky.getDeltaMovement());
        long id = SkyBurst.key(sky,sky.tickCount);
        FlightControl.broadcast(level,sky,new SkyBurst(id,SkyBurst.Kind.SHOT,muzzle,velocity));
        if (obstruction != null) {
            impact(level,sky,gunner,id,obstruction,velocity);
            return;
        }
        rounds.add(new Round(gunner,muzzle,velocity,sky.tickCount));
    }

    void tick(ServerLevel level, SkyRanger sky) {
        if (!rounds.isEmpty()) rounds.removeIf(round -> round.advance(level,sky));
    }

    // A launched round has no target reference. It continues on the same
    // trajectory if the operator releases X or the contact changes course.
    private record Round(Player gunner,Vec3 muzzle,Vec3 velocity,int launch) {
        boolean advance(ServerLevel level,SkyRanger sky) {
            int age = sky.tickCount-launch;
            Vec3 from = SkyBallistics.position(muzzle,velocity,age-1);
            Vec3 to = SkyBallistics.position(muzzle,velocity,Math.min(age,SkyBallistics.LIFETIME));
            if (!level.hasChunkAt(BlockPos.containing(to)) || !level.hasChunkAt(BlockPos.containing(from))) return true;
            Hit hit = segment(sky,from,to,true);
            if (hit != null) impact(level,sky,gunner,SkyBurst.key(sky,launch),hit,to.subtract(from));
            return hit != null || age>=SkyBallistics.LIFETIME;
        }
    }

    // Add exposed windows to this same explosion, before other listeners
    // filter the list (claims, protections). Never increase its damage radius.
    static void shatterWindows(net.neoforged.neoforge.event.level.ExplosionEvent.Detonate event) {
        var blast=event.getExplosion();
        if (!(blast.getDirectSourceEntity() instanceof SkyRanger sky) || !blast.interactsWithBlocks()
                || !(event.getLevel() instanceof ServerLevel level)) return;
        var p=blast.center();
        var affected=event.getAffectedBlocks();
        for (var pos:BlockPos.withinManhattan(BlockPos.containing(p),3,3,3)) {
            if (pos.distToCenterSqr(p)>9 || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) continue;
            var state=level.getBlockState(pos);
            if (!state.is(net.neoforged.neoforge.common.Tags.Blocks.GLASS_PANES)
                    && !state.is(net.neoforged.neoforge.common.Tags.Blocks.GLASS_BLOCKS)) continue;
            if (state.getDestroySpeed(level,pos)<0 || state.getExplosionResistance(level,pos,blast)>1
                    || affected.contains(pos)) continue;
            var hit=level.clip(new ClipContext(p,Vec3.atCenterOf(pos),ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,sky));
            if (hit.getType()==HitResult.Type.MISS || hit.getBlockPos().equals(pos)) affected.add(pos.immutable());
        }
    }

    private static void impact(ServerLevel level,SkyRanger sky,Player gunner,long id,Hit hit,Vec3 flight) {
        // Sample the surface before the explosion removes it. One packet drives
        // the SnAssets effect instead of also sending the vanilla smoke cloud.
        FlightControl.broadcast(level,sky,SkyBurst.impact(level,id,hit,flight));
        Vec3 p=hit.point();
        var blast=level.explode(sky,level.damageSources().explosion(sky,gunner),null,
                p.x,p.y,p.z,SHELL_POWER,false,Level.ExplosionInteraction.TNT,false,
                ParticleTypes.EXPLOSION,ParticleTypes.EXPLOSION_EMITTER,SoundEvents.GENERIC_EXPLODE);
        blast.getHitPlayers().keySet().forEach(player -> player.hurtMarked=true);
        // Drone.hurt ignores explosion damage. Keep the direct intercept,
        // without triggering the drone's own secondary warhead.
        if (hit.entity() instanceof Drone drone && !drone.isInvulnerable()) {
            FlightControl.crashed(level, drone);
            drone.discard();
        }
    }
}
