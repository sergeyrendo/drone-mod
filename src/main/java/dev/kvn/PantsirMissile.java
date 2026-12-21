package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Server-authoritative projectile. The client interpolates positions and draws the trail. */
public final class PantsirMissile extends Projectile {
    public static final float POWER=4f;
    private Pantsir launcher;
    private Entity target;
    private Vec3 course, destination, aim;
    private int steps, age;
    private double distance;

    public PantsirMissile(EntityType<? extends PantsirMissile> type,Level level) { super(type,level); }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}

    void launch(Pantsir vehicle,ServerPlayer gunner,Vec3 start,Vec3 direction,Entity contact) {
        launcher=vehicle;
        target=contact;
        course=direction.normalize();
        aim=SkySight.trace(vehicle,vehicle.camera(SkyRanger.GUNNER,1),vehicle.barrelDirection(1)).point();
        setOwner(gunner);
        setPos(start);
        orient(course);
        setDeltaMovement(course.scale(0.32));
    }

    private void orient(Vec3 direction) {
        setYRot((float)Math.atan2(-direction.x,direction.z)*Mth.RAD_TO_DEG);
        setXRot(-(float)Math.asin(Mth.clamp(direction.y,-1,1))*Mth.RAD_TO_DEG);
    }

    @Override public void lerpTo(double x,double y,double z,float yaw,float pitch,int count) {
        destination=new Vec3(x,y,z);
        steps=Math.clamp(count,1,2);
        setRot(yaw,pitch);
    }

    @Override public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel server)) {
            if (steps>0) {
                Vec3 next=position().lerp(destination,1.0/steps--);
                var motion=next.subtract(position());
                if (motion.lengthSqr()>1e-6) orient(motion.normalize());
                setPos(next);
            }
            return;
        }
        if (launcher==null || launcher.level()!=server || tickCount>300 || distance>=SkyRadar.RANGE) {
            discard();
            return;
        }
        var start=position();
        // Leave the container along its own axis before following a radar contact.
        if (age>2 && target==null) {
            var toward=aim.subtract(start);
            if (toward.dot(course)>0) course=course.lerp(toward.normalize(),0.42).normalize();
        }
        if (age>2 && target!=null) {
            if (!target.isAlive() || target.level()!=server || target.isSpectator() || target.isInvisible()) target=null;
            else {
                var toward=SkyRadar.center(target,1).subtract(start);
                if (toward.lengthSqr()>1e-6 && toward.normalize().dot(course)>0)
                    course=course.lerp(toward.normalize(),0.32).normalize();
            }
        }
        double speed=Math.min(5.5,0.32+age*0.43);
        Vec3 next=start.add(course.scale(speed));
        if (!server.getWorldBorder().isWithinBounds(BlockPos.containing(next))) {
            discard();
            return;
        }
        if (age%4==0) launcher.cannon.route.request(server,launcher,start,start.add(course.scale(64)));
        if (!SkyRoute.ready(server,start,next)) {
            launcher.cannon.route.request(server,launcher,start,next);
            return;
        }
        var hit=SkySight.segment(launcher,start,next,true);
        if (hit!=null) {
            burst(server,hit);
            discard();
            return;
        }
        orient(course);
        setDeltaMovement(next.subtract(start));
        setPos(next);
        distance+=speed;
        age++;
    }

    private void burst(ServerLevel level,SkySight.Hit hit) {
        var p=hit.block()==null ? hit.point() : hit.point().relative(hit.block().getDirection(),0.03);
        var gunner=getOwner() instanceof ServerPlayer player ? player : null;
        if (gunner==null || gunner.level()!=level || !level.mayInteract(gunner,BlockPos.containing(hit.point()))
                || hit.block()!=null && !level.mayInteract(gunner,hit.block().getBlockPos())) return;
        FlightControl.broadcast(level,launcher,new SkyBurst(SkyBurst.key(launcher,-getId()),
                SkyBurst.Kind.MISSILE_BLAST,p,course.reverse()));
        var blast=level.explode(this,level.damageSources().explosion(this,gunner),null,p.x,p.y,p.z,
                POWER,false,Level.ExplosionInteraction.TNT,false,ParticleTypes.EXPLOSION,
                ParticleTypes.EXPLOSION_EMITTER,SoundEvents.GENERIC_EXPLODE);
        blast.getHitPlayers().keySet().forEach(player -> player.hurtMarked=true);
        if (hit.entity() instanceof Drone drone && !drone.isInvulnerable() && drone.isAlive()) {
            FlightControl.crashed(level,drone);
            drone.discard();
        }
    }

    @Override public boolean shouldRenderAtSqrDistance(double d) { return d<512*512; }
}
