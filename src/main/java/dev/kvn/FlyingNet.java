package dev.kvn;

import com.google.gson.Gson;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

public final class FlyingNet extends Projectile {
    private static final EntityDataAccessor<Long> FIRED = SynchedEntityData.defineId(FlyingNet.class, EntityDataSerializers.LONG);
    private static final AnimationTrack OPEN = load();
    private final double[] velocity = new double[3];

    private static AnimationTrack load() {
        // The visible weave and the swept collision volume must unfold at the same rate.
        var stream = FlyingNet.class.getResourceAsStream("/data/kvn/net_flight.json");
        if (stream == null) throw new IllegalStateException("Missing net flight animation");
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return new Gson().fromJson(reader, AnimationTrack.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public FlyingNet(EntityType<? extends FlyingNet> type, Level level) {
        super(type, level);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(FIRED, 0L);
    }

    void launch(Player player) {
        setOwner(player);
        entityData.set(FIRED, level().getGameTime());
        // Start behind the muzzle so a shot against a wall cannot spawn through it.
        double side = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        var right = Vec3.directionFromRotation(0, player.getYRot()+90);
        var look = player.getLookAngle();
        double[] launch = new double[6];
        NativeCommon.launchNet(launch, side, right.x, right.z, look.x, look.y, look.z);
        setPos(player.getEyePosition().add(launch[0], launch[1], launch[2]));
        setDeltaMovement(launch[3], launch[4], launch[5]);
    }

    public float time(float partial) {
        return (level().getGameTime() - entityData.get(FIRED) + partial) / 20f;
    }

    public Vector3f size(float time) {
        return OPEN.size(time).mul(1.4f);
    }

    public Quaternionf orientation(float time) {
        Vec3 motion = getDeltaMovement();
        return new Quaternionf().rotationY((float) Math.atan2(motion.x, motion.z))
                .rotateX((float) Math.atan2(-motion.y, motion.horizontalDistance()))
                .rotateY((float) (Math.PI/2)).mul(OPEN.orientation(time));
    }

    @Override public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel server)) return;
        if (tickCount >= 36 || !server.hasChunkAt(blockPosition())) {
            discard();
            return;
        }
        // The trigger reaches its stop at 0.1 s in the shoot clip.
        if (tickCount < 2) return;
        if (tickCount == 2) {
            server.playSound(null, blockPosition(), SoundEvents.CROSSBOW_SHOOT, SoundSource.PLAYERS, 1, 0.8f);
        }
        var step = getDeltaMovement();
        float t = (tickCount + 0.5f) / 20;
        var half = new Vec3(size(t).mul(0.22f/16, 0.65f/16, 0.65f/16));
        var sheet = new OrientedBox(OrientedBox.Part.CONTACT, 0, position(), half, orientation(t));
        var sweep = sheet.bounds.expandTowards(step);
        double first = 1;
        Drone target = null;
        for (var shape : server.getBlockCollisions(this, sweep)) {
            for (var block : shape.toAabbs()) first = Math.min(first, sheet.contact(block, Vec3.ZERO, step));
        }
        for (var drone : server.getEntitiesOfClass(Drone.class, sweep.inflate(3.5))) {
            if (!drone.isAlive() || drone.netted() || drone.isInvulnerable()
                    || drone instanceof Hornet hornet && hornet.flightTicks() < 0) continue;
            // Test relative motion so a fast crossing aircraft cannot skip over the net in one tick.
            Vec3 travel = drone.position().subtract(drone.xo, drone.yo, drone.zo);
            if (travel.lengthSqr() > 9 || drone.tickCount == 0) travel = Vec3.ZERO;
            var relative = new OrientedBox(sheet.part, 0, position().add(travel), half, sheet.rotation);
            Vec3 delta = step.subtract(travel);
            for (var part : new Airframe(drone, 1).boxes()) {
                if (part.part == OrientedBox.Part.SOCKET) continue;
                double hit = OrientedBox.first(relative, part, delta);
                if (hit < first) {
                    first = hit;
                    target = drone;
                }
            }
        }
        setPos(position().add(step.scale(first)));
        if (first < 1) {
            if (target != null) {
                target.catchInNet(position(), step);
                if (getOwner() instanceof Player player) {
                    player.displayClientMessage(Component.translatable("kvn.chipa.caught"), true);
                }
            }
            server.playSound(null, blockPosition(), SoundEvents.WOOL_PLACE, SoundSource.PLAYERS, 1, 0.65f);
            discard();
            return;
        }
        NativeCommon.advanceNet(velocity, step.x, step.y, step.z);
        setDeltaMovement(velocity[0], velocity[1], velocity[2]);
    }

    @Override public boolean shouldRenderAtSqrDistance(double distance) {
        return distance < 96*96;
    }
}
