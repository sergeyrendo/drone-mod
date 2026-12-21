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
    private static final EntityDataAccessor<Integer> LEAN = SynchedEntityData.defineId(Mavic.class, EntityDataSerializers.INT);
    private static final int LEAN_TICKS = 80;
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
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(LOAD, -1); // -1 without drum, 0 with empty drum
        builder.define(LEAN, 0);
    }

    @Override protected boolean lostControl() {
        return netted() || tangled() || Integer.bitCount(brokenRotors()) > 1;
    }

    // Local X/Z point towards the failed motor. The camera can pan independently.
    Vec3 lean() {
        int ticks = entityData.get(LEAN);
        if (ticks == 0 || brokenRotors() == 0 || lostControl()) return Vec3.ZERO;
        var rotor = Airframe.rotor(this, Integer.numberOfTrailingZeros(brokenRotors()));
        return new Vec3(rotor.x(), 0, rotor.z()).normalize().scale((double) ticks / LEAN_TICKS);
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
        if (LOAD.equals(key) && getBbHeight() != getDimensions(getPose()).height()) {
            // The drum expands the hitbox upward. Do not let vanilla recenter a hovering craft.
            Vec3 base = position();
            refreshDimensions();
            setPos(base);
        }
    }

    void loadItem(ItemStack item) {
        if (item.is(KvnMod.MAVIC_PROMO.get())) {
            drum.read(StackData.read(item), registryAccess());
        }
    }

    @Override
    public ItemStack getPickResult() {
        if (load() < 0) return new ItemStack(KvnMod.MAVIC.get());
        ItemStack stack = new ItemStack(KvnMod.MAVIC_PROMO.get());
        StackData.update(stack, tag -> {
            if (level().isClientSide) {
                tag.putInt("Layout", layout());
                tag.putInt("Load", load());
            } else drum.write(tag, registryAccess());
        });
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
    protected void disconnect() {
        forward = right = lift = 0;
        if (lostControl()) {
            hovering = false;
            return;
        }
        if (!damaged()) setDeltaMovement(Vec3.ZERO);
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
        if (lostControl()) return;
        forward = Integer.signum(keys.power());
        right = Integer.signum(keys.yaw());
        lift = Integer.signum(keys.lift());
        look(keys.pitch(), keys.roll());
        if (!damaged() && keys.drop() && tickCount >= nextDrop && load() > 0) {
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

    @Override
    protected Vec3 flightVelocity(Vec3 velocity, boolean powered) {
        if (powered && tickCount - lastInput > 5) forward = right = lift = 0;
        if (brokenRotors() != 0) {
            boolean resting = onGround() && lift <= 0;
            entityData.set(LEAN, Mth.clamp(entityData.get(LEAN) + (resting ? -4 : 1), 0, LEAN_TICKS));
            if (resting && !powered) {
                hovering = false;
                entityData.set(POWER, 0);
            }
        }
        Vec3 lean = lean();
        var step = new double[8];
        FlightPhysics.mavic(new double[]{
                velocity.x, velocity.y, velocity.z, forward, right, lift, load() > 0 ? 1 : 0,
                powered ? 1 : 0, hovering ? 1 : 0, cameraReady ? 1 : 0,
                getYRot(), getXRot(), targetYaw, targetPitch, cameraYaw, lean.x, lean.z
        }, step);
        if (cameraReady) {
            setYRot((float) step[3]);
            setXRot((float) step[4]);
            targetYaw = (float) step[5];
            cameraYaw = (float) step[6];
            var camera = new Quaternionf().rotationY(-getYRot() * Mth.DEG_TO_RAD);
            // The gimbal compensates most of the bank but the pilot still sees a slight tilt.
            if (lean != Vec3.ZERO) MavicCamera.tilt(camera, lean, 5);
            entityData.set(ROTATION, camera.rotateY((getYRot() - cameraYaw) * Mth.DEG_TO_RAD)
                    .rotateX(getXRot() * Mth.DEG_TO_RAD));
        }
        if (powered) entityData.set(POWER, (int) step[7]);
        return FlightPhysics.velocity(step);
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
        if (tag.contains("Load") && tag.getInt("Load") >= 0) drum.read(tag, registryAccess());
        entityData.set(LEAN, Mth.clamp(tag.getInt("MavicLean"), 0, LEAN_TICKS));
        hovering = !lostControl() && tag.getBoolean("Hovering");
        if (hovering) entityData.set(POWER, 48);
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (load() >= 0) drum.write(tag, registryAccess());
        if (entityData.get(LEAN) > 0) tag.putInt("MavicLean", entityData.get(LEAN));
        tag.putBoolean("Hovering", !lostControl() && (hovering || power() > 0 && !onGround()));
    }
}
