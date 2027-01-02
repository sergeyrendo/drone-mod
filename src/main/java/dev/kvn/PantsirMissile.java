package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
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
    public static final float POWER=8f;
    public static final float SCALE=0.87f/16f, LENGTH=53.54f*SCALE;
    private static final int EXIT_TICKS=5;
    private static final int SLOWDOWN=3;
    public static final double MAX_STEP=1300.0/20/SLOWDOWN;
    private static final int MAX_DISTANCE=18_000;
    // A pole or a tree trunk crossing the beam breaks neither guidance nor the command link. Cover does.
    private static final int HIDDEN_TICKS=3;
    private static final int BOOST=24;
    private static final EntityDataAccessor<Long> RAIL=
            SynchedEntityData.defineId(PantsirMissile.class,EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Long> LAUNCH_TICK=
            SynchedEntityData.defineId(PantsirMissile.class,EntityDataSerializers.LONG);
    private int tube;
    private Pantsir launcher;
    private Entity target;
    private int releaseAtLaunch;
    private Vec3 course, destination, previousContact;
    private int age, unseen, shadowed;
    private double distance;

    public PantsirMissile(EntityType<? extends PantsirMissile> type,Level level) { super(type,level); }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(RAIL,0L);
        builder.define(LAUNCH_TICK,0L);
    }

    public long launchTick() { return entityData.get(LAUNCH_TICK); }

    void launch(Pantsir vehicle,ServerPlayer gunner,int slot,Pantsir.Tube socket,Entity contact) {
        launcher=vehicle;
        entityData.set(LAUNCH_TICK,level().getGameTime());
        tube=slot;
        target=contact;
        releaseAtLaunch=vehicle.radarRelease();
        course=socket.axis();
        setOwner(gunner);
        setPos(socket.at(extension(0)));
        orient(course);
        xRotO=getXRot();
        yRotO=getYRot();
        setDeltaMovement(course.scale(extension(1)-extension(0)));
        syncRail();
    }

    /** Called by the launcher every tick. The world does not tick an entity in a chunk that
     * is not ready, and without this the missile would hang in the air there for good. */
    void sustain(ServerLevel level) {
        if (level.isPositionEntityTicking(blockPosition())) return;
        // Skip Entity.tick, which looks for fluid here and would generate the chunk on the spot.
        setOldPosAndRot();
        tickCount++;
        advance(level);
    }

    private void syncRail() {
        entityData.set(RAIL,age>EXIT_TICKS ? 0L : ((long)launcher.getId()<<32) | tube<<8 | age);
    }

    private static double extension(float t) {
        return (LENGTH+0.06)*Math.pow(Math.max(0,t)/EXIT_TICKS,1.65)-0.06;
    }

    // Stretch free flight in time and scale displacement by the same factor.
    // The tube animation and the distance covered by each phase stay intact.
    static double step(int age) {
        if (age<EXIT_TICKS) return extension(age+1)-extension(age);
        double free=(age-EXIT_TICKS)/(double)SLOWDOWN;
        if (free<8) return Mth.lerp(free/8.0,2.0/SLOWDOWN,MAX_STEP);
        return Mth.lerp(Mth.smoothstep(Math.min(1,(free-8)/501.0)),MAX_STEP,5.78/SLOWDOWN);
    }

    private Vec3 manualAim() {
        if (!(getOwner() instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator() || player.getVehicle()!=launcher
                || launcher.seat(player)!=SkyRanger.GUNNER) return null;
        return launcher.missileAim(distance+256);
    }

    // While inside the tube the owner's interpolated rack is the render frame.
    // Interpolating two independently networked entities would show a gap.
    public Pantsir.Tube rail(float t) {
        long rail=entityData.get(RAIL);
        return rail!=0 && level().getEntity((int)(rail>>>32)) instanceof Pantsir truck
                ? truck.tube((int)(rail>>>8)&15,t) : null;
    }

    public double exposed(float t) {
        return extension((entityData.get(RAIL)&255)-1+t);
    }

    private void orient(Vec3 direction) {
        setYRot((float)Math.atan2(-direction.x,direction.z)*Mth.RAD_TO_DEG);
        setXRot(-(float)Math.asin(Mth.clamp(direction.y,-1,1))*Mth.RAD_TO_DEG);
    }

    @Override public void lerpTo(double x,double y,double z,float yaw,float pitch,int count) {
        destination=new Vec3(x,y,z);
        setRot(yaw,pitch);
    }

    // Estimate the next few positions in game ticks. Use sampled displacement
    // for aircraft moved with setPos and ignore discontinuities after teleports.
    private Vec3 intercept(Vec3 start,double speed) {
        Vec3 center=SkyRadar.center(target,1);
        var step=previousContact==null ? target.getDeltaMovement() : center.subtract(previousContact);
        previousContact=center;
        if (step.lengthSqr()>25) return center;
        double ticks=Mth.clamp(center.distanceTo(start)/speed-1,0,10);
        return center.add(step.scale(ticks));
    }

    @Override public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel server)) {
            if (destination!=null) {
                var motion=destination.subtract(position());
                if (motion.lengthSqr()>1e-6) orient(motion.normalize());
                setPos(destination);
                destination=null;
            }
            return;
        }
        advance(server);
    }

    private void advance(ServerLevel server) {
        if (launcher==null || launcher.level()!=server || tickCount>800*SLOWDOWN || distance>=MAX_DISTANCE) {
            discard();
            return;
        }
        var start=position();
        Vec3 next;
        boolean attached=age<EXIT_TICKS && !launcher.isRemoved();
        if (attached) {
            var socket=launcher.tube(tube,1);
            course=socket.axis();
            next=socket.at(extension(age+1));
            if (target!=null) previousContact=SkyRadar.center(target,1);
        } else {
            double speed=step(age);
            // The radar guides the missile, so a target that stays in the blind
            // cone or behind cover is lost for good. A momentary gap is not enough.
            if (target!=null && (releaseAtLaunch!=launcher.radarRelease() || !target.isAlive()
                    || target.level()!=server || target.isSpectator())) target=null;
            if (target!=null) {
                unseen=launcher.illuminates(target) ? 0 : unseen+1;
                if (unseen>=HIDDEN_TICKS) target=null;
            }
            // Commands reach the missile in a straight line as well. Behind a house or a hill
            // it flies on as it was. After a few ticks the link is gone for good.
            if (shadowed<HIDDEN_TICKS && distance>BOOST) switch (SkyRadar.sight(launcher,launcher.radarOrigin(1),start)) {
                case CLEAR -> shadowed=0;
                case BLOCKED -> shadowed++;
                case UNKNOWN -> {}
            }
            if (shadowed>=HIDDEN_TICKS) target=null;
            Vec3 goal=shadowed>0 ? null : target!=null ? intercept(start,speed) : manualAim();
            if (goal!=null) {
                Vec3 toward=goal.subtract(start);
                double range=toward.length();
                if (range>1e-5) {
                    Vec3 wish=toward.scale(1/range);
                    double alignment=wish.dot(course);
                    if (target==null) {
                        course=wish;
                    } else if (range<=speed*1.5) {
                        course=wish;
                        speed=Math.min(speed,range);
                    } else {
                        if (alignment< -0.85) wish=Math.abs(course.y)>0.9 ? new Vec3(1,0,0) : new Vec3(0,1,0);
                        course=course.lerp(wish,0.5).normalize();
                        if (alignment<0.55) speed=Math.min(speed,1.25/SLOWDOWN);
                    }
                }
            }
            next=start.add(course.scale(Math.min(speed,MAX_DISTANCE-distance)));
        }
        if (!server.getWorldBorder().isWithinBounds(BlockPos.containing(next))) {
            discard();
            return;
        }
        double travelled=distance+start.distanceTo(next);
        // The launcher carries a guided missile over terrain that isn't loaded, just as
        // the radar sees through it. Generating the way there would take far longer than
        // the flight. Around the contact the world is loaded and cover works as usual.
        boolean guided=target!=null && !launcher.isRemoved();
        boolean ready=SkyRoute.ready(server,start,next);
        if (travelled<=SkyRadar.RANGE) {
            var ahead=start.add(course.scale(Math.min(4*MAX_STEP,SkyRadar.RANGE-distance)));
            launcher.cannon.route.request(server,launcher,start,ahead);
            if (travelled>BOOST) SkyRoute.follow(server,this,next);
            if (!ready && !guided) return;
        } else if (!guided && (!ready || !server.isPositionEntityTicking(BlockPos.containing(next)))) {
            // Long shots are allowed only where players already keep the world ticking.
            discard();
            return;
        }
        var hit=ready ? SkySight.segment(launcher,start,next,true) : null;
        if (hit==null && !attached && target!=null && SkyRadar.center(target,1).distanceToSqr(next)<0.04)
            hit=new SkySight.Hit(next,target,null);
        if (hit!=null) {
            burst(server,hit);
            discard();
            return;
        }
        orient(course);
        setDeltaMovement(next.subtract(start));
        setPos(next);
        distance=travelled;
        age++;
        if (age<=EXIT_TICKS+1) syncRail();
    }

    private void burst(ServerLevel level,SkySight.Hit hit) {
        var p=hit.block()==null ? hit.point() : hit.point().relative(hit.block().getDirection(),0.03);
        var gunner=getOwner() instanceof ServerPlayer player ? player : null;
        if (gunner==null || gunner.level()!=level || !level.mayInteract(gunner,BlockPos.containing(hit.point()))
                || hit.block()!=null && !level.mayInteract(gunner,hit.block().getBlockPos())) return;
        setPos(p);
        boolean hornetHit=hit.entity() instanceof Hornet h && !h.isInvulnerable() && !h.variant().geran();
        if (hit.block()!=null && hit.block().getDirection()==net.minecraft.core.Direction.UP)
            GroundBurst.send(level,this,p,2.35f,.15,SkyBurst.VIEW_RANGE);
        FlightControl.broadcast(level,launcher,new SkyBurst(SkyBurst.key(launcher,-getId()),
                hornetHit ? SkyBurst.Kind.HORNET_MISSILE : SkyBurst.Kind.MISSILE_BLAST,p,course.reverse()));
        var damage=new PantsirDamage(this,gunner,hit.entity());
        var blast=level.explode(this,damage,damage.calculator(),p.x,p.y,p.z,
                POWER,false,Level.ExplosionInteraction.TNT,false,ParticleTypes.EXPLOSION,
                ParticleTypes.EXPLOSION_EMITTER,hornetHit ?
                net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.EMPTY)
                : SoundEvents.GENERIC_EXPLODE);
        blast.getHitPlayers().keySet().forEach(player -> player.hurtMarked=true);
        if (hit.entity() instanceof Hornet hornet && !hornet.isInvulnerable()) {
            hornet.missile(hit.modelPoint(), hit.part(), course);
        } else if (hit.entity() instanceof Drone drone && !drone.isInvulnerable() && drone.isAlive()) {
            FlightControl.crashed(level,drone);
            drone.discard();
        }
    }

    @Override public boolean shouldRenderAtSqrDistance(double d) { return d<512*512; }
}
