package dev.kvn;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

public final class IglaMissile extends Projectile {
    // The folded round first moves at 0.4 s in the supplied fire clip.
    public static final int LAUNCH_TICKS = 8;
    public static final int EXIT_TICKS = 12;
    private final double[] nextPosition = new double[3];
    private Drone target;

    public IglaMissile(EntityType<? extends IglaMissile> type, Level level) {
        super(type, level);
    }

    void launch(Player shooter, Drone drone) {
        target = drone;
        setOwner(shooter);
        double side = shooter.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        Vec3 right = Vec3.directionFromRotation(0, shooter.getYRot() + 90);
        Vec3 start = shooter.getEyePosition().add(right.scale(0.2064 * side)).add(0, -0.0806, 0);
        setPos(start);
        setInvisible(true);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {}

    @Override
    public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel server)) {
            if (!isInvisible()) {
                trail();
                dev.kvn.client.DroneAudio.missile(this);
            }
            return;
        }
        if (target == null || !target.isAlive() || target.level() != server || tickCount > 140) {
            discard();
            return;
        }
        if (tickCount < EXIT_TICKS) return;
        setInvisible(false);
        Vec3 destination = Igla.center(target, 1);
        nextPosition[0] = destination.x;
        nextPosition[1] = destination.y;
        nextPosition[2] = destination.z;
        boolean reaches = NativeCommon.missileStep(nextPosition, getX(), getY(), getZ());
        Vec3 next = new Vec3(nextPosition[0], nextPosition[1], nextPosition[2]);
        // Sweep every step, including the last one, so even thin cover stops the projectile.
        var block = server.clip(new ClipContext(position(), next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        if (block.getType() != HitResult.Type.MISS) {
            burst(server, block.getLocation());
            return;
        }
        if (reaches) {
            if (target instanceof Hornet hornet && !hornet.isInvulnerable()) {
                if (hornet.variant().geran() && hornet.getBoundingBox() instanceof ModelBounds model) {
                    var contact = model.firstContact(position(),next);
                    if (contact != null) hornet.intercept(contact.point(),contact.part(),4);
                    else hornet.shatter();
                } else hornet.shatter();
            } else if (!target.isInvulnerable()) {
                FlightControl.crashed(server, target);
                target.discard();
            }
            burst(server, destination);
            return;
        }
        setDeltaMovement(next.subtract(position()));
        setPos(next);
        FlightNoise.engines(this);
    }

    private void trail() {
        Vec3 motion = getDeltaMovement();
        if (motion.lengthSqr() < 1e-6 || (getOwner() != null && distanceToSqr(getOwner()) < 16)) return;
        for (int i = 0; i < 4; i++) {
            Vec3 p = position().subtract(motion.scale(0.55 + i * 0.25));
            level().addParticle(i == 0 ? ParticleTypes.FLAME : ParticleTypes.SMOKE, p.x, p.y, p.z, 0, 0.01, 0);
        }
    }

    private void burst(ServerLevel level, Vec3 point) {
        if (!(target instanceof Hornet && target.isRemoved()))
            FlightControl.broadcast(level, new GrenadeBurst(point, Grenade.Kind.OFSP_25, List.of()));
        else FlightControl.iglaFlash(level,point);
        discard();
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return !isInvisible() && distance < 160 * 160;
    }
}
