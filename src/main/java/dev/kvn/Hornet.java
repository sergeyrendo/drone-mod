package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.tags.DamageTypeTags;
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
    public static final int LOCK_RANGE = 192;
    public static final int OBSERVE_MODE = 1;
    public static final int DETONATE_MODE = 2;
    public static final int START_TICKS = 24;
    public static final double PIVOT = WingVariant.HORNET.pivot();
    private static final EntityDataAccessor<Optional<BlockPos>> LOCK =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);
    private static final EntityDataAccessor<Vector3f> OFFSET =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Long> START =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Byte> GUST =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.BYTE);
    private float lastSway, sway;
    private static final EntityDataAccessor<Byte> AILERON =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.BYTE);
    private byte lastAileron, aileron;
    private double meanWind;
    private static final EntityDataAccessor<CompoundTag> DAMAGE =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.COMPOUND_TAG);
    private static final int FAILURE = 6;
    private static final EntityDataAccessor<Integer> TARGET =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.INT);
    private final WingVariant variant;
    private int settingInput;
    private float pitchInput, rollInput;
    private int yawInput;
    private UUID launcher;

    Hornet(EntityType<? extends Hornet> type, Level level, WingVariant variant) {
        super(type, level);
        this.variant = variant;
    }

    @Override public void onAddedToLevel() {
        super.onAddedToLevel();
        if (!(getBoundingBox() instanceof ModelBounds)) refreshHull();
    }

    public WingVariant variant() { return variant; }
    public boolean hasObservationCamera() { return variant != WingVariant.HORNET; }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(LOCK, Optional.empty());
        builder.define(OFFSET, new Vector3f());
        builder.define(START, 0L);
        builder.define(GUST, (byte)0);
        builder.define(AILERON, (byte)0);
        builder.define(DAMAGE, new CompoundTag());
        builder.define(TARGET, -1);
    }

    // A short, immutable history of cuts in model space. Use one entity update
    // per hit so newly tracking clients also see every previous hole.
    public int[] holes() { return entityData.get(DAMAGE).getIntArray("Cuts"); }
    public int damagePoints() { return entityData.get(DAMAGE).getInt("Points"); }
    public boolean burning() { return damagePoints() >= 4; }
    @Override public boolean damaged() { return burning() || super.damaged(); }

    @Override public boolean hurt(DamageSource source, float amount) {
        if (!source.is(DamageTypeTags.IS_EXPLOSION)) return super.hurt(source, amount);
        // The mod resolves these direct hits separately, after the world explosion.
        if (!(level() instanceof ServerLevel) || !isAlive() || isInvulnerableTo(source)
                || source.getDirectEntity() instanceof SkyRanger || source.getDirectEntity() instanceof PantsirMissile
                || !(amount > 0)) return false;
        if (amount >= FAILURE) shatter();
        else puncture(position().add(0,variant.pivot(),0), Mth.ceil(amount));
        return true;
    }

    boolean impact(Airframe.Hit hit, DamageSource source, float amount) {
        if (hit.box().part == OrientedBox.Part.POD || hit.box().part == OrientedBox.Part.BLADE) return false;
        puncture(hit.point(), source.is(DamageTypeTags.IS_PROJECTILE) ? Mth.clamp(Mth.ceil(amount / 5),1,3) : 1);
        return true;
    }

    void puncture(Vec3 point, int severity) {
        if (!(level() instanceof ServerLevel server) || !isAlive() || isInvulnerable()) return;
        var pose = modelPose(1);
        Vec3 local = OrientedBox.rotate(pose.rotation().conjugate(),
                point.subtract(position()).subtract(pose.offset()).subtract(0,variant.pivot(),0));
        int[] previous = holes();
        int[] cuts = java.util.Arrays.copyOf(previous,previous.length+4);
        int n = previous.length;
        cuts[n] = (int)Math.round(local.x*4096);
        cuts[n+1] = (int)Math.round(local.y*4096);
        cuts[n+2] = (int)Math.round(local.z*4096);
        cuts[n+3] = Mth.clamp(severity,1,3);
        int total = damagePoints()+severity;
        if (total >= FAILURE || cuts.length >= FAILURE*4) {
            shatter();
            return;
        }
        var tag = new CompoundTag();
        tag.putIntArray("Cuts",cuts);
        tag.putInt("Points",total);
        entityData.set(DAMAGE,tag);
        if (burning()) {
            entityData.set(POWER,0);
            clearCourse();
        }
        server.playSound(null,point.x,point.y,point.z,KvnMod.AIRFRAME_HIT.near().get(),
                SoundSource.NEUTRAL,.72f,1.09f-.06f*severity);
    }

    void shatter() {
        if (!(level() instanceof ServerLevel server) || !isAlive()) return;
        breakApart(server);
    }

    private void breakApart(ServerLevel server) {
        HornetBurst.send(server,this);
        FlightControl.crashed(server,this);
        discard();
    }

    @Override protected void detonate(ServerLevel server,int slot,Vec3 point,Entity attacker) {
        if (!isAlive()) return;
        breakApart(server);
        crashExplosion(server);
    }

    void mount(ServerPlayer player, Launcher frame) {
        launcher = frame.getUUID();
        place(player, frame.mountedPosition(this), frame.getYRot());
        setXRot(variant.pitch());
        setOldPosAndRot();
        entityData.set(START, Long.MAX_VALUE);
        updateRotation();
    }

    // Game ticks relative to leaving the launcher. START is already synced to spectators.
    public static final int BOOST_FADE = 39;
    public static final int BOOST_DROP = 49;

    public boolean hasBooster() {
        return variant.geran() && entityData.get(START) != 0 && flightTicks() < BOOST_DROP;
    }

    public float boostPower(float partial) {
        if (!hasBooster() || awaitingStart() || netted() || damaged()) return 0;
        float age = flightTicks() + partial;
        float fade = Mth.clamp((BOOST_DROP - age) / (BOOST_DROP - BOOST_FADE), 0, 1);
        return Mth.clamp((age + 2) * .5f, 0, 1) * fade * fade * (3 - 2 * fade);
    }

    public boolean awaitingStart() { return entityData.get(START) == Long.MAX_VALUE; }

    @Override public Quaternionf orientation(float partial) {
        // The first tracked pose is already mounted. Never blend from the
        // identity quaternion while the laptop opens or the propeller spools.
        return level().isClientSide && flightTicks()<0
                ? new Quaternionf(entityData.get(ROTATION)) : super.orientation(partial);
    }

    // The camera is stabilised. The visible model and every contact point
    // share the extra translation and bank about the propeller shaft.
    public record ModelPose(Vec3 offset, Quaternionf rotation) {}

    public ModelPose modelPose(float partial) {
        return modelPose(orientation(partial), level().isClientSide
                ? Mth.lerp(partial, lastSway, sway) : entityData.get(GUST) / 127f);
    }

    ModelPose physicsPose() {
        return modelPose(new Quaternionf(entityData.get(ROTATION)), entityData.get(GUST) / 127f);
    }

    private static ModelPose modelPose(Quaternionf attitude, float wind) {
        if (wind == 0) return new ModelPose(Vec3.ZERO, attitude);
        var offset = OrientedBox.rotate(attitude, new Vec3(.115f * wind, 0, 0));
        return new ModelPose(offset, attitude.rotateY(1.7f * wind * Mth.DEG_TO_RAD)
                .rotateZ(-6.5f * wind * Mth.DEG_TO_RAD));
    }

    private Launcher rail() {
        return launcher != null && level() instanceof ServerLevel server && server.getEntity(launcher) instanceof Launcher frame
                ? frame : null;
    }

    void ignite(ServerPlayer player) {
        if (!awaitingStart() || !controlledBy(player) || damaged() || !signal()) return;
        var frame = rail();
        if (frame == null || !frame.holding(this)) return;
        long release = level().getGameTime() + START_TICKS;
        entityData.set(START, release);
        entityData.set(POWER, 65);
        frame.release(release);
    }

    void idleOnRail() {
        if (awaitingStart()) {
            var frame = rail();
            if (frame == null || !frame.holding(this)) {
                // A missing rail must never turn into an automatic start.
                spawnAtLocation(getPickResult());
                discard();
            }
            return;
        }
        // Integrate the speed ramp so the propeller accelerates continuously.
        double age = Math.clamp(START_TICKS + flightTicks(), 0, START_TICKS);
        flight.out[12] = 4120 * age / START_TICKS;
        flight.out[38] = (age * flight.out[12] / 2400 % 1) * Mth.TWO_PI;
        syncRotors();
        FlightNoise.engines(this);
    }

    public long flightTicks() {
        return awaitingStart() ? -START_TICKS : level().getGameTime() - entityData.get(START);
    }

    // Signed lateral component of the same world wind that drives the airframe.
    public double crosswind() {
        double heading = Math.toRadians(getYRot());
        return -Math.cos(heading) * telemetry()[23] - Math.sin(heading) * telemetry()[25];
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

    @Override public ItemStack getPickResult() { return new ItemStack(variant.aircraftItem()); }

    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        if (!player.getItemInHand(hand).isEmpty() || !onGround()) return InteractionResult.PASS;
        return super.interact(player,hand);
    }

    @Override void connect(ServerPlayer player) {
        int setting = hasCourse() ? power() : 65;
        super.connect(player);
        settingInput = 0;
        if (!damaged()) entityData.set(POWER, awaitingStart() ? 0 : setting);
    }

    @Override protected void disconnect() {
        settingInput = 0;
        // Closing the laptop before release leaves the aircraft on its cradle.
        if (flightTicks() <= 0 && launcher != null && ((ServerLevel)level()).getEntity(launcher) instanceof Launcher frame
                && !frame.loaded() && position().distanceToSqr(frame.mountedPosition(this)) < .04) {
            frame.returnToFrame(variant);
            discard();
            return;
        }
        // A selected point is flown on the server even after the video link closes.
        if (damaged() || !hasCourse()) super.disconnect();
    }

    @Override void controls(FlightControl.Keys packet) {
        super.controls(packet);
        if (!hasObservationCamera()) return;
        if (packet.mode() == OBSERVE_MODE) clearCourse();
        // The secondary action is a laptop command only after rail release.
        if (packet.drop() && packet.mode() == DETONATE_MODE && flightTicks() >= 7 && level() instanceof ServerLevel server)
            detonate(server, 0, position().add(0, variant.pivot(), 0), null);
    }

    @Override void steer(ServerPlayer player, int power, int yaw, float pitch, float roll) {
        if (!controlledBy(player)) return;
        lastInput = tickCount;
        settingInput = Integer.signum(power);
        yawInput = Integer.signum(yaw);
        pitchInput = Mth.clamp(pitch, -1, 1);
        rollInput = Mth.clamp(roll, -1, 1);
        if (hasObservationCamera() && hasCourse()
                && (yawInput != 0 || Math.abs(pitchInput) > .05f || Math.abs(rollInput) > .05f)) clearCourse();
    }

    public Vec3 lens(float partial) {
        return getPosition(partial).add(0, variant.pivot(), 0)
                .add(OrientedBox.rotate(orientation(partial), variant.lens()));
    }

    public static Vec3 targetCenter(SkyRanger sky) {
        return sky.armor().boxes().getFirst().center;
    }

    // The laptop's horizontal stops are relative to the airframe. Looking up
    // or down must not turn a rearward click into a valid one.
    public boolean inObservationArc(Vec3 direction) {
        Vector3f forward = orientation(1).transformPositiveZ(new Vector3f());
        double heading = Math.atan2(forward.x,forward.z);
        double along = direction.x * Math.sin(heading) + direction.z * Math.cos(heading);
        return along >= -1e-6 * direction.horizontalDistance();
    }

    public boolean canMark(Vec3 point) {
        return inObservationArc(point.subtract(position()));
    }

    public boolean canLock(SkyRanger sky) {
        if (!hasObservationCamera() || flightTicks() < 0 || damaged() || sky == null
                || sky.level() != level() || !sky.isAlive() || sky.isInvisible()) return false;
        Vec3 eye = lens(1), point = targetCenter(sky);
        Vec3 delta = point.subtract(eye);
        return delta.lengthSqr() <= LOCK_RANGE * LOCK_RANGE
                && SkyRadar.clearSight(this, eye, point, false);
    }

    void lock(ServerPlayer player, SkyRanger sky) {
        if (!controlledBy(player) || !available(player) || !canLock(sky) || !canMark(targetCenter(sky))) return;
        entityData.set(LOCK, Optional.empty());
        entityData.set(TARGET, sky.getId());
    }

    public SkyRanger lockedTarget() {
        int id = entityData.get(TARGET);
        return id != -1 && level().getEntity(id) instanceof SkyRanger sky && sky.isAlive() ? sky : null;
    }

    private boolean hasCourse() {
        return entityData.get(TARGET) != -1 || entityData.get(LOCK).isPresent();
    }

    private void clearCourse() {
        entityData.set(TARGET, -1);
        entityData.set(LOCK, Optional.empty());
    }

    public Vec3 waypoint() {
        var sky = lockedTarget();
        if (sky != null) return targetCenter(sky);
        return entityData.get(LOCK).map(pos -> Vec3.atLowerCornerOf(pos).add(
                new Vec3(entityData.get(OFFSET)))).orElse(null);
    }

    // Keep the HUD on the actual vehicle. The game steers towards its next
    // positions, with a short cap so a turn never sends the marker far away.
    Vec3 flightPoint() {
        var vehicle = lockedTarget();
        if (vehicle == null) return waypoint();
        Vec3 center = targetCenter(vehicle);
        double ticks = Math.min(24, distanceTo(vehicle) / Math.max(1, getDeltaMovement().length()));
        return center.add(vehicle.getDeltaMovement().multiply(ticks, 0, ticks));
    }

    // Only steer toward a point. Never query blocks or load chunks at a packet coordinate.
    void designate(ServerPlayer player, Vec3 point) {
        if (!controlledBy(player) || !available(player) || damaged()) return;
        Vec3 delta = point.subtract(position().add(0, variant.pivot(), 0));
        if (!Double.isFinite(delta.lengthSqr()) || delta.lengthSqr() < 1e-6
                || delta.lengthSqr() > (RANGE + 16.0) * (RANGE + 16.0)
                || (hasObservationCamera() ? !inObservationArc(delta) : delta.dot(getLookAngle()) <= 0)) return;
        setWaypoint(point);
    }

    private void setWaypoint(Vec3 point) {
        entityData.set(TARGET, -1);
        // Packed BlockPos only reserves 12 bits for Y. A ray through the sky
        // can extend far beyond build height, so keep its full Y in the offset.
        BlockPos block = BlockPos.containing(point.x, 0, point.z);
        entityData.set(OFFSET, point.subtract(Vec3.atLowerCornerOf(block)).toVector3f());
        entityData.set(LOCK, Optional.of(block));
    }

    private void updateRotation() {
        entityData.set(ROTATION, new Quaternionf().rotationY(-getYRot() * Mth.DEG_TO_RAD)
                .rotateX(getXRot() * Mth.DEG_TO_RAD));
    }

    public float aileronAngle(float partial) {
        if (variant.aileron() == null || flightTicks() < 7) return 0;
        float position = level().isClientSide ? Mth.lerp(partial, (float)lastAileron, aileron)
                : entityData.get(AILERON);
        return position * (24f * Mth.DEG_TO_RAD / 127f);
    }

    @Override public void tick() {
        if (level().isClientSide) {
            lastAileron = aileron;
            aileron = entityData.get(AILERON);
            lastSway = sway;
            sway = entityData.get(GUST) / 127f;
        }
        super.tick();
        if (level().isClientSide && burning() && !isRemoved()) {
            int[] cuts = holes();
            int i = cuts.length-4;
            if (i>=0) {
                Vec3 mark = new Vec3(cuts[i],cuts[i+1],cuts[i+2]).scale(1.0/4096);
                var pose = modelPose(1);
                Vec3 at = position().add(0,variant.pivot(),0).add(pose.offset())
                        .add(OrientedBox.rotate(pose.rotation(),mark));
                dev.kvn.client.HornetDebris.trail(at,getDeltaMovement());
            }
        }
    }

    // The synced setting selects speed on Lancet and Bulava, and throttle on Hornet.
    double pilotSetting(int direction, FlightControl.Keys keys) {
        if (keys != null && keys.analog()) return (keys.throttleStick() + 1) * .5;
        return Mth.clamp(power() + 2 * direction, 0, 100) * .01;
    }

    @Override protected void command(double[] input, boolean connected, FlightControl.Keys keys) {
        if (burning()) connected = false;
        if (damaged() || !connected && !ownerAvailable()
                || entityData.get(TARGET) != -1 && !canLock(lockedTarget())) clearCourse();
        if (!connected || tickCount - lastInput > 5) {
            pitchInput = rollInput = 0;
            yawInput = settingInput = 0;
        }
        boolean powered = connected || hasCourse();
        input[3] = powered ? 1 : 0;
        input[15] = powered ? pilotSetting(settingInput, keys) : 0;
        input[16] += pitchInput;
        input[17] += yawInput;
        input[18] += rollInput;
        if (!hasCourse()) input[25] = 0;
    }

    @Override protected void afterFlight(double[] state) {
        // Use the simulation's changing wind, excluding the steady drift already
        // included in the flight path. Observers receive the same gust as the pilot.
        double side = crosswind();
        if (flightTicks() <= 7) meanWind = side;
        meanWind += (side-meanWind)*.052;
        double gust = (side-meanWind)*1.35 + state[24]*2.4 + state[25]*.85;
        double fade = Math.clamp((flightTicks()-7)/10., 0, 1);
        sway += (float) (fade * Math.tanh(gust) - sway) * .24f;
        entityData.set(GUST,(byte)Math.round(127 * sway));
        entityData.set(AILERON, (byte)Math.round(127 * Mth.clamp(state[62], -1., 1.)));
        if (state[46] != 0) clearCourse();
    }

    @Override protected void afterMove(Airframe hull, Vec3 travel, Vec3 velocity) {
        if (horizontalCollision || verticalCollision || hull.hitsEntity(this, travel)) {
            detonate((ServerLevel) level(), 0, position().add(0,variant.pivot(),0), null);
        }
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.put("HornetDamage",entityData.get(DAMAGE).copy());
        tag.putLong("Start", entityData.get(START));
        if (launcher != null) tag.putUUID("Launcher", launcher);
        // A runtime entity ID must never become a stale fixed point on reload.
        Vec3 point = entityData.get(LOCK).isPresent() ? waypoint() : null;
        if (point != null && !damaged()) {
            tag.putDouble("PointX", point.x);
            tag.putDouble("PointY", point.y);
            tag.putDouble("PointZ", point.z);
            tag.putInt("Throttle", power());
        }
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        var damage=tag.getCompound("HornetDamage");
        int length=damage.getIntArray("Cuts").length;
        entityData.set(DAMAGE,length%4==0 && length<FAILURE*4 && damage.getInt("Points")<FAILURE
                ? damage.copy() : new CompoundTag());
        clearCourse();
        entityData.set(START, tag.getLong("Start"));
        if (tag.hasUUID("Launcher")) launcher = tag.getUUID("Launcher");
        if (tag.contains("PointX") && !damaged()) {
            setWaypoint(new Vec3(tag.getDouble("PointX"), tag.getDouble("PointY"), tag.getDouble("PointZ")));
            entityData.set(POWER, Mth.clamp(tag.getInt("Throttle"),0,100));
        }
        if (!tag.contains("NetQw")) updateRotation();
    }
}
