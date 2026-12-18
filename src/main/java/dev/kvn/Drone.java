package dev.kvn;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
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

import java.util.UUID;

public final class Drone extends Entity {
    private static final int RANGE = 64;
    private static final double CRASH_SPEED = 0.50; // blocks per tick
    private UUID owner;
    private ServerPlayer pilot;
    private Vec3 input = Vec3.ZERO;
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
        input = Vec3.ZERO;
        lastInput = tickCount;
    }

    void steer(ServerPlayer player, int forward, int left, int lift, float yaw, float pitch) {
        if (pilot != player || !Float.isFinite(yaw) || !Float.isFinite(pitch)) return;
        setRot(Mth.wrapDegrees(yaw), Mth.clamp(pitch, -55, 75));
        input = new Vec3(Integer.signum(left), Integer.signum(lift), Integer.signum(forward));
        lastInput = tickCount;
    }

    public boolean atCrashSpeed() {
        return getDeltaMovement().horizontalDistanceSqr() >= CRASH_SPEED * CRASH_SPEED;
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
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
                || !available(pilot) || !FlightControl.linked(pilot.getMainHandItem(), this))) {
            pilot = null;
        }
        Vec3 velocity = getDeltaMovement();
        if (pilot != null) {
            if (tickCount - lastInput > 6) input = Vec3.ZERO;
            Vec3 horizontal = new Vec3(input.x, 0, input.z).normalize().scale(0.55)
                    .yRot(-getYRot() * Mth.DEG_TO_RAD);
            Vec3 desired = horizontal.add(0, input.y * 0.32, 0);
            velocity = velocity.lerp(desired, 0.32);
            if (position().add(velocity).distanceToSqr(pilot.position()) > (RANGE - 1) * (RANGE - 1)
                    && velocity.dot(position().subtract(pilot.position())) > 0) velocity = Vec3.ZERO;
        } else {
            velocity = new Vec3(velocity.x * 0.75, Math.max(-0.25, velocity.y - 0.04), velocity.z * 0.75);
        }
        if (getY() + velocity.y > level().getMaxBuildHeight() - 1) {
            velocity = velocity.with(Direction.Axis.Y, Math.min(0, velocity.y));
        }
        if (!level().hasChunkAt(blockPosition().offset(Mth.floor(velocity.x * 3), 0, Mth.floor(velocity.z * 3)))) {
            velocity = Vec3.ZERO;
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
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!level().isClientSide && pilot == null && (owner == null || owner.equals(player.getUUID()))) {
            player.setItemInHand(hand, new ItemStack(KvnMod.DRONE_ITEM.get()));
            discard();
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    protected void defineSynchedData() {}

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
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
