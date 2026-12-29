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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public final class Swift extends Drone {
    public static final int CLEAR_RANGE = 256, RANGE = 3000;
    private boolean rangeFall;
    static final double EMPTY_MASS = 1.20; // Flight-ready frame with X4, without payload.
    public static final double UNIT = 1.0 / 24;
    private static final double FEET = 1.2 * UNIT;
    public static final float NET_X = 0.76f, NET_Y = 0.26f, NET_Z = 0.78f;
    private static final EntityDataAccessor<ItemStack> BATTERY =
            SynchedEntityData.defineId(Swift.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<ItemStack> PAYLOAD =
            SynchedEntityData.defineId(Swift.class, EntityDataSerializers.ITEM_STACK);
    private static final float[] EMPTY_MOUNT = new float[5];

    // Positions relative to the frame group in the supplied Blockbench models.
    enum Shape {
        LONG(5.098f, -6.13f, 10.50f, 3.57f),
        COMPACT(5.027f, -5.81f, 5.42f, 3.46f),
        RIB(4.728f, -9.09f, 9.64f, 3.33f),
        TBG(5.050f, -6.74f, 6.41f, 3.50f),
        UMBER(5.098f, -6.13f, 8.75f, 3.53f);

        final float clearance, back, front, diameter;

        Shape(float clearance, float back, float front, float diameter) {
            this.clearance = clearance;
            this.back = back;
            this.front = front;
            this.diameter = diameter;
        }
    }

    public static final class Pod extends Item {
        public final Grenade.Kind kind;
        final double mass;
        final float[] mount;

        Pod(Grenade.Kind kind, double mass, Shape shape, float loopEnd) {
            super(new Properties().stacksTo(16));
            this.kind = kind;
            this.mass = mass;
            mount = new float[]{shape.clearance, shape.back, shape.front, shape.diameter, loopEnd};
        }
    }

    Swift(EntityType<? extends Swift> type, Level level) {
        super(type, level);
    }

    @Override public ItemStack getPickResult() { return new ItemStack(KvnMod.SWIFT.get()); }
    public ItemStack battery() { return entityData.get(BATTERY); }
    public ItemStack payload() { return entityData.get(PAYLOAD); }
    public boolean directionalPayload() {
        return payload().getItem() instanceof Pod pod && pod.kind.shaped();
    }
    @Override boolean signal() { return !battery().isEmpty() && flight.battery > 0; }

    private boolean inRange(ServerPlayer player) {
        return level() == player.level() && distanceToSqr(player) < RANGE * RANGE;
    }

    @Override boolean available(ServerPlayer player) {
        return !rangeFall && inRange(player) && super.available(player);
    }

    @Override boolean checkSignal(ServerPlayer player) {
        if (!rangeFall && inRange(player)) return super.checkSignal(player);
        player.displayClientMessage(Component.translatable("kvn.link.lost"), true);
        return false;
    }

    void linkLost(ServerPlayer player) {
        if (!onGround() && level() == player.level() && !inRange(player)) rangeFall = true;
    }

    @Override protected void afterMove(Airframe hull, Vec3 travel, Vec3 velocity) {
        // Loss of signal only cuts propulsion. Even a short fall must make
        // actual contact with the terrain before a fitted pod can go off.
        if (rangeFall && onGround()) {
            rangeFall = false;
            detonate((ServerLevel)level(), 0, position(), null);
            return;
        }
        super.afterMove(hull, travel, velocity);
    }

    @Override protected double flightMass() {
        return EMPTY_MASS + (payload().getItem() instanceof Pod pod ? pod.mass : 0);
    }

    float[] mount() {
        return payload().getItem() instanceof Pod pod ? pod.mount : EMPTY_MOUNT;
    }

    // Rest on the four motor feet when empty and on the straps when loaded.
    public double pivot() {
        return payload().isEmpty() ? FEET : mount()[0] * UNIT;
    }

    // Entity Y denotes the lowest part, which changes on fitting a pod.
    // On bricks the motor feet stay put while the pod occupies the gap.
    private boolean supportedByBricks() {
        var pos = blockPosition();
        var state = level().getBlockState(pos);
        if (!state.is(KvnMod.DRONE_STAND.get())) return false;
        double top = pos.getY() + state.getCollisionShape(level(), pos).max(net.minecraft.core.Direction.Axis.Y);
        return Math.abs(getY() + pivot() - FEET - top) < .005;
    }

    private void setEquipment(EntityDataAccessor<ItemStack> slot, ItemStack stack) {
        boolean supported = slot == PAYLOAD && supportedByBricks();
        double frameY = getY() + pivot();
        entityData.set(slot, stack);
        if (supported) setPos(getX(), frameY - pivot(), getZ());
    }

    // While holding a pod, allow a click in the empty mounting space under
    // the frame. This target never participates in damage or flight collisions.
    Airframe.Hit pickMount(Vec3 start, Vec3 end) {
        if (!payload().isEmpty() || !supportedByBricks()) return null;
        var socket = new OrientedBox(OrientedBox.Part.SOCKET, 0, position().add(0,-.075,0),
                new Vec3(.115,.085,.23), orientation(1));
        var hit = socket.pick(start, end);
        return hit == null ? null : new Airframe.Hit(this, socket, hit);
    }

    @Override protected void detonate(ServerLevel server, int slot, Vec3 point, Entity attacker) {
        if (isRemoved() || !(payload().getItem() instanceof Pod pod)) return;
        FlightControl.crashed(server, this);
        discard();
        GrenadeBurst.detonate(server, this, attacker, point, pod.kind);
    }

    boolean fits() {
        var hull = new Airframe(this, 1);
        if (!level().getWorldBorder().isWithinBounds(hull.bounds())
                || hull.bounds().maxY > level().getMaxBuildHeight()) return false;
        for (var shape : level().getBlockCollisions(this, hull.bounds().deflate(1e-6))) {
            for (var block : shape.toAabbs()) {
                // The motor feet can touch a brick even when the pod extends below it.
                var interior = block.deflate(1e-6);
                for (var box : hull.boxes()) if (box.intersects(interior)) return false;
            }
        }
        return true;
    }

    private ItemStack storedBattery() {
        ItemStack stack = battery().copy();
        if (!stack.isEmpty() && flight.battery < 1) StackData.update(stack, tag -> tag.putDouble("Charge", flight.battery));
        return stack;
    }

    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        boolean battery = held.is(KvnMod.SWIFT_BATTERY.get());
        if (!held.isEmpty() && !battery && !(held.getItem() instanceof Pod)) return super.interact(player, hand);
        var hit = Airframe.pick(player, 1);
        if (hit == null || hit.drone() != this) return InteractionResult.PASS;
        if (player.isSpectator() || !canService(player)) return InteractionResult.FAIL;
        if (level().isClientSide) return InteractionResult.SUCCESS;

        if (held.isEmpty()) {
            if (player.isShiftKeyDown() && (!payload().isEmpty() || !battery().isEmpty())) {
                var slot = payload().isEmpty() ? BATTERY : PAYLOAD;
                player.setItemInHand(hand, slot == BATTERY ? storedBattery() : entityData.get(slot).copy());
                setEquipment(slot, ItemStack.EMPTY);
            } else {
                player.setItemInHand(hand, getPickResult());
                if (!battery().isEmpty()) player.getInventory().placeItemBackInInventory(storedBattery());
                if (!payload().isEmpty()) player.getInventory().placeItemBackInInventory(payload().copy());
                discard();
                return InteractionResult.CONSUME;
            }
        } else {
            var slot = battery ? BATTERY : PAYLOAD;
            if (!entityData.get(slot).isEmpty()) {
                player.displayClientMessage(Component.translatable("kvn.swift.occupied",
                        entityData.get(slot).getHoverName()), true);
                return InteractionResult.CONSUME;
            }
            Vec3 before = position();
            setEquipment(slot, held.copyWithCount(1));
            if (!fits()) {
                entityData.set(slot, ItemStack.EMPTY);
                setPos(before);
                player.displayClientMessage(Component.translatable("kvn.swift.space"), true);
                return InteractionResult.CONSUME;
            }
            if (battery) loadCharge(held);
            if (!player.getAbilities().instabuild) held.shrink(1);
            player.displayClientMessage(Component.translatable("kvn.swift.installed",
                    entityData.get(slot).getHoverName()), true);
        }
        level().playSound(null, blockPosition(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.4f, 1.6f);
        return InteractionResult.CONSUME;
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(BATTERY, ItemStack.EMPTY);
        builder.define(PAYLOAD, ItemStack.EMPTY);
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (rangeFall) tag.putBoolean("RangeFall", true);
        if (!battery().isEmpty()) tag.put("Battery", battery().save(registryAccess()));
        if (!payload().isEmpty()) tag.put("Payload", payload().save(registryAccess()));
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        rangeFall = tag.getBoolean("RangeFall");
        var battery = ItemStack.parseOptional(registryAccess(), tag.getCompound("Battery"));
        var payload = ItemStack.parseOptional(registryAccess(), tag.getCompound("Payload"));
        entityData.set(BATTERY, battery.is(KvnMod.SWIFT_BATTERY.get()) ? battery.copyWithCount(1) : ItemStack.EMPTY);
        entityData.set(PAYLOAD, payload.getItem() instanceof Pod ? payload.copyWithCount(1) : ItemStack.EMPTY);
    }
}
