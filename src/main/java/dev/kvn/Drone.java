package dev.kvn;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.UUID;

public final class Drone extends Entity {
    private static final int RANGE = 64;
    private static final double CRASH_SPEED = 0.50; // blocks per tick
    private UUID owner;
    private ServerPlayer pilot;
    public static final float SCALE = 2f / 3f;
    private static final EntityDataAccessor<Quaternionf> ROTATION =
            SynchedEntityData.defineId(Drone.class, EntityDataSerializers.QUATERNION);
    private static final EntityDataAccessor<Integer> POWER =
            SynchedEntityData.defineId(Drone.class, EntityDataSerializers.INT);
    private Quaternionf previous = new Quaternionf(), current = new Quaternionf();
    private int powerChange, turn;
    private float pitchDelta, rollDelta;
    private float yawRate, motorPower;
    private int lastInput;
    private Vec3 target;
    private float lastYaw, lastPitch;
    private int steps;

    public Drone(EntityType<? extends Drone> type, Level level) {
        super(type, level);
    }

    void place(Player player, Vec3 base) {
        owner = player.getUUID();
        moveTo(base.x, base.y, base.z, player.getYRot(), 12);
        levelFrame();
    }

    @Override
    public ItemStack getPickResult() {
        return new ItemStack(KvnMod.DRONE_ITEM.get());
    }

    boolean available(ServerPlayer player) {
        return (owner == null || owner.equals(player.getUUID())) && distanceToSqr(player) <= RANGE * RANGE;
    }

    boolean controlledBy(Entity player) {
        return pilot == player;
    }

    void connect(ServerPlayer player) {
        owner = player.getUUID();
        pilot = player;
        resetInput();
        entityData.set(POWER, 50);
        motorPower = 50;
        lastInput = tickCount;
    }

    void steer(ServerPlayer player, int power, int yaw, float pitch, float roll) {
        if (pilot != player || !Float.isFinite(roll) || !Float.isFinite(pitch)) return;
        powerChange = Integer.signum(power);
        turn = Integer.signum(yaw);
        pitchDelta += pitch;
        rollDelta += roll;
        lastInput = tickCount;
    }

    private void resetInput() {
        powerChange = turn = 0;
        yawRate = 0;
        pitchDelta = rollDelta = 0;
    }

    private void levelFrame() {
        entityData.set(ROTATION, new Quaternionf().rotationY(-getYRot() * Mth.DEG_TO_RAD));
    }

    public Quaternionf orientation(float partial) {
        return new Quaternionf(previous).slerp(current, partial);
    }

    public int power() {
        return entityData.get(POWER);
    }

    public float noseAngle() {
        float vertical = current.transform(new Vector3f(0, 0, 1)).y;
        return (float) Math.toDegrees(Math.asin(Mth.clamp(-vertical, -1f, 1f)));
    }

    private Vec3 fly(Vec3 velocity) {
        if (tickCount - lastInput > 6) resetInput();
        entityData.set(POWER, Mth.clamp(power() + 2 * powerChange, 0, 100));
        motorPower += (power() - motorPower) * 0.4f;
        yawRate += (turn * 4f - yawRate) * 0.35f;
        float heading = yawRate;
        // Consume part of the pending mouse movement each tick, preserving total travel.
        float pitchStep = Mth.clamp(pitchDelta * 0.45f, -24f, 24f);
        float rollStep = Mth.clamp(rollDelta * 0.45f, -24f, 24f);
        setYRot(getYRot() + heading);
        // World heading, then body-local pitch and roll. Never decompose into Euler angles.
        Quaternionf rotation = new Quaternionf(entityData.get(ROTATION))
                .rotateLocalY(-heading * Mth.DEG_TO_RAD)
                .rotateX(pitchStep * Mth.DEG_TO_RAD)
                .rotateZ(rollStep * Mth.DEG_TO_RAD).normalize();
        pitchDelta -= pitchStep;
        rollDelta -= rollStep;
        entityData.set(ROTATION, rotation);
        Vector3f thrust = rotation.transform(new Vector3f(0, 1, 0));
        double gravity = 0.07;
        double force = gravity * motorPower / 50.0;
        return velocity.add(thrust.x * force, thrust.y * force - gravity, thrust.z * force).scale(0.91);
    }

    public boolean atCrashSpeed() {
        return getDeltaMovement().horizontalDistanceSqr() >= CRASH_SPEED * CRASH_SPEED;
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            previous = current;
            current = entityData.get(ROTATION);
            yRotO = getYRot() - Mth.wrapDegrees(getYRot() - lastYaw);
            xRotO = lastPitch;
            lastYaw = getYRot();
            lastPitch = getXRot();
            if (steps > 0) {
                float fraction = 1f / steps--;
                setPos(position().lerp(target, fraction));
            }
            return;
        }

        if (pilot != null && (!pilot.isAlive() || pilot.isRemoved() || pilot.level() != level()
                || !available(pilot) || tickCount - lastInput > 40 || !FlightControl.linked(pilot.getMainHandItem(), this))) {
            if (FlightControl.linked(pilot.getMainHandItem(), this)) {
                FlightControl.stop(pilot.getMainHandItem(), level());
                pilot.displayClientMessage(net.minecraft.network.chat.Component.translatable("kvn.link.lost"), true);
            }
            pilot = null;
            entityData.set(POWER, 0);
        }
        Vec3 velocity = getDeltaMovement();
        if (pilot != null) {
            velocity = fly(velocity);
        } else {
            if (onGround()) levelFrame();
            velocity = new Vec3(velocity.x * 0.75, Math.max(-0.25, velocity.y - 0.04), velocity.z * 0.75);
        }
        if (getY() + velocity.y > level().getMaxBuildHeight() - 1) {
            velocity = velocity.with(Direction.Axis.Y, Math.min(0, velocity.y));
        }
        if (!level().hasChunkAt(blockPosition().offset(Mth.floor(velocity.x * 3), 0, Mth.floor(velocity.z * 3)))) {
            velocity = new Vec3(0, velocity.y, 0);
        }
        setDeltaMovement(velocity);
        boolean fast = atCrashSpeed();
        Vec3 start = position();
        move(MoverType.SELF, velocity);
        if (fast && crashed(start, velocity)) {
            discard();
            level().explode(this, getX(), getY(0.5), getZ(), 2.0f, Level.ExplosionInteraction.NONE);
        }
    }

    private boolean crashed(Vec3 start, Vec3 velocity) {
        // move() zeroes blocked velocity components. Use the pre-impact speed normal to the wall.
        if (horizontalCollision) {
            Vec3 travelled = position().subtract(start);
            if (hardHit(velocity.x, travelled.x) || hardHit(velocity.z, travelled.z)) return true;
        }
        return !level().getEntities(this, getBoundingBox(),
                e -> e instanceof LivingEntity && e != pilot && e.isAlive() && !e.isSpectator()).isEmpty();
    }

    private static boolean hardHit(double speed, double travelled) {
        return Math.abs(speed) >= 0.35 && Math.abs(speed - travelled) > 1.0e-6;
    }

    @Override
    public void lerpTo(double x, double y, double z, float yaw, float pitch, int count, boolean teleport) {
        // Position-only packets reuse getYRot/getXRot. Keep the full network angles here
        // and interpolate only when rendering, or the next packet can cut a turn short.
        setRot(yaw, pitch);
        if (!teleport && steps > 0 && x == getX() && y == getY() && z == getZ()) return;
        target = new Vec3(x, y, z);
        steps = teleport ? 1 : Math.max(1, count);
    }

    @Override
    public boolean isPickable() {
        return true;
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (player.getItemInHand(hand).is(KvnMod.FPV_GOGGLES.get())) {
            if (player instanceof ServerPlayer serverPlayer) {
                FpvGoggles.pair(serverPlayer, player.getItemInHand(hand), this);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!level().isClientSide && pilot == null && (owner == null || owner.equals(player.getUUID()))) {
            player.setItemInHand(hand, new ItemStack(KvnMod.DRONE_ITEM.get()));
            discard();
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(ROTATION, new Quaternionf());
        entityData.define(POWER, 0);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        levelFrame();
        if (tag.hasUUID("Owner")) owner = tag.getUUID("Owner");
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        if (owner != null) tag.putUUID("Owner", owner);
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
