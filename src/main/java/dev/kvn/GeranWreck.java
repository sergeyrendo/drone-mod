package dev.kvn;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A downed Geran on the ground. It is solid, and its warhead stays live until the fuse is cut. */
public final class GeranWreck extends Entity {
    /** OPEN has lost the cover over the warhead, SAFE has its fuse wires cut too, EMPTY has given up the warhead. */
    public enum State {
        LIVE, OPEN, SAFE, EMPTY;
        /** The warhead can still explode. */
        public boolean live() { return this == LIVE || this == OPEN; }
    }

    // Model-space planes shared by the mesh in HornetDebris and the solid parts here.
    public static final double SHORT_WING = 1.16, LONG_WING = 2.04;
    /** Height of the propeller shaft above the underside of the hull. */
    public static final double BELLY = .215;
    static final int OPEN_TICKS = 40, CUT_TICKS = 60, PULL_TICKS = 40;
    private static final int WIRES = 4;
    private static final int EMPTY_LIFE = 20 * 60 * 5, PAUSE = 8;
    private static final double BLAST_TRIGGER = 12;
    private static final double[] KEEL = {-1.9, -1.1, -.4, .4, 1.1, 1.8, 2.5};

    private static final EntityDataAccessor<CompoundTag> AIRCRAFT =
            SynchedEntityData.defineId(GeranWreck.class, EntityDataSerializers.COMPOUND_TAG);
    private static final EntityDataAccessor<Quaternionf> ROTATION =
            SynchedEntityData.defineId(GeranWreck.class, EntityDataSerializers.QUATERNION);
    private static final EntityDataAccessor<Byte> STATE =
            SynchedEntityData.defineId(GeranWreck.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Boolean> RESTING =
            SynchedEntityData.defineId(GeranWreck.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> PROGRESS =
            SynchedEntityData.defineId(GeranWreck.class, EntityDataSerializers.INT);

    // Entity's constructor already asks for bounds and synced data, so none of these has an initializer.
    private WingVariant variant;
    private Quaternionf previous, current;
    private ModelBounds solid;
    private Vec3 solidAt;
    private double fall;
    private int fuse, emptyTicks, work;
    private long touched;
    private UUID worker;

    GeranWreck(EntityType<? extends GeranWreck> type, Level level) {
        super(type, level);
    }

    static void leave(ServerLevel level, Hornet craft, HornetBurst burst) {
        var wreck = KvnMod.GERAN_WRECK.get().create(level);
        if (wreck == null) return;
        var tag = new CompoundTag();
        tag.putString("Variant", burst.variant().id());
        tag.putLong("Seed", burst.seed());
        tag.putIntArray("Cuts", burst.cuts());
        tag.putBoolean("Propeller", burst.propeller());
        tag.putInt("Torn", burst.torn());
        tag.putLong("Landed", level.getGameTime());
        wreck.entityData.set(AIRCRAFT, tag);
        wreck.entityData.set(ROTATION, new Quaternionf(burst.rotation()));
        var nose = burst.rotation().transform(new Vector3f(0, 0, 1));
        // A vertical dive has no heading of its own.
        wreck.setYRot(nose.x * nose.x + nose.z * nose.z < 1e-4 ? craft.getYRot()
                : (float)Math.toDegrees(Math.atan2(-nose.x, nose.z)));
        wreck.setPos(burst.center().subtract(0, BELLY, 0));
        wreck.setOldPosAndRot();
        if (craft.getTags().contains(Drone.TARGET_TAG)) wreck.addTag(Drone.TARGET_TAG);
        level.addFreshEntity(wreck);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(AIRCRAFT, new CompoundTag());
        builder.define(ROTATION, new Quaternionf());
        builder.define(STATE, (byte)0);
        builder.define(RESTING, false);
        builder.define(PROGRESS, 0);
    }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (AIRCRAFT.equals(key)) {
            String id = entityData.get(AIRCRAFT).getString("Variant");
            variant = null;
            for (var wing : WingVariant.values()) if (wing.geran() && wing.id().equals(id)) variant = wing;
        }
        if (AIRCRAFT.equals(key) || ROTATION.equals(key) || STATE.equals(key)) {
            solid = null;
            setBoundingBox(makeBoundingBox());
        }
    }

    public WingVariant variant() { return variant; }
    public long seed() { return entityData.get(AIRCRAFT).getLong("Seed"); }
    public int[] cuts() { return entityData.get(AIRCRAFT).getIntArray("Cuts"); }
    public boolean propeller() { return entityData.get(AIRCRAFT).getBoolean("Propeller"); }
    public static final int FLAME_TICKS = 20 * 14, SMOKE_TICKS = 20 * 50;
    /** Ticks since the crash. The fire on the hull burns out on its own and is only an effect. */
    public long age() { return level().getGameTime() - entityData.get(AIRCRAFT).getLong("Landed"); }
    /** Wings lost in the air, as in Hornet.torn(). */
    public int torn() { return entityData.get(AIRCRAFT).getInt("Torn"); }
    /** Where the wing on this side of the hull ends. The crash breaks off the rest of the span. */
    public static double wingEnd(WingVariant variant, int torn, long seed, int side) {
        if ((torn & (side > 0 ? 1 : 2)) != 0) return variant.wingRoot();
        return side == shortSide(seed) ? SHORT_WING : LONG_WING;
    }
    public State state() { return State.values()[Mth.clamp(entityData.get(STATE), 0, 3)]; }
    public boolean resting() { return entityData.get(RESTING); }
    /** Work on the cover, the wires or the warhead, in percent. */
    public int progress() { return entityData.get(PROGRESS); }
    /** The wires under the cover are cut one after another. */
    public static int wiresCut(int percent) { return percent * WIRES / 100; }

    /** The wing that broke off closer to the hull. HornetDebris draws the same number first. */
    public static int shortSide(long seed) { return RandomSource.create(seed).nextBoolean() ? 1 : -1; }

    public static boolean cutters(ItemStack stack) {
        return stack.is(KvnMod.CUTTERS.get()) || stack.is(Tags.Items.TOOLS_SHEAR);
    }

    public Quaternionf orientation(float partial) {
        if (previous == null || current == null) return new Quaternionf(entityData.get(ROTATION));
        return new Quaternionf(previous).slerp(current, partial);
    }

    Vec3 center() { return position().add(0, BELLY, 0); }

    @Override protected AABB makeBoundingBox() {
        if (variant == null) return super.makeBoundingBox();
        if (solid == null || !position().equals(solidAt)) {
            solid = new ModelBounds(parts());
            solidAt = position();
        }
        return solid;
    }

    /** The parts of the airframe that are still attached, in the pose on the server. */
    public List<OrientedBox> parts() {
        var q = entityData.get(ROTATION);
        double right = wingEnd(variant, torn(), seed(), -1), left = wingEnd(variant, torn(), seed(), 1);
        boolean empty = state() == State.EMPTY;
        var parts = new ArrayList<OrientedBox>();
        for (var box : Airframe.hull(variant, center(), q, propeller())) {
            box = Airframe.trim(box, center(), q, right, left, -99);
            if (box == null) continue;
            // The nose stays on without its charge.
            parts.add(empty && box.part == OrientedBox.Part.POD ? box.cut(box.center, box.half, OrientedBox.Part.BODY) : box);
        }
        return parts;
    }

    @Override public boolean canBeCollidedWith() { return isAlive() && resting(); }
    @Override public boolean isPickable() { return true; }
    @Override public AABB getBoundingBoxForCulling() { return new AABB(center(), center()).inflate(2.8); }
    @Override public boolean shouldRenderAtSqrDistance(double distance) { return distance < 128 * 128; }

    @Override public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel server)) {
            var pose = entityData.get(ROTATION);
            previous = current == null ? new Quaternionf(pose) : current;
            current = new Quaternionf(pose);
            return;
        }
        if (variant == null) {
            discard();
            return;
        }
        if (fuse > 0 && --fuse == 0) {
            detonate(server);
            return;
        }
        if (state() == State.EMPTY && ++emptyTicks > EMPTY_LIFE) {
            discard();
            return;
        }
        if (progress() > 0 && level().getGameTime() - touched > PAUSE) stopWork();
        if (!resting()) settle();
        else if (tickCount % 20 == 0 && support() < getY() - .05) {
            fall = 0;
            entityData.set(RESTING, false);
        }
    }

    private double slope;

    /** Ground under the keel. A block step tilts the hull instead of disappearing inside it. */
    private double support() {
        var ahead = Vec3.directionFromRotation(0, getYRot());
        double[] height = new double[KEEL.length];
        double top = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < KEEL.length; i++) {
            Vec3 at = position().add(ahead.scale(KEEL[i]));
            var hit = level().clip(new ClipContext(at.add(0, .7, 0), at.subtract(0, 6, 0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
            height[i] = hit.getType() != HitResult.Type.BLOCK || hit.isInside()
                    ? Double.NEGATIVE_INFINITY : hit.getLocation().y;
            top = Math.max(top, height[i]);
        }
        slope = 0;
        if (top == Double.NEGATIVE_INFINITY) return top;
        double n = 0, x = 0, y = 0, xx = 0, xy = 0;
        for (int i = 0; i < KEEL.length; i++) {
            if (height[i] < top - 1.6) continue;
            n++;
            x += KEEL[i];
            y += height[i];
            xx += KEEL[i] * KEEL[i];
            xy += KEEL[i] * height[i];
        }
        double spread = n * xx - x * x;
        if (spread > 1e-6) slope = Mth.clamp((n * xy - x * y) / spread, -.6, .6);
        double rest = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < KEEL.length; i++) rest = Math.max(rest, height[i] - slope * KEEL[i]);
        return rest;
    }

    // Topple from the attitude of the impact onto the belly while gravity takes the hull down.
    private void settle() {
        double rest = support();
        fall = Math.min(fall + .06, 2.5);
        double y = Math.max(getY() - fall, rest);
        var goal = new Quaternionf().rotationY(-getYRot() * Mth.DEG_TO_RAD).rotateX((float)-Math.atan(slope));
        var pose = new Quaternionf(entityData.get(ROTATION)).slerp(goal, .24f);
        boolean flat = Math.abs(pose.dot(goal)) > .99995f;
        setPos(getX(), y, getZ());
        entityData.set(ROTATION, flat ? goal : pose);
        if (!flat || y != rest) return;
        if (fall > .2) level().playSound(null, getX(), getY(), getZ(), KvnMod.HORNET_PANEL.near().get(),
                SoundSource.BLOCKS, .9f, .62f);
        fall = 0;
        entityData.set(RESTING, true);
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        if (!(level() instanceof ServerLevel server) || isRemoved() || isInvulnerableTo(source) || !(amount > 0)) return false;
        if (source.is(DamageTypeTags.IS_EXPLOSION)) {
            // Neighbours go off one after another instead of nesting their explosions.
            if (state().live() && amount >= BLAST_TRIGGER && fuse == 0) fuse = 2 + random.nextInt(4);
            return state().live();
        }
        if (!(source.getDirectEntity() instanceof Projectile shot)) return false;
        var bounds = new ModelBounds(parts());
        var hit = bounds.firstContact(shot.position(), shot.position().add(shot.getDeltaMovement()));
        if (hit == null) return false;
        strike(server, hit.point(), hit.part(), shot.getDeltaMovement());
        return true;
    }

    void strike(ServerLevel server, Vec3 point, OrientedBox.Part part, Vec3 direction) {
        if (state().live() && Airframe.reachesWarhead(parts(), part, point, direction)) detonate(server);
        else server.playSound(null, point.x, point.y, point.z, KvnMod.AIRFRAME_HIT.near().get(),
                SoundSource.NEUTRAL, .6f, .95f);
    }

    private void detonate(ServerLevel server) {
        if (isRemoved() || !state().live()) return;
        var burst = new HornetBurst(getId(), variant, center(), Vec3.ZERO, new Quaternionf(entityData.get(ROTATION)),
                0, propeller(), HornetBurst.Damage.BLAST, torn(), cuts());
        burst.send(server, this);
        discard();
        Drone.blast(server, this, getX(), getY() + .3, getZ(), 2f);
    }

    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        var state = state();
        if (state == State.EMPTY || !resting() || player.isSpectator()) return InteractionResult.PASS;
        boolean cutting = state == State.OPEN;
        var held = player.getItemInHand(hand);
        // Let the other hand use the tool it holds.
        if (cutting && !cutters(held)) return InteractionResult.PASS;
        if (!cutting && hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!(level() instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        if (!player.mayBuild() || !level().mayInteract(player, blockPosition())) return InteractionResult.FAIL;
        // The client repeats the click every four ticks for as long as the button is held.
        long now = server.getGameTime();
        boolean resumed = player.getUUID().equals(worker) && now - touched <= PAUSE;
        int before = work;
        work = resumed ? work + (int)(now - touched) : 0;
        worker = player.getUUID();
        touched = now;
        int total = state == State.LIVE ? OPEN_TICKS : cutting ? CUT_TICKS : PULL_TICKS;
        if (work < total) {
            int done = 100 * work / total;
            entityData.set(PROGRESS, Math.max(1, done));
            // One snip for every wire, a steady creak for the cover and the charge.
            if (cutting ? resumed && wiresCut(done) != wiresCut(100 * before / total) : !resumed || before / 12 != work / 12)
                server.playSound(null, getX(), getY(), getZ(), cutting ? SoundEvents.SHEEP_SHEAR : SoundEvents.CHAIN_STEP,
                        SoundSource.BLOCKS, .5f, cutting ? 1.5f : .8f);
            return InteractionResult.SUCCESS;
        }
        stopWork();
        if (state == State.LIVE) {
            entityData.set(STATE, (byte)State.OPEN.ordinal());
            server.playSound(null, getX(), getY(), getZ(), SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, .8f, 1.1f);
            player.displayClientMessage(Component.translatable("kvn.wreck.opened"), true);
        } else if (cutting) {
            entityData.set(STATE, (byte)State.SAFE.ordinal());
            held.hurtAndBreak(1, player, hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
            server.playSound(null, getX(), getY(), getZ(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, .7f, 1.5f);
            player.displayClientMessage(Component.translatable("kvn.wreck.safe"), true);
        } else {
            entityData.set(STATE, (byte)State.EMPTY.ordinal());
            var warhead = new ItemStack(KvnMod.GERAN_WARHEAD.get());
            if (!player.addItem(warhead)) player.drop(warhead, false);
            server.playSound(null, getX(), getY(), getZ(), SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, .8f, .7f);
            player.displayClientMessage(Component.translatable("kvn.wreck.empty"), true);
        }
        return InteractionResult.SUCCESS;
    }

    private void stopWork() {
        work = 0;
        worker = null;
        entityData.set(PROGRESS, 0);
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.put("Aircraft", entityData.get(AIRCRAFT).copy());
        var q = entityData.get(ROTATION);
        tag.putFloat("PoseX", q.x);
        tag.putFloat("PoseY", q.y);
        tag.putFloat("PoseZ", q.z);
        tag.putFloat("PoseW", q.w);
        tag.putByte("State", entityData.get(STATE));
        tag.putBoolean("Resting", resting());
        tag.putInt("EmptyTicks", emptyTicks);
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        entityData.set(AIRCRAFT, tag.getCompound("Aircraft").copy());
        var q = new Quaternionf(tag.getFloat("PoseX"), tag.getFloat("PoseY"), tag.getFloat("PoseZ"), tag.getFloat("PoseW"));
        entityData.set(ROTATION, q.lengthSquared() > .5f && q.isFinite() ? q.normalize()
                : new Quaternionf().rotationY(-getYRot() * Mth.DEG_TO_RAD));
        entityData.set(STATE, tag.getByte("State"));
        entityData.set(RESTING, tag.getBoolean("Resting"));
        emptyTicks = tag.getInt("EmptyTicks");
    }
}
