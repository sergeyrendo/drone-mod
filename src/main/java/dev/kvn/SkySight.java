package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

final class SkySight {
    record Hit(Vec3 point, Entity entity) {}
    private final List<Round> rounds = new ArrayList<>();

    static Hit trace(SkyRanger sky, Vec3 start, Vec3 direction) {
        var level = sky.level();
        int range = 0;
        while (range < 192 && level.hasChunkAt(BlockPos.containing(start.add(direction.scale(range + 8))))) range += 8;
        Vec3 end = start.add(direction.scale(range));
        Hit hit = segment(sky,start,end,false);
        return hit == null ? new Hit(end,null) : hit;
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
        return target == null && block.getType()==HitResult.Type.MISS ? null : new Hit(point,target);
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
        level.playSound(null, muzzle.x, muzzle.y, muzzle.z, SoundEvents.GENERIC_EXPLODE,
                SoundSource.PLAYERS, 1.5f, 1.75f);
        level.sendParticles(ParticleTypes.SMALL_FLAME, muzzle.x,muzzle.y,muzzle.z, 2,0.05,0.05,0.05,0.015);
        if (obstruction != null) {
            impact(level,gunner,obstruction);
            return;
        }
        var velocity = direction.scale(SkyBallistics.SPEED).add(sky.getDeltaMovement());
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
            Vec3 end = hit == null ? to : hit.point();
            for (int i=0;i<3;i++) {
                var p = from.lerp(end,i/3.0);
                level.sendParticles(ParticleTypes.END_ROD,p.x,p.y,p.z,0,0,0,0,0);
            }
            if (hit != null) impact(level,gunner,hit);
            return hit != null || age>=SkyBallistics.LIFETIME;
        }
    }

    private static void impact(ServerLevel level,Player gunner,Hit hit) {
        Vec3 p = hit.point();
        level.sendParticles(ParticleTypes.CRIT,p.x,p.y,p.z,8,0.14,0.14,0.14,0.14);
        if (hit.entity() instanceof Drone drone && !drone.isInvulnerable()) {
            FlightControl.crashed(level, drone);
            drone.discard();
            level.sendParticles(ParticleTypes.EXPLOSION,p.x,p.y,p.z,1,0,0,0,0);
        } else if (hit.entity() != null) {
            hit.entity().hurt(level.damageSources().playerAttack(gunner),18);
        }
    }
}
