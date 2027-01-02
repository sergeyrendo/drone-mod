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
    private static final EntityDataAccessor<Quaternionf> CAMERA = SynchedEntityData.defineId(Mavic.class, EntityDataSerializers.QUATERNION);
    private Quaternionf previousCamera = new Quaternionf(), currentCamera = new Quaternionf();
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
        builder.define(CAMERA, new Quaternionf());
    }

    @Override protected boolean lostControl() {
        return netted() || tangled() || Integer.bitCount(brokenRotors()) > 1;
    }

    public Quaternionf cameraOrientation(float partial) {
        return level().isClientSide ? new Quaternionf(previousCamera).slerp(currentCamera, partial)
                : new Quaternionf(entityData.get(CAMERA));
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide) {
            previousCamera = currentCamera;
            currentCamera = entityData.get(CAMERA);
        }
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

    @Override void hang(Vec3 base, float yaw) {
        super.hang(base, yaw);
        entityData.set(CAMERA, new Quaternionf(entityData.get(ROTATION)));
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
            if (grenade.release(this, slot) && level().addFreshEntity(grenade)) {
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
        targetPitch = Mth.clamp(targetPitch - pitch, -35, 90);
    }

    @Override protected void command(double[] input, boolean powered, FlightControl.Keys keys) {
        if (!powered || tickCount - lastInput > 5) forward = right = lift = 0;
        input[3] = powered || hovering ? 1 : 0;
        if (!powered) input[2] = 4;
        input[16] += forward;
        input[18] += right;
        input[19] = keys != null && keys.analog() ? keys.throttleStick() : lift;
        if (!cameraReady) look(0, 0);
        if (!powered && !hovering) targetYaw = getYRot() + Mth.clamp(Mth.wrapDegrees(targetYaw - getYRot()), -27, 27);
        input[23] = targetYaw;
    }

    @Override protected void afterFlight(double[] state) {
        if (lostControl() || flight.battery <= 0) hovering = false;
        targetYaw = (float) state[60];
        cameraYaw += Mth.clamp(Mth.wrapDegrees(targetYaw - cameraYaw), -9, 9);
        cameraYaw = getYRot() + Mth.clamp(Mth.wrapDegrees(cameraYaw - getYRot()), -27, 27);
        setXRot(getXRot() + Mth.clamp(targetPitch - getXRot(), -5, 5));
        entityData.set(CAMERA, flight.battery <= 0 ? new Quaternionf(entityData.get(ROTATION))
                : MavicCamera.stabilize(entityData.get(ROTATION), cameraYaw, getXRot()));
    }

    @Override protected void afterMove(Airframe hull, Vec3 travel, Vec3 velocity) {
        // A landing uses the Rust contact impulse and does not detonate the cargo.
        // Shot down, the craft falls on its grenades.
        if (!crashed() || spent() || load() <= 0) return;
        int slot = 0;
        while (drum.getItem(slot).isEmpty()) slot++;
        detonate((ServerLevel)level(), slot, position().add(0, .2, 0), null);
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
        hovering = !lostControl() && tag.getBoolean("Hovering");
        if (hovering) entityData.set(POWER, 48);
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (load() >= 0) drum.write(tag, registryAccess());
        tag.putBoolean("Hovering", !lostControl() && (hovering || power() > 0 && !onGround()));
    }
}
