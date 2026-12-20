package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Optional;
import java.util.UUID;

public final class Hornet extends Drone {
    public static final int RANGE = 15_000;
    public static final int START_TICKS = 24;
    public static final double PIVOT = 6.02 / 16;
    private static final float GLIDE_PITCH = 4;
    private static final double GLIDE_SPEED = 0.35;
    private static final float MAX_TURN = 0.9f, MAX_PITCH_RATE = 0.8f; // degrees per tick
    private static final EntityDataAccessor<Optional<BlockPos>> LOCK =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);
    private static final EntityDataAccessor<Vector3f> OFFSET =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Long> START =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.LONG);
    private int throttle;
    private float bank, turnRate, pitchRate;
    private UUID launcher;

    public Hornet(EntityType<? extends Hornet> type, Level level) {
        super(type, level);
    }

    @Override protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(LOCK, Optional.empty());
        entityData.define(OFFSET, new Vector3f());
        entityData.define(START, 0L);
    }

    void mount(ServerPlayer player, Launcher frame) {
        launcher = frame.getUUID();
        Vec3 pivot = frame.position().add(Launcher.MOUNT.yRot(-frame.getYRot() * Mth.DEG_TO_RAD));
        place(player, pivot.add(0, -PIVOT, 0));
        setYRot(frame.getYRot());
        setXRot(Launcher.PITCH);
        entityData.set(START, level().getGameTime() + START_TICKS);
        updateRotation();
    }

    public long flightTicks() {
        return level().getGameTime() - entityData.get(START);
    }

    // Keep an in-flight entity in the tick list across section changes. A chunk can
    // have all its collision data before its surrounding 5x5 area ticks entities.
    // The short-lived flight tickets and the swept collision check still apply.
    @Override public boolean isAlwaysTicking() { return true; }

    boolean leaving(Entity other) {
        return flightTicks() < 12 && (other.getUUID().equals(launcher) || controlledBy(other));
    }

    @Override boolean available(ServerPlayer player) {
        return super.available(player) && distanceToSqr(player) <= RANGE * RANGE;
    }

    @Override public ItemStack getPickResult() { return new ItemStack(KvnMod.HORNET.get()); }

    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        if (!player.getItemInHand(hand).isEmpty() || !onGround()) return InteractionResult.PASS;
        return super.interact(player,hand);
    }

    @Override void connect(ServerPlayer player) {
        int setting = entityData.get(LOCK).isPresent() ? power() : 65;
        super.connect(player);
        throttle = 0;
        if (!damaged()) entityData.set(POWER, setting);
    }

    @Override protected void disconnect() {
        throttle = 0;
        // Closing the laptop before release leaves the aircraft on its cradle.
        if (flightTicks() <= 0 && launcher != null && ((ServerLevel)level()).getEntity(launcher) instanceof Launcher frame
                && !frame.loaded() && distanceToSqr(frame) < 9) {
            frame.returnToFrame();
            discard();
            return;
        }
        // A selected point is flown on the server even after the video link closes.
        if (damaged() || entityData.get(LOCK).isEmpty()) super.disconnect();
    }

    @Override void steer(ServerPlayer player, int power, int yaw, float pitch, float roll) {
        if (!controlledBy(player)) return;
        lastInput = tickCount;
        throttle = Integer.signum(power);
    }

    public Vec3 lens(float partial) {
        return getPosition(partial).add(0, PIVOT, 0)
                .add(OrientedBox.rotate(orientation(partial), new Vec3(0, 0.23/16, 20.86/16)));
    }

    public Vec3 waypoint() {
        return entityData.get(LOCK).map(pos -> Vec3.atLowerCornerOf(pos).add(
                new Vec3(entityData.get(OFFSET)))).orElse(null);
    }

    // Only steer toward a point. Never query blocks or load chunks at a packet coordinate.
    void designate(ServerPlayer player, Vec3 point) {
        if (!controlledBy(player) || !available(player) || damaged()) return;
        Vec3 delta = point.subtract(position().add(0, PIVOT, 0));
        if (!Double.isFinite(delta.lengthSqr()) || delta.lengthSqr() > (RANGE + 16.0) * (RANGE + 16.0)
                || delta.dot(getLookAngle()) <= 0) return;
        setWaypoint(point);
    }

    private void setWaypoint(Vec3 point) {
        // Packed BlockPos only reserves 12 bits for Y. A ray through the sky
        // can extend far beyond build height, so keep its full Y in the offset.
        BlockPos block = BlockPos.containing(point.x, 0, point.z);
        entityData.set(OFFSET, point.subtract(Vec3.atLowerCornerOf(block)).toVector3f());
        entityData.set(LOCK, Optional.of(block));
    }

    private void updateRotation() {
        entityData.set(ROTATION, new Quaternionf().rotationY(-getYRot() * Mth.DEG_TO_RAD)
                .rotateX(getXRot() * Mth.DEG_TO_RAD).rotateZ(bank * Mth.DEG_TO_RAD));
    }

    private static float slew(float current, float error, float limit) {
        // Ease in on a new click and ease out as the heading converges.
        float desired = Mth.clamp(error * 0.11f, -limit, limit);
        return Mth.approach(current, desired, 0.09f);
    }

    private double guide(double cruise) {
        Vec3 point = waypoint();
        float yawError = 0;
        float pitch = 0;
        if (point != null) {
            Vec3 delta = point.subtract(position().add(0, PIVOT, 0));
            if (delta.lengthSqr() < 0.25 || delta.dot(getLookAngle()) <= 0) {
                entityData.set(LOCK, Optional.empty());
            } else {
                float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
                yawError = Mth.wrapDegrees(yaw - getYRot());
                pitch = (float) Math.toDegrees(Math.atan2(-delta.y, delta.horizontalDistance()));
                // Allow time to turn toward a nearby point without changing the throttle setting.
                double ticks = Math.max(Math.abs(yawError) / MAX_TURN, Math.abs(pitch-getXRot()) / MAX_PITCH_RATE);
                if (ticks > 1) cruise = Math.min(cruise, Math.max(GLIDE_SPEED, delta.length() / (2 * ticks)));
            }
        }
        // With the motor off, retain lateral steering but settle into a shallow descent.
        if (power() == 0) pitch = GLIDE_PITCH;
        turnRate = slew(turnRate, yawError, MAX_TURN);
        pitchRate = slew(pitchRate, pitch - getXRot(), point == null ? 0.65f : MAX_PITCH_RATE);
        setYRot(getYRot() + turnRate);
        setXRot(Mth.clamp(getXRot() + pitchRate, -89, 89));
        bank = Mth.lerp(0.10f, bank, turnRate * 12);
        return cruise;
    }

    @Override public void tick() {
        super.tick();
        // A banking wing or a diving nose can extend above/below the nominal
        // entity dimensions. Include it in projectile and frustum queries.
        if (!isRemoved()) setBoundingBox(new Airframe.Target(this,new Airframe(this,1).bounds()));
    }

    @Override protected Vec3 flightVelocity(Vec3 velocity, boolean connected) {
        if (connected) {
            if (tickCount - lastInput > 5) throttle = 0;
            entityData.set(POWER, Mth.clamp(power() + 2 * throttle, 0, 100));
        } else {
            if (entityData.get(LOCK).isPresent() && !ownerAvailable()) entityData.set(LOCK, Optional.empty());
            if (entityData.get(LOCK).isEmpty()) entityData.set(POWER, 0);
        }
        long age = flightTicks();
        if (age < 0) return Vec3.ZERO;
        if (age == 0) level().playSound(null, blockPosition(), SoundEvents.FIREWORK_ROCKET_LAUNCH,
                SoundSource.NEUTRAL, 1, 0.65f);
        double desired = 1.05;
        double response = 0.17;
        if (age >= 7) {
            double cruise = GLIDE_SPEED + power() * 0.0185;
            desired = guide(cruise);
            if (power() == 0) response = 0.055;
            else if (desired < cruise) response = 0.14;
        }
        if (getY() > level().getMaxBuildHeight() - 3 && getXRot() < 0) {
            setXRot(0);
            pitchRate = 0;
        }
        updateRotation();
        double speed = Mth.lerp(response, velocity.length(), desired);
        return getLookAngle().scale(speed);
    }

    @Override protected Vec3 spinOut(Vec3 velocity) {
        entityData.set(LOCK, Optional.empty());
        if (onGround()) return Vec3.ZERO;
        Vec3 next = velocity.multiply(0.975, 0.97, 0.975).add(0, -0.045, 0);
        setXRot((float) Math.toDegrees(Math.atan2(-next.y, next.horizontalDistance())));
        bank *= 0.9f;
        updateRotation();
        return next;
    }

    @Override protected void afterMove(Airframe hull, Vec3 travel, Vec3 velocity) {
        if (horizontalCollision || verticalCollision || hull.hitsEntity(this, travel)) {
            detonate((ServerLevel) level(), 0, position().add(0,PIVOT,0), null);
        }
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putLong("Start", entityData.get(START));
        if (launcher != null) tag.putUUID("Launcher", launcher);
        Vec3 point = waypoint();
        if (point != null && !damaged()) {
            tag.putDouble("PointX", point.x);
            tag.putDouble("PointY", point.y);
            tag.putDouble("PointZ", point.z);
            tag.putInt("Throttle", power());
        }
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        entityData.set(START, tag.getLong("Start"));
        if (tag.hasUUID("Launcher")) launcher = tag.getUUID("Launcher");
        if (tag.contains("PointX") && !damaged()) {
            setWaypoint(new Vec3(tag.getDouble("PointX"), tag.getDouble("PointY"), tag.getDouble("PointZ")));
            entityData.set(POWER, Mth.clamp(tag.getInt("Throttle"),0,100));
        }
        if (!netted()) updateRotation();
    }
}
