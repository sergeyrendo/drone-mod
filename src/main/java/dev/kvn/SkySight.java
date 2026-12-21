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
    private static final int WAVE_RADIUS = 5;
    record Hit(Vec3 point, Entity entity, BlockHitResult block) {}
    private final List<Round> rounds = new ArrayList<>();
    final SkyRoute route = new SkyRoute();

    static Hit trace(SkyRanger sky, Vec3 start, Vec3 direction) {
        var level = sky.level();
        int range = 0;
        while (range < SkyBallistics.RANGE && level.hasChunkAt(BlockPos.containing(start.add(direction.scale(range + 8))))) range += 8;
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

    static int clearance(SkyRanger sky,Vec3 pivot,Vec3 direction,double ticks) {
        Vec3 muzzle = pivot.add(direction.scale(SkyBallistics.MUZZLE));
        Vec3 velocity = direction.scale(SkyBallistics.SPEED).add(sky.getDeltaMovement());
        var endPoint=SkyBallistics.position(muzzle,velocity,ticks);
        if (!SkyRoute.ready((ServerLevel)sky.level(),pivot,endPoint)) return SkyRanger.ACQUIRING;
        Vec3 start = pivot;
        for (int age=0;age<=Math.ceil(ticks);age++) {
            var end = SkyBallistics.position(muzzle,velocity,Math.min(ticks,age));
            if (sky.level().clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,sky))
                    .getType()!=HitResult.Type.MISS) return SkyRanger.BLOCKED;
            start = end;
        }
        return SkyRanger.READY;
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
        rounds.add(new Round(gunner,pivot,muzzle,velocity,sky.tickCount));
    }

    void tick(ServerLevel level, SkyRanger sky) {
        if (!rounds.isEmpty()) rounds.removeIf(round -> round.advance(level,sky));
    }

    // A launched round has no target reference. It continues on the same
    // trajectory if the operator releases X or the contact changes course.
    private final class Round {
        private final Player gunner;
        private final Vec3 pivot,muzzle,velocity;
        private final int launch;
        private Vec3 from;
        private int age;

        Round(Player gunner,Vec3 pivot,Vec3 muzzle,Vec3 velocity,int launch) {
            this.gunner=gunner;
            this.pivot=pivot;
            this.from=this.muzzle=muzzle;
            this.velocity=velocity;
            this.launch=launch;
        }

        boolean advance(ServerLevel level,SkyRanger sky) {
            int elapsed=sky.tickCount-launch;
            if (elapsed-age>300) return true;
            if (age%5==0 || elapsed>age+1) {
                Vec3 ahead=SkyBallistics.position(muzzle,velocity,age+24);
                route.request(level,sky,from,SkyBallistics.limit(pivot,from,ahead));
            }
            // A slow chunk must neither swallow a round nor let it pass through a wall.
            // Catch up in bounded, individually collision-tested steps.
            int until=Math.min(elapsed,age+4);
            while (age<until) {
                Vec3 next=SkyBallistics.position(muzzle,velocity,age+1);
                Vec3 to=SkyBallistics.limit(pivot,from,next);
                if (!level.getWorldBorder().isWithinBounds(BlockPos.containing(to))) return true;
                if (!SkyRoute.ready(level,from,to)) {
                    route.request(level,sky,from,to);
                    return false;
                }
                Hit hit=segment(sky,from,to,true);
                age++;
                // Resolve collisions on the last segment before the range fuze.
                // An empty hit denotes a detonation in free air.
                if (hit==null && (to!=next || age>=SkyBallistics.LIFETIME)) {
                    hit=new Hit(to,null,null);
                }
                if (hit!=null) {
                    impact(level,sky,gunner,SkyBurst.key(sky,launch),hit,to.subtract(from));
                    return true;
                }
                from=to;
            }
            return false;
        }
    }

    // Add exposed windows to this same explosion, before other listeners
    // filter the list (claims, protections). Never increase its damage radius.
    static void pressureWave(net.neoforged.neoforge.event.level.ExplosionEvent.Detonate event) {
        var blast=event.getExplosion();
        if (!(blast.getDirectSourceEntity() instanceof SkyRanger sky)
                || !(event.getLevel() instanceof ServerLevel level)) return;
        var p=blast.center();
        // The outer pressure pulse adds motion only. Let vanilla handle
        // damage and the stronger inner knockback once.
        for (var entity : level.getEntities(sky,new AABB(p,p).inflate(WAVE_RADIUS),
                e->(e instanceof net.minecraft.world.entity.LivingEntity
                        || e instanceof net.minecraft.world.entity.item.ItemEntity)
                        && e.isAlive() && !e.noPhysics && !e.isSpectator() && !e.isPassenger())) {
            var d=entity.getBoundingBox().getCenter().subtract(p);
            double distance=d.length();
            if (distance>=WAVE_RADIUS || distance<1e-5) continue;
            double exposure=net.minecraft.world.level.Explosion.getSeenPercent(p,entity);
            double force=0.48*(1-distance/WAVE_RADIUS)*exposure;
            if (force<0.005) continue;
            entity.push(d.x/distance*force,(d.y/distance+0.17)*force,d.z/distance*force);
            entity.hurtMarked=true;
        }
        if (!blast.interactsWithBlocks()) return;
        var affected=event.getAffectedBlocks();
        for (var pos:BlockPos.withinManhattan(BlockPos.containing(p),WAVE_RADIUS,WAVE_RADIUS,WAVE_RADIUS)) {
            if (pos.distToCenterSqr(p)>WAVE_RADIUS*WAVE_RADIUS || !level.hasChunkAt(pos)
                    || !level.getWorldBorder().isWithinBounds(pos)) continue;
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
        // Put the origin just outside the struck face so adjacent windows
        // and entities are not shielded by the impact block itself.
        Vec3 p=hit.block()==null ? hit.point() : hit.point().relative(hit.block().getDirection(),0.015);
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
