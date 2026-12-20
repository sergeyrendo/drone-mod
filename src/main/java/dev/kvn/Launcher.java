package dev.kvn;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;

import java.util.UUID;

/** A reusable frame. The loaded item becomes a flight entity only when the pilot starts it. */
public final class Launcher extends Entity {
    public static final float PITCH = -14.84f;
    // The two pads of Launcher-Frame-16x are at y=31.9 and 28.2, z=6.2 and 20.1.
    public static final Vec3 MOUNT = new Vec3(0, 31.88 / 16, -13.1 / 16);
    private static final EntityDataAccessor<Boolean> LOADED =
            SynchedEntityData.defineId(Launcher.class, EntityDataSerializers.BOOLEAN);
    private UUID owner;
    private long busyUntil;

    public Launcher(EntityType<? extends Launcher> type, Level level) {
        super(type, level);
    }

    public static final class Item extends net.minecraft.world.item.Item {
        Item() { super(new Properties().stacksTo(1)); }

        @Override public InteractionResult useOn(UseOnContext context) {
            var player = context.getPlayer();
            var level = context.getLevel();
            var pos = context.getClickedPos().above();
            if (player == null || context.getClickedFace() != Direction.UP || !level.mayInteract(player, pos)
                    || !player.mayUseItemAt(pos, Direction.UP, context.getItemInHand())) return InteractionResult.FAIL;
            if (level.isClientSide) return InteractionResult.SUCCESS;
            Launcher frame = KvnMod.LAUNCHER_ENTITY.get().create(level);
            if (frame == null) return InteractionResult.FAIL;
            frame.owner = player.getUUID();
            frame.setYRot(player.getDirection().toYRot());
            frame.setPos(pos.getX() + 0.5, context.getClickLocation().y, pos.getZ() + 0.5);
            AABB area = frame.getBoundingBox();
            if (area.maxY >= level.getMaxBuildHeight() || !level.getWorldBorder().isWithinBounds(area)
                    || !level.noCollision(area) || !level.getEntitiesOfClass(Launcher.class, area).isEmpty()) {
                player.displayClientMessage(Component.translatable("kvn.hornet.space"), true);
                return InteractionResult.FAIL;
            }
            if (!level.addFreshEntity(frame)) return InteractionResult.FAIL;
            if (!player.getAbilities().instabuild) context.getItemInHand().shrink(1);
            frame.click();
            return InteractionResult.CONSUME;
        }
    }

    @Override protected AABB makeBoundingBox() {
        boolean eastWest = getDirection().getAxis() == Direction.Axis.X;
        double x = eastWest ? 2.64 : 0.68, z = eastWest ? 0.68 : 2.64;
        return new AABB(getX()-x,getY(),getZ()-z,getX()+x,getY()+2.3,getZ()+z);
    }

    @Override public void setYRot(float yaw) {
        super.setYRot(yaw);
        setBoundingBox(makeBoundingBox());
    }

    @Override public boolean isPickable() { return true; }
    @Override public ItemStack getPickResult() { return new ItemStack(KvnMod.LAUNCHER.get()); }
    public boolean loaded() { return entityData.get(LOADED); }

    private boolean accessible(Player player) {
        return !isRemoved() && !player.isSpectator() && player.mayBuild() && level().mayInteract(player, blockPosition())
                && (owner == null || owner.equals(player.getUUID()) || player.isCreative())
                && level().getGameTime() >= busyUntil;
    }

    private void click() {
        level().playSound(null, blockPosition(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.6f, 1.15f);
    }

    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND || (!held.isEmpty() && !held.is(KvnMod.HORNET.get()))) {
            return InteractionResult.PASS;
        }
        if (level().isClientSide) return InteractionResult.SUCCESS;
        if (!accessible(player)) return InteractionResult.FAIL;
        if (held.isEmpty()) {
            player.setItemInHand(hand, loaded() ? new ItemStack(KvnMod.HORNET.get()) : getPickResult());
            if (loaded()) entityData.set(LOADED, false);
            else discard();
        } else if (!loaded()) {
            entityData.set(LOADED, true);
            if (!player.getAbilities().instabuild) held.shrink(1);
            player.displayClientMessage(Component.translatable("kvn.hornet.ready"), true);
        } else return InteractionResult.FAIL;
        click();
        return InteractionResult.CONSUME;
    }

    void returnToFrame() {
        busyUntil = 0;
        entityData.set(LOADED, true);
        click();
    }

    static Launcher pick(ServerPlayer player, Vec3 end) {
        Vec3 start = player.getEyePosition();
        Launcher best = null;
        double distance = start.distanceToSqr(end);
        for (var frame : player.level().getEntitiesOfClass(Launcher.class, new AABB(start,end).inflate(0.1))) {
            var box = frame.getBoundingBox();
            var point = box.contains(start) ? start : box.clip(start,end).orElse(null);
            if (point != null && start.distanceToSqr(point) <= distance) {
                best = frame;
                distance = start.distanceToSqr(point);
            }
        }
        return best;
    }

    boolean readyFor(ServerPlayer player) {
        return loaded() && accessible(player) && (owner == null || owner.equals(player.getUUID()));
    }

    void launch(ServerPlayer player, ItemStack laptop) {
        if (!accessible(player) || !loaded()) {
            player.displayClientMessage(Component.translatable("kvn.hornet.unavailable"), true);
            return;
        }
        Hornet craft = KvnMod.HORNET_ENTITY.get().create(level());
        if (craft == null) return;
        craft.mount(player, this);
        var bounds = new Airframe(craft, 1).bounds();
        if (!level().noCollision(bounds) || !level().getWorldBorder().isWithinBounds(bounds)
                || bounds.maxY >= level().getMaxBuildHeight() || !level().getEntitiesOfClass(Drone.class, bounds).isEmpty()) {
            player.displayClientMessage(Component.translatable("kvn.hornet.space"), true);
            return;
        }
        if (!level().addFreshEntity(craft)) return;
        entityData.set(LOADED, false);
        busyUntil = level().getGameTime() + Hornet.START_TICKS + 8;
        laptop.getOrCreateTag().putUUID("Drone", craft.getUUID());
        FlightControl.activate(player, laptop, craft);
        click();
    }

    @Override protected void defineSynchedData() { entityData.define(LOADED, false); }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putBoolean("Loaded", loaded());
        if (owner != null) tag.putUUID("Owner", owner);
        tag.putLong("BusyUntil", busyUntil);
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        entityData.set(LOADED, tag.getBoolean("Loaded"));
        if (tag.hasUUID("Owner")) owner = tag.getUUID("Owner");
        busyUntil = tag.getLong("BusyUntil");
        setBoundingBox(makeBoundingBox());
    }

    @Override public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
