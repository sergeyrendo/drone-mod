package dev.kvn;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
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

import java.util.UUID;

/** A reusable frame. The loaded item becomes a flight entity only when the pilot starts it. */
public final class Launcher extends Entity {
    public static final float PITCH = -14.84f;
    public static final float GERAN_SCALE = 5f / 3f;
    static final float GERAN_PITCH = -17.55f;
    private final WingVariant legacyVariant;
    public boolean geran() { return legacyVariant == WingVariant.GERAN_4; }
    public float frameScale() { return geran() ? GERAN_SCALE : 1f; }
    private boolean accepts(WingVariant wing) { return wing != null && geran() == wing.geran(); }
    private static final EntityDataAccessor<ItemStack> AIRCRAFT =
            SynchedEntityData.defineId(Launcher.class, EntityDataSerializers.ITEM_STACK);
    private UUID owner;
    private long busyUntil;
    private static final EntityDataAccessor<Long> RELEASE =
            SynchedEntityData.defineId(Launcher.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Integer> RIDER =
            SynchedEntityData.defineId(Launcher.class, EntityDataSerializers.INT);

    Launcher(EntityType<? extends Launcher> type, Level level, WingVariant variant) {
        super(type, level);
        this.legacyVariant = variant;
        setBoundingBox(makeBoundingBox());
    }

    public ItemStack aircraft() { return entityData.get(AIRCRAFT); }

    public static final class Item extends net.minecraft.world.item.Item {
        Item() {
            super(new Properties().stacksTo(1));
        }

        @Override public InteractionResult useOn(UseOnContext context) {
            var player = context.getPlayer();
            var level = context.getLevel();
            var pos = context.getClickedPos().above();
            if (player == null || context.getClickedFace() != Direction.UP || !level.mayInteract(player, pos)
                    || !player.mayUseItemAt(pos, Direction.UP, context.getItemInHand())) return InteractionResult.FAIL;
            if (level.isClientSide) return InteractionResult.SUCCESS;
            var family = this == WingVariant.GERAN_4.launcherItem() ? WingVariant.GERAN_4 : WingVariant.HORNET;
            Launcher frame = family.launcherType().create(level);
            if (frame == null) return InteractionResult.FAIL;
            frame.owner = player.getUUID();
            frame.setYRot(player.getDirection().toYRot());
            frame.setPos(pos.getX() + 0.5, context.getClickLocation().y, pos.getZ() + 0.5);
            if (!((ModelBounds)frame.getBoundingBox()).fits(frame)) {
                player.displayClientMessage(Component.translatable("kvn.hornet.space"), true);
                return InteractionResult.FAIL;
            }
            if (!level.addFreshEntity(frame)) return InteractionResult.FAIL;
            if (!player.getAbilities().instabuild) context.getItemInHand().shrink(1);
            frame.click();
            return InteractionResult.CONSUME;
        }
    }

    private double carriage;
    private WingVariant cargo;

    @Override public boolean canBeCollidedWith() { return isAlive(); }

    @Override protected AABB makeBoundingBox() {
        return EquipmentBounds.launcher(this,carriage,cargo);
    }

    public java.util.List<OrientedBox> debugBoxes(float partial) {
        double travel = slide(partial);
        if (travel == carriage && getBoundingBox() instanceof ModelBounds bounds) return bounds.boxes;
        return EquipmentBounds.launcher(this, travel, cargo).boxes;
    }

    @Override public void tick() {
        super.tick();
        double next=slide(1);
        if (next!=carriage) {
            carriage=next;
            setBoundingBox(makeBoundingBox());
        }
    }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (AIRCRAFT.equals(key)) {
            cargo=WingVariant.aircraft(aircraft());
            setBoundingBox(makeBoundingBox());
        }
    }

    @Override public void setYRot(float yaw) {
        super.setYRot(yaw);
        setBoundingBox(makeBoundingBox());
    }

    @Override public boolean isPickable() { return true; }
    @Override public ItemStack getPickResult() { return new ItemStack(legacyVariant.rail().launcherItem()); }
    public boolean loaded() { return !aircraft().isEmpty(); }

    // The controller creates a live entity for the video feed before Y.
    // Keep drawing it in the exact same rail pose until the motor starts.
    public Hornet waitingAircraft() {
        int id=entityData.get(RIDER);
        return id>=0 && level().getEntity(id) instanceof Hornet wing && wing.awaitingStart() ? wing : null;
    }

    public Hornet departingAircraft() {
        long release = entityData.get(RELEASE);
        if (!geran() || loaded() || release == Long.MIN_VALUE) return null;
        long elapsed = level().getGameTime() - release;
        if (elapsed < 0 || elapsed >= 4) return null;
        return level().getEntity(entityData.get(RIDER)) instanceof Hornet wing && wing.hasBooster() ? wing : null;
    }

    public boolean displays(Hornet wing) {
        // The spawn and the launcher's item update can arrive one frame apart.
        return waitingAircraft()==wing || loaded() && WingVariant.aircraft(aircraft())==wing.variant()
                && wing.position().distanceToSqr(mountedPosition(wing))<.01;
    }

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
        if (hand != InteractionHand.MAIN_HAND || (!held.isEmpty() && WingVariant.aircraft(held) == null)) {
            return InteractionResult.PASS;
        }
        if (level().isClientSide) return InteractionResult.SUCCESS;
        if (!accessible(player)) return InteractionResult.FAIL;
        if (held.isEmpty()) {
            player.setItemInHand(hand, loaded() ? aircraft().copy() : getPickResult());
            if (loaded()) entityData.set(AIRCRAFT, ItemStack.EMPTY);
            else discard();
        } else if (!accepts(WingVariant.aircraft(held))) {
            player.displayClientMessage(Component.translatable("kvn.wing.frame_required",
                    WingVariant.aircraft(held).rail().launcherItem().getDescription()), true);
            return InteractionResult.FAIL;
        } else if (!loaded()) {
            entityData.set(RELEASE, Long.MIN_VALUE);
            entityData.set(RIDER, -1);
            entityData.set(AIRCRAFT, held.copyWithCount(1));
            if (!player.getAbilities().instabuild) held.shrink(1);
            player.displayClientMessage(Component.translatable("kvn.hornet.ready", aircraft().getHoverName()), true);
        } else return InteractionResult.FAIL;
        click();
        return InteractionResult.CONSUME;
    }

    void returnToFrame(WingVariant variant) {
        busyUntil = 0;
        entityData.set(RELEASE, Long.MIN_VALUE);
        entityData.set(RIDER, -1);
        entityData.set(AIRCRAFT, new ItemStack(variant.aircraftItem()));
        click();
    }


    static Launcher pick(ServerPlayer player, Vec3 end) {
        Vec3 start = player.getEyePosition();
        Launcher best = null;
        double distance = start.distanceToSqr(end);
        for (var frame : player.level().getEntitiesOfClass(Launcher.class, new AABB(start,end).inflate(2.4 * GERAN_SCALE))) {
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
        var variant = WingVariant.aircraft(aircraft());
        if (!accessible(player) || !accepts(variant)) {
            player.displayClientMessage(Component.translatable("kvn.hornet.unavailable"), true);
            return;
        }
        Hornet craft = variant.aircraftType().create(level());
        if (craft == null) return;
        craft.mount(player, this);
        var bounds = new ModelBounds(new Airframe(craft, 1).boxes());
        // The waiting aircraft is already part of this frame's collision model.
        if (!bounds.fits(this)) {
            player.displayClientMessage(Component.translatable("kvn.hornet.space"), true);
            return;
        }
        craft.setBoundingBox(bounds);
        if (!level().addFreshEntity(craft)) return;
        entityData.set(AIRCRAFT, ItemStack.EMPTY);
        entityData.set(RIDER, craft.getId());
        busyUntil = level().getGameTime() + 40;
        StackData.update(laptop, tag -> tag.putUUID("Drone", craft.getUUID()));
        FlightControl.activate(player, laptop, craft);
        click();
    }

    boolean holding(Hornet craft) {
        if (loaded() || entityData.get(RIDER) != craft.getId()
                || craft.position().distanceToSqr(mountedPosition(craft)) > .04) return false;
        busyUntil = level().getGameTime() + 40;
        return true;
    }

    void release(long tick) {
        entityData.set(RELEASE, tick);
        busyUntil = tick + 24;
        click();
    }

    Vec3 mountedPosition(Hornet wing) {
        return position().add(wing.variant().mount().yRot((float)-Math.toRadians(getYRot())))
                .subtract(0,wing.variant().pivot(),0);
    }

    /** Travel along the inclined beam in model space, before rotating into the world. */
    public double slide(float partial) {
        if (geran()) return 0;
        long releaseTick = entityData.get(RELEASE);
        if (releaseTick == Long.MIN_VALUE || loaded()) return 0;
        double age = level().getGameTime()-releaseTick+partial;
        if (age < 0 || age >= 24) return 0;
        double stop = 2.39;
        if (age < 10) {
            // Use the interpolated aircraft itself, including network smoothing.
            double travel = .0675*age*age;
            if (level().getEntity(entityData.get(RIDER)) instanceof Hornet wing) {
                Vec3 axis = Vec3.directionFromRotation(PITCH,getYRot());
                travel = wing.getPosition(partial).subtract(mountedPosition(wing)).dot(axis);
            }
            return Math.clamp(travel,0,stop);
        }
        double t = (age-10)/14;
        return stop * (1 - t*t*(3-2*t));
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(AIRCRAFT, ItemStack.EMPTY);
        builder.define(RELEASE, Long.MIN_VALUE);
        builder.define(RIDER, -1);
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        if (loaded()) tag.put("Aircraft", aircraft().save(registryAccess()));
        if (owner != null) tag.putUUID("Owner", owner);
        tag.putLong("BusyUntil", busyUntil);
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        // Before protocol 30, the entity type identified the aircraft.
        var stack = ItemStack.parseOptional(registryAccess(), tag.getCompound("Aircraft"));
        if (!tag.contains("Aircraft") && tag.getBoolean("Loaded")) stack = new ItemStack(legacyVariant.aircraftItem());
        entityData.set(AIRCRAFT, accepts(WingVariant.aircraft(stack)) ? stack.copyWithCount(1) : ItemStack.EMPTY);
        if (tag.hasUUID("Owner")) owner = tag.getUUID("Owner");
        busyUntil = tag.getLong("BusyUntil");
        setBoundingBox(makeBoundingBox());
    }
}
