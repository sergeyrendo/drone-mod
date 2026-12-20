package dev.kvn;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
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
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

public final class Mavic extends Drone {
    public static final int RANGE = 5000;
    private static final EntityDataAccessor<Integer> LOAD = SynchedEntityData.defineId(Mavic.class, EntityDataSerializers.INT);
    final Drum drum = new Drum();
    private boolean hovering;
    private int forward, right, lift, nextDrop;
    private float targetYaw, targetPitch, cameraYaw;
    private boolean cameraReady;

    public Mavic(EntityType<? extends Mavic> type, Level level) {
        super(type, level);
        drum.addListener(container -> entityData.set(LOAD, drum.layout()));
    }

    @Override
    boolean available(ServerPlayer player) {
        return super.available(player) && distanceToSqr(player) <= RANGE * RANGE;
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(LOAD, -1); // -1 without drum, 0 with empty drum
    }

    public int load() {
        return Drum.count(layout());
    }

    public int layout() {
        return entityData.get(LOAD);
    }

    public double bodyOffset() {
        return layout() >= 0 ? 8.18 / 40 : 0;
    }

    @Override
    public EntityDimensions getDimensions(Pose pose) {
        return EntityDimensions.fixed(0.71f, 0.26f + (float) bodyOffset());
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (LOAD.equals(key) && getBbHeight() != getDimensions(getPose()).height) {
            // The drum expands the hitbox upward. Do not let vanilla recenter a hovering craft.
            Vec3 base = position();
            refreshDimensions();
            setPos(base);
        }
    }

    void loadItem(ItemStack item) {
        if (item.is(KvnMod.MAVIC_PROMO.get())) {
            drum.read(item.hasTag() ? item.getTag() : new CompoundTag());
        }
    }

    @Override
    public ItemStack getPickResult() {
        if (load() < 0) return new ItemStack(KvnMod.MAVIC.get());
        ItemStack stack = new ItemStack(KvnMod.MAVIC_PROMO.get());
        if (level().isClientSide) {
            stack.getOrCreateTag().putInt("Layout", layout());
            stack.getOrCreateTag().putInt("Load", load());
        } else drum.write(stack.getOrCreateTag());
        return stack;
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        ItemStack item = player.getItemInHand(hand);
        boolean insert = Drum.type(item) != 0;
        if (!insert && !item.isEmpty()) return super.interact(player, hand);
        var hit = Airframe.pick(player, 1);
        if (hit == null || hit.drone() != this) return InteractionResult.PASS;
        if (!canService(player) || player.isSpectator()) return InteractionResult.FAIL;
        int slot = switch (hit.box().part) {
            case SOCKET, POD -> hit.box().index;
            default -> -1;
        };
        if (layout() < 0 && (insert || player.isShiftKeyDown())) {
            // A plain Mavic has no holes to aim at until the rack is attached.
            if (!level().noCollision(this, getBoundingBox().expandTowards(0,0.205,0))) return InteractionResult.FAIL;
            if (!level().isClientSide) {
                entityData.set(LOAD, 0);
                player.displayClientMessage(Component.translatable("kvn.drum.attached"), true);
            }
        } else if (slot >= 0) {
            boolean occupied = Drum.slotType(layout(),slot) != 0;
            if (insert == occupied) {
                if (!level().isClientSide) player.displayClientMessage(Component.translatable(
                        occupied ? "kvn.drum.occupied" : "kvn.drum.empty", slot+1), true);
                return InteractionResult.sidedSuccess(level().isClientSide);
            }
            if (!level().isClientSide) {
                if (insert) {
                    drum.setItem(slot,item.copyWithCount(1));
                    if (!player.getAbilities().instabuild) item.shrink(1);
                } else {
                    player.setItemInHand(hand,drum.removeItem(slot,1));
                }
                player.displayClientMessage(Component.translatable("kvn.mavic.load",load(),Drum.SIZE),true);
            }
        } else if (insert) {
            if (!level().isClientSide) player.displayClientMessage(Component.translatable("kvn.drum.aim"),true);
            return InteractionResult.sidedSuccess(level().isClientSide);
        } else if (player.isShiftKeyDown()) {
            if (!level().isClientSide) detach(player);
        } else return super.interact(player, hand);
        if (!level().isClientSide) level().playSound(null, blockPosition(), SoundEvents.IRON_TRAPDOOR_CLOSE,
                SoundSource.PLAYERS, 0.45f, 1.6f);
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    private void detach(Player player) {
        for (int i = 0; i < Drum.SIZE; i++) {
            if (!drum.getItem(i).isEmpty()) player.getInventory().placeItemBackInInventory(drum.removeItem(i, 1));
        }
        entityData.set(LOAD, -1);
    }

    @Override
    protected float rotorSpeed(float power) {
        return 2.85f * Mth.sqrt(power / 100f);
    }

    @Override
    protected void disconnect() {
        forward = right = lift = 0;
        if (damaged()) {
            hovering = false;
            return;
        }
        setDeltaMovement(Vec3.ZERO);
        hovering = level().noCollision(this, getBoundingBox().move(0, -0.01, 0));
        entityData.set(POWER, hovering ? 48 : 0);
    }

    @Override
    void connect(ServerPlayer player) {
        super.connect(player);
        hovering = false;
        forward = right = lift = 0;
        if (!cameraReady) {
            setXRot(20);
            look(0, 0);
        }
    }

    void input(ServerPlayer player, FlightControl.Keys keys) {
        if (!controlledBy(player) || !Float.isFinite(keys.pitch()) || !Float.isFinite(keys.roll())) return;
        lastInput = tickCount;
        if (damaged()) return;
        forward = Integer.signum(keys.power());
        right = Integer.signum(keys.yaw());
        lift = Integer.signum(keys.lift());
        look(keys.pitch(), keys.roll());
        if (keys.drop() && tickCount >= nextDrop && load() > 0) {
            int slot = 0;
            while (slot < Drum.SIZE && drum.getItem(slot).isEmpty()) slot++;
            if (slot == Drum.SIZE) return;
            Grenade grenade = new Grenade(KvnMod.FALLING_GRENADE.get(), level());
            grenade.setOwner(player);
            grenade.setItem(drum.getItem(slot).copy());
            grenade.release(this, entityData.get(ROTATION));
            if (level().addFreshEntity(grenade)) {
                drum.removeItem(slot, 1);
                nextDrop = tickCount + 5;
                level().playSound(null, blockPosition(), SoundEvents.DISPENSER_DISPENSE, SoundSource.PLAYERS, 0.6f, 1.4f);
            }
        }
    }

    void look(float pitch, float yaw) {
        if (!Float.isFinite(pitch) || !Float.isFinite(yaw)) return;
        if (!cameraReady) {
            targetYaw = cameraYaw = getYRot();
            targetPitch = getXRot();
            cameraReady = true;
        }
        targetYaw = Mth.wrapDegrees(targetYaw + Mth.clamp(yaw, -90, 90));
        targetPitch = Mth.clamp(targetPitch - pitch, -30, 90);
    }

    private void updateCamera(boolean powered) {
        if (!cameraReady) return;
        // The gimbal leads the airframe. During a stationary preview only the mount turns.
        if (powered) setYRot(Mth.rotLerp(0.21f, getYRot(), targetYaw));
        float pan = Mth.clamp(Mth.wrapDegrees(targetYaw - getYRot()), -45, 45);
        if (!powered) targetYaw = getYRot() + pan;
        cameraYaw = Mth.rotLerp(0.50f, cameraYaw, getYRot() + pan);
        setXRot(Mth.lerp(0.45f, getXRot(), targetPitch));
        entityData.set(ROTATION, new Quaternionf().rotationY(-cameraYaw * Mth.DEG_TO_RAD)
                .rotateX(getXRot() * Mth.DEG_TO_RAD));
    }

    @Override
    protected Vec3 flightVelocity(Vec3 velocity, boolean powered) {
        updateCamera(powered);
        if (!powered && hovering) return Vec3.ZERO;
        if (!powered) return velocity.multiply(0.8, 1, 0.8).add(0, -0.045, 0).scale(0.91);
        if (tickCount - lastInput > 5) forward = right = lift = 0;
        Vec3 horizontal = new Vec3(-right, 0, forward).normalize().scale(load() > 0 ? 0.38 : 0.46)
                .yRot(-cameraYaw * Mth.DEG_TO_RAD);
        Vec3 desired = horizontal.add(0, 0.24 * lift, 0);
        entityData.set(POWER, 48 + lift * 14 + (horizontal.lengthSqr() > 0 ? 8 : 0));
        Vec3 next = velocity.lerp(desired, 0.24);
        return next.lengthSqr() < 1e-6 ? Vec3.ZERO : next;
    }

    @Override
    protected void afterMove(Airframe hull, Vec3 travel, Vec3 velocity) {
        // The camera platform can land and take off again.
        if (verticalCollision) setDeltaMovement(getDeltaMovement().multiply(1, 0, 1));
    }

    @Override
    protected void detonate(ServerLevel server, int slot, Vec3 point, Entity attacker) {
        ItemStack round = drum.getItem(slot);
        if (round.isEmpty()) return;
        FlightControl.crashed(server, this);
        discard();
        Grenade grenade = new Grenade(KvnMod.FALLING_GRENADE.get(), server);
        grenade.setItem(round);
        grenade.setOwner(attacker);
        grenade.setPos(point);
        grenade.detonate(server, point);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("Load") && tag.getInt("Load") >= 0) drum.read(tag);
        hovering = !damaged() && tag.getBoolean("Hovering");
        if (hovering) entityData.set(POWER, 48);
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (load() >= 0) drum.write(tag);
        tag.putBoolean("Hovering", !damaged() && (hovering || power() > 0 && !onGround()));
    }
}
