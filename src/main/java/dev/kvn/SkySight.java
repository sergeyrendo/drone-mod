package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import ru.player.firesystem.api.FireSystemApi;
import ru.player.firesystem.fire.FireConfig;
import ru.player.firesystem.fire.FireMaterials;
import ru.player.firesystem.fire.WorldFire;
import java.util.ArrayList;
import java.util.List;

final class SkySight {
    private static final float SHELL_POWER = 0.3f * 4.0f; // 30% of vanilla TNT
    private static final float PANTSIR_SHELL_POWER = 0.5f * 4.0f;
    private static final int WAVE_RADIUS = 5;
    private static final Direction[] FACES=Direction.values();
    record Hit(Vec3 point, Entity entity, BlockHitResult block, boolean denied, Vec3 modelPoint, OrientedBox.Part part) {
        Hit(Vec3 point,Entity entity,BlockHitResult block,boolean denied,Vec3 modelPoint) {
            this(point,entity,block,denied,modelPoint,null);
        }
        Hit(Vec3 point,Entity entity,BlockHitResult block,boolean denied) { this(point,entity,block,denied,point); }
        Hit(Vec3 point,Entity entity,BlockHitResult block) { this(point,entity,block,false); }
    }
    private final List<Round> rounds = new ArrayList<>();
    // Voxel Trauma hooks the four-argument segment method, including its
    // local point and entity. Supply the physical round's clip context per gun.
    private SkyBallistics.Path shotPath;
    final SkyRoute route = new SkyRoute();

    static Hit trace(SkyRanger sky, Vec3 start, Vec3 direction) {
        var level = sky.level();
        int range = 0;
        // A requested chunk may still be generating. Reading it would stop the server until it is done.
        while (range < SkyBallistics.RANGE && SkyRoute.ready(level,start.add(direction.scale(range)),
                start.add(direction.scale(range + 8)))) range += 8;
        Vec3 end = start.add(direction.scale(range));
        Hit hit = segment(sky,start,end,false);
        return hit == null ? new Hit(end,null,null) : hit;
    }

    private ClipContext clipContext(SkyRanger sky,Vec3 start,Vec3 end) {
        if (shotPath!=null && shotPath.getFrom()==start && shotPath.getTo()==end) return shotPath;
        return new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,sky);
    }

    // First impact along this tick's segment, including an aircraft crossing
    // between ticks. Clip in its moving frame and convert the fraction back
    // to world space before comparing with the nearest block.
    static Hit segment(SkyRanger sky, Vec3 start, Vec3 end, boolean moving) {
        var level = sky.level();
        var block=level.clip(sky.cannon.clipContext(sky,start,end));
        Vec3 point = block.getLocation();
        Entity target = null;
        Vec3 modelPoint = null;
        OrientedBox.Part part = null;
        for (var entity : level.getEntities(sky, new AABB(start, point).inflate(moving ? 5 : 1.5),
                e -> e.isPickable() && e.isAlive() && !e.isSpectator() && !e.isPassengerOfSameVehicle(sky))) {
            var step = moving ? entity.position().subtract(entity.getPosition(0)) : Vec3.ZERO;
            Vec3 from = step.lengthSqr()<=25 ? start.add(step) : start;
            var bounds = entity.getBoundingBox();
            // Do not re-classify the hit point after the explosion. Hull and
            // wing OBBs can overlap, and the first surface determines damage.
            ModelBounds.Contact contact = null;
            Vec3 hit;
            if (entity instanceof Hornet && bounds instanceof ModelBounds model) {
                contact = model.firstContact(from,end);
                hit = contact == null ? null : contact.point();
            } else hit = bounds.clip(from,end).orElse(null);
            if (hit == null || from.distanceToSqr(end)<1e-12) continue;
            Vec3 impact = start.lerp(end,from.distanceTo(hit)/from.distanceTo(end));
            if (start.distanceToSqr(impact)<start.distanceToSqr(point)) {
                target = entity;
                modelPoint = hit;
                part = contact == null ? null : contact.part();
                point = impact;
            }
        }
        return target == null && block.getType()==HitResult.Type.MISS ? null :
                new Hit(point,target,target==null ? block : null,false,modelPoint==null ? point : modelPoint,part);
    }

    private static Hit shotSegment(ServerLevel level,SkyRanger sky,Player gunner,Vec3 start,Vec3 end,boolean moving) {
        var path=new SkyBallistics.Path(start,end,sky,true);
        var previous=sky.cannon.shotPath;
        Hit hit;
        try {
            sky.cannon.shotPath=path;
            hit=segment(sky,start,end,moving);
        } finally {
            sky.cannon.shotPath=previous;
        }
        if (path.crossed!=null) {
            double stop=hit==null ? Double.POSITIVE_INFINITY : start.distanceToSqr(hit.point());
            for (var timber:path.crossed) {
                if (start.distanceToSqr(timber.getLocation())>=stop) break;
                var pos=timber.getBlockPos();
                var state=level.getBlockState(pos);
                if (state.isAir()) continue; // neighbour update, e.g. a bamboo stalk
                if (!SkyBallistics.timber(state) || !ShellBlast.canBreak(level,pos,state)
                        || (gunner!=null && (!level.mayInteract(gunner,pos) || NeoForge.EVENT_BUS
                            .post(new BlockEvent.BreakEvent(level,pos,state,gunner)).isCanceled()))
                        || level.getBlockState(pos)!=state || !level.destroyBlock(pos,true,sky)) {
                    return new Hit(timber.getLocation(),null,timber,true);
                }
            }
        }
        if (hit!=null && hit.block()!=null && gunner!=null && !level.mayInteract(gunner,hit.block().getBlockPos()))
            return new Hit(hit.point(),null,hit.block(),true);
        return hit;
    }

    static int clearance(SkyRanger sky,Vec3 pivot,Vec3 direction,double ticks) {
        Vec3 muzzle = pivot.add(direction.scale(SkyBallistics.MUZZLE));
        Vec3 velocity = direction.scale(SkyBallistics.speed(sky)).add(sky.getDeltaMovement());
        var endPoint=SkyBallistics.position(muzzle,velocity,ticks);
        if (!SkyRoute.ready((ServerLevel)sky.level(),pivot,endPoint)) return SkyRanger.ACQUIRING;
        Vec3 start = pivot;
        for (int age=0;age<=Math.ceil(ticks);age++) {
            var end = SkyBallistics.position(muzzle,velocity,Math.min(ticks,age));
            if (sky.level().clip(SkyBallistics.prediction(start,end,sky))
                    .getType()!=HitResult.Type.MISS) return SkyRanger.BLOCKED;
            start = end;
        }
        return SkyRanger.READY;
    }

    void fire(ServerLevel level, SkyRanger sky, Player gunner, Vec3 pivot, Vec3 direction) {
        fire(level,sky,gunner,pivot,pivot.add(direction.scale(SkyBallistics.MUZZLE)),direction,SkyBurst.key(sky,sky.tickCount));
    }

    void fire(ServerLevel level,SkyRanger sky,Player gunner,Vec3 pivot,Vec3 muzzle,Vec3 direction,long id) {
        var obstruction = shotSegment(level,sky,gunner,pivot,muzzle,false);
        if (obstruction != null) muzzle = obstruction.point();
        var velocity = direction.scale(SkyBallistics.speed(sky)).add(sky.getDeltaMovement());
        var kind=sky instanceof Pantsir ? SkyBurst.Kind.SALVO : SkyBurst.Kind.SHOT;
        FlightControl.broadcast(level,sky,new SkyBurst(id,kind,muzzle,velocity));
        if (obstruction != null) {
            impact(level,sky,gunner,id,obstruction,velocity);
            return;
        }
        rounds.add(new Round(gunner,pivot,muzzle,velocity,sky.tickCount,id));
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
        private final long id;
        private Vec3 from;
        private int age;

        Round(Player gunner,Vec3 pivot,Vec3 muzzle,Vec3 velocity,int launch,long id) {
            this.id=id;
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
                Hit hit=shotSegment(level,sky,gunner,from,to,true);
                age++;
                // Resolve collisions on the last segment before the range fuze.
                // An empty hit denotes a detonation in free air.
                if (hit==null && (to!=next || age>=SkyBallistics.LIFETIME)) {
                    hit=new Hit(to,null,null);
                }
                if (hit!=null) {
                    impact(level,sky,gunner,id,hit,to.subtract(from));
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
        if (blast instanceof ShellBlast shell) shell.include(affected);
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

    static void impact(ServerLevel level,SkyRanger sky,Player gunner,long id,Hit hit,Vec3 flight) {
        // Sample the surface before the explosion removes it. One packet drives
        // the SnAssets effect instead of also sending the vanilla smoke cloud.
        FlightControl.broadcast(level,sky,SkyBurst.impact(level,id,hit,flight));
        if (hit.denied()) return;
        // Put the origin just outside the struck face so adjacent windows
        // and entities are not shielded by the impact block itself.
        Vec3 p=hit.block()==null ? hit.point() : hit.point().relative(hit.block().getDirection(),0.015);
        var block=hit.block();
        boolean preserveTerrain=sky instanceof Pantsir;
        float power=preserveTerrain ? PANTSIR_SHELL_POWER : SHELL_POWER;
        // AFS also listens for vanilla TNT. Give the shell exactly one fire
        // path, with the real pre-blast material and surviving contact face.
        FireSystemApi.withoutVanillaExplosionFire(()->{
            Explosion blast;
            // ShellBlast explicitly breaks the impact block and can ignite
            // neighbours. Pantsir cannon shells must skip both paths, even
            // when a round detonates in the air or against a mob by a wall.
            if (block!=null && !preserveTerrain) {
                boolean fuel=flammable(level,block.getBlockPos());
                var shell=new ShellBlast(level,sky,gunner,p,power,block.getBlockPos());
                if (shell.detonate(level,block,flight) && fuel) ignite(level,block);
                blast=shell;
            } else {
                var direct=preserveTerrain && hit.entity() instanceof net.minecraft.world.entity.LivingEntity
                        ? new PantsirDamage(sky,gunner,hit.entity()) : null;
                blast=level.explode(sky,direct==null ? level.damageSources().explosion(sky,gunner) : direct,
                    direct==null ? null : direct.calculator(),
                    p.x,p.y,p.z,power,false,preserveTerrain ? Level.ExplosionInteraction.NONE : Level.ExplosionInteraction.TNT,false,
                    ParticleTypes.EXPLOSION,ParticleTypes.EXPLOSION_EMITTER,SoundEvents.GENERIC_EXPLODE);
            }
            blast.getHitPlayers().keySet().forEach(player -> player.hurtMarked=true);
        });
        // Drone.hurt ignores explosion damage. Keep the direct intercept,
        // including the Geran's separate payload zone.
        if (hit.entity() instanceof Hornet hornet) {
            hornet.intercept(hit.modelPoint(), hit.part(), 2, flight);
        } else if (hit.entity() instanceof GeranWreck wreck && wreck.isAlive()) {
            wreck.strike(level, hit.modelPoint(), hit.part(), flight);
        } else if (hit.entity() instanceof Drone drone && !drone.isInvulnerable()) {
            FlightControl.crashed(level, drone);
            drone.discard();
        }
    }

    private static boolean flammable(ServerLevel level,BlockPos pos) {
        if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        var state=level.getBlockState(pos);
        return state.getFluidState().isEmpty() && FireMaterials.burnable(state,level,pos);
    }

    private static void ignite(ServerLevel level,BlockHitResult hit) {
        if (!FireConfig.enabled() || !level.getGameRules().getBoolean(GameRules.RULE_DOFIRETICK)) return;
        var pos=hit.getBlockPos();
        if (level.getBlockState(pos).isAir()) {
            // Fragile blocks can disappear in the explosion. Only consider
            // exposed neighbours of that exact hole, never through a wall.
            for (var side:FACES) {
                var next=pos.relative(side);
                if (flammable(level,next) && kindle(level,next)) return;
            }
            // Wool and leaves can lose the entire first ring. Reach the
            // crater rim through one empty cell, never across another block.
            for (var side:FACES) {
                var gap=pos.relative(side);
                if (!level.hasChunkAt(gap) || !level.isEmptyBlock(gap)) continue;
                for (var edge:FACES) {
                    if (edge==side.getOpposite()) continue;
                    var next=gap.relative(edge);
                    if (flammable(level,next) && kindle(level,next)) return;
                }
            }
        } else if (flammable(level,pos)) kindle(level,pos);
    }

    private static boolean kindle(ServerLevel level,BlockPos pos) {
        return WorldFire.get(level).burning(pos) || FireSystemApi.ignite(level,pos,1.0f);
    }
}
