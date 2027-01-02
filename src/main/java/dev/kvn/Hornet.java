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
import net.minecraft.world.entity.projectile.Projectile;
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
    // Both Gerans run the main engine up on the rail before the booster fires.
    public static final int GERAN_START_TICKS = 60;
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
    /** Out of control since before this tick. Such a Geran leaves a wreck instead of exploding. */
    private boolean falling;
    private static final EntityDataAccessor<Byte> AILERON =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Byte> ELEVON =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.BYTE);
    private byte lastAileron, aileron, lastElevon, elevon;
    private double meanWind;
    private static final EntityDataAccessor<CompoundTag> DAMAGE =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.COMPOUND_TAG);
    private static final int BURN = 4, FAILURE = 6, TEAR = 4;
    static final int MAX_HOLES = 24;
    private static final EntityDataAccessor<Integer> TARGET =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.INT);
    // Head azimuth and elevation in model space. Independent from the flight commands.
    private static final EntityDataAccessor<Integer> OPTICS =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.INT);
    private int previousOptics, currentOptics;
    private final WingVariant variant;
    private int settingInput;
    private float pitchInput, rollInput;
    private int yawInput;
    private UUID launcher;
    private Vec3 cruiseDirection;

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
        builder.define(ELEVON, (byte)0);
        builder.define(DAMAGE, new CompoundTag());
        builder.define(TARGET, -1);
        builder.define(OPTICS, 0);
    }

    // A short, immutable history of cuts in model space. Use one entity update
    // per hit so newly tracking clients also see every previous hole.
    public int[] holes() { return entityData.get(DAMAGE).getIntArray("Cuts"); }
    /** Hits on the hull and the tail. Each wing keeps its own count. */
    public int damagePoints() { return entityData.get(DAMAGE).getInt("Points"); }
    public int wingDamage(int side) { return entityData.get(DAMAGE).getInt(side > 0 ? "Left" : "Right"); }
    /** Bit 1: the left wing (+X in the model) is gone. Bit 2: the right wing. */
    public int torn() {
        int limit = variant.wingStrength();
        return (wingDamage(1) >= limit ? 1 : 0) | (wingDamage(-1) >= limit ? 2 : 0);
    }
    public boolean scarred() { return holes().length != 0 || torn() != 0; }
    public boolean burning() { return damagePoints() >= BURN || torn() != 0; }
    @Override public boolean damaged() { return burning() || super.damaged(); }

    /** Hit hard enough to lose control. Netted aircraft fall as a bundle, and an empty battery only ends the thrust. */
    boolean shotDown() { return !netted() && (burning() || brokenRotor(0)); }

    boolean downed() { return variant.geran() && (burning() || brokenRotor(0)); }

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
        // Fists and blades knock on the skin. Only rounds and blasts go through it.
        if (!(source.getDirectEntity() instanceof Projectile) && !source.is(DamageTypeTags.IS_PROJECTILE)) {
            level().playSound(null,hit.point().x,hit.point().y,hit.point().z,KvnMod.AIRFRAME_HIT.near().get(),
                    SoundSource.NEUTRAL,.18f,1.5f);
            return true;
        }
        if (hit.box().part == OrientedBox.Part.POD) {
            recordCut(hit.point(), 3);
            return false;
        }
        if (hit.box().part == OrientedBox.Part.BLADE) {
            if (variant.geran()) puncture(hit.point(), 4);
            return false;
        }
        if (source.getDirectEntity() instanceof Projectile shot
                && hitsWarhead(hit.box().part, hit.point(), shot.getDeltaMovement())) {
            recordCut(hit.point(), 3);
            detonate((ServerLevel)level(), 0, hit.point(), source.getEntity());
            return true;
        }
        puncture(hit.point(), Mth.clamp(Mth.ceil(amount / 5),1,3));
        return true;
    }

    // Splash and proximity fuses have no direct part contact.
    void intercept(Vec3 point, OrientedBox.Part part, int severity) {
        intercept(point, part, severity, Vec3.ZERO);
    }

    void intercept(Vec3 point, OrientedBox.Part part, int severity, Vec3 direction) {
        if (!(level() instanceof ServerLevel server) || !isAlive() || isInvulnerable()) return;
        if (hitsWarhead(part, point, direction)) {
            recordCut(point, severity);
            detonate(server, 0, point, null);
        } else puncture(point, severity);
    }

    /** A missile leaves nothing to fall. It sets off the warhead or rips the aircraft into scraps. */
    void missile(Vec3 point, OrientedBox.Part part, Vec3 direction) {
        if (!(level() instanceof ServerLevel server) || !isAlive() || isInvulnerable()) return;
        if (part != null && hitsWarhead(part, point, direction) || random.nextBoolean()) detonate(server, 0, point, null);
        else breakApart(server, HornetBurst.Damage.SCRAPS);
    }

    private boolean hitsWarhead(OrientedBox.Part part, Vec3 point, Vec3 direction) {
        return variant.geran() && Airframe.reachesWarhead(new Airframe(this, 1).boxes(), part, point, direction);
    }

    private void recordCut(Vec3 point,int severity) {
        var old = entityData.get(DAMAGE);
        int[] previous = holes();
        var pose = modelPose(1);
        Vec3 local = OrientedBox.rotate(pose.rotation().conjugate(),
                point.subtract(position()).subtract(pose.offset()).subtract(0,variant.pivot(),0));
        // Store a panel hit in the neutral mesh. The renderer moves the rim and
        // the hole with the surface as the controls return to centre.
        var hinge=variant.aileron();
        if (hinge!=null && local.z<hinge.z() && local.z>=hinge.back()-.03
                && Math.abs(local.x)>=hinge.root() && Math.abs(local.x)<=hinge.tip()) {
            float angle=elevonAngle(1)-Math.signum((float)local.x)*aileronAngle(1);
            Vec3 pivot=new Vec3(0,hinge.y(),hinge.z());
            var neutral=OrientedBox.rotate(new Quaternionf().rotationX(-angle), local.subtract(pivot));
            if (Math.abs(neutral.y)<=hinge.halfHeight()+.012 && neutral.z<0)
                local=neutral.add(pivot);
        }
        var tag = old.copy();
        // Later rounds still count once the skin holds as many holes as the mesh can afford.
        if (previous.length < MAX_HOLES*4) {
            int[] cuts = java.util.Arrays.copyOf(previous,previous.length+4);
            int n = previous.length;
            cuts[n] = (int)Math.round(local.x*4096);
            cuts[n+1] = (int)Math.round(local.y*4096);
            cuts[n+2] = (int)Math.round(local.z*4096);
            cuts[n+3] = Mth.clamp(severity,1,3);
            tag.putIntArray("Cuts",cuts);
        }
        if (Math.abs(local.x) > variant.wingRoot() && local.z > variant.wingBack()) {
            String side = local.x > 0 ? "Left" : "Right";
            int limit = variant.wingStrength();
            tag.putInt(side, severity >= TEAR ? limit : Math.min(tag.getInt(side)+severity,limit));
        } else {
            tag.putInt("Points",Math.min(damagePoints()+severity,variant.geran() ? BURN : FAILURE));
        }
        // The fall follows the hit that brought the aircraft down.
        if (!shotDown()) tag.putLong("Hit",BlockPos.asLong((int)Math.round(local.x*256),
                (int)Math.round(local.y*256),(int)Math.round(local.z*256)));
        int torn = torn();
        entityData.set(DAMAGE,tag);
        if (torn != torn()) {
            refreshHull();
            level().playSound(null,point.x,point.y,point.z,KvnMod.HORNET_PANEL.near().get(),
                    SoundSource.NEUTRAL,1.3f,.7f);
        }
    }

    /** Flight bits of fall.rs. Both sides read the pattern that the server chose. */
    int fallMask() {
        if (!shotDown()) return 0;
        var old = entityData.get(DAMAGE);
        int fall = old.getInt("Fall");
        if (fall != 0 || level().isClientSide) return fall;
        Vec3 hit = new Vec3(0, 0, -1);
        if (old.contains("Hit")) {
            long at = old.getLong("Hit");
            hit = new Vec3(BlockPos.getX(at), BlockPos.getY(at), BlockPos.getZ(at)).scale(1./256);
        }
        int torn = torn();
        int lost = torn == 1 ? 1 : torn == 2 ? -1 : 0;
        boolean wing = Math.abs(hit.x) > variant.wingRoot() && hit.z > variant.wingBack();
        fall = FallPattern.choose(hit, lost, wing, -.4*variant.extents().z, getDeltaMovement().length()*20, random);
        setFall(fall);
        return fall;
    }

    private void setFall(int fall) {
        var tag = entityData.get(DAMAGE).copy();
        tag.putInt("Fall", fall);
        entityData.set(DAMAGE, tag);
    }

    /** Takes a practice target down at its cruising speed. Without a pattern, half of them lose a wing. */
    void shootDown(FallPattern pattern) {
        if (!(level() instanceof ServerLevel) || !isAlive() || shotDown()) return;
        var tag = entityData.get(DAMAGE).copy();
        int fall = pattern == null ? FallPattern.random(random) : pattern.mask(random.nextBoolean(), random.nextInt(4));
        if (pattern == null && random.nextBoolean()) {
            boolean left = random.nextBoolean();
            tag.putInt(left ? "Left" : "Right", variant.wingStrength());
            fall = 0;
            tag.putLong("Hit", BlockPos.asLong(left ? 256 : -256, 0, 0));
        } else tag.putInt("Points", BURN);
        if (fall != 0) tag.putInt("Fall", fall);
        entityData.set(DAMAGE, tag);
        setDeltaMovement(getLookAngle().scale(variant == WingVariant.GERAN_4 ? 4 : variant.geran() ? 2.1 : 1.5));
        refreshHull();
        fail();
    }

    private void fail() {
        entityData.set(POWER,0);
        clearCourse();
        cruiseDirection = null;
    }

    void puncture(Vec3 point, int severity) {
        if (!(level() instanceof ServerLevel server) || !isAlive() || isInvulnerable() || downed()) return;
        recordCut(point,severity);
        if (damagePoints()>=FAILURE) {
            shatter();
            return;
        }
        if (burning()) {
            fail();
            if (downed() && flightTicks() < 0) breakApart(server, HornetBurst.Damage.WRECK);
        }
        server.playSound(null,point.x,point.y,point.z,KvnMod.AIRFRAME_HIT.near().get(),
                SoundSource.NEUTRAL,.72f,1.09f-.06f*severity);
    }

    void shatter() {
        if (!(level() instanceof ServerLevel server) || !isAlive()) return;
        if (variant.geran()) {
            puncture(position().add(0, variant.pivot(), 0), 4);
            return;
        }
        breakApart(server, HornetBurst.Damage.BLAST);
    }

    void breakApart(ServerLevel server, HornetBurst.Damage damage) {
        var burst = HornetBurst.of(this, damage);
        burst.send(server, this);
        FlightControl.crashed(server,this);
        discard();
        if (burst.wreck()) GeranWreck.leave(server, this, burst);
    }

    @Override protected void detonate(ServerLevel server,int slot,Vec3 point,Entity attacker) {
        if (!isAlive()) return;
        breakApart(server, HornetBurst.Damage.BLAST);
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
        long release = level().getGameTime() + startTicks();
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
        double age = Math.clamp(startTicks() + flightTicks(), 0, startTicks());
        if (variant.jet()) {
            // Starter, light-up and run-up come from the engine model of the flight core.
            if (!flight.spool(this)) com.mojang.logging.LogUtils.getLogger().error("Invalid engine state for {}", getUUID());
            syncRotors();
            FlightNoise.engines(this);
            return;
        }
        if (variant.geran()) {
            // The engine catches, reaches its flying revs and holds them,
            // so the booster always fires on a running engine.
            flight.out[12] = geranRpm(age);
            flight.out[38] = (flight.out[38] + flight.out[12] / 1200 * Mth.TWO_PI) % Mth.TWO_PI;
            syncRotors();
            FlightNoise.engines(this);
            return;
        }
        flight.out[12] = 4120 * age / START_TICKS;
        flight.out[38] = (age * flight.out[12] / 2400 % 1) * Mth.TWO_PI;
        syncRotors();
        FlightNoise.engines(this);
    }

    private static double geranRpm(double age) {
        double crank = Math.clamp(age / 6, 0, 1), run = Math.clamp((age - 6) / 34, 0, 1);
        return 420 * crank + 6380 * run * run * (3 - 2 * run);
    }

    // Full scale of the three engine slots, max_rpm of the flight preset.
    private static final float JET_SCALE = 8800;
    // Revs and fuel of turbine.rs at the initial 65% throttle.
    private static final float CRUISE_REVS = .764f, CRUISE_FUEL = .718f;

    /** Shaft speed of the turbojet as a share of full throttle. */
    public float jetRevs() { return Math.min(1, rotorRpm(0) / JET_SCALE); }
    /** 0 is a dark engine, 1 a steady flame. */
    public float jetFlame() { return Math.min(1, rotorRpm(1) / JET_SCALE); }
    public float jetFuel() { return Math.min(1, rotorRpm(2) / JET_SCALE); }

    void cruisingJet(double[] state) {
        state[12] = CRUISE_REVS * JET_SCALE;
        state[13] = JET_SCALE;
        state[14] = CRUISE_FUEL * JET_SCALE;
    }

    /** A jet without a flame keeps turning in the airflow but no longer roars. The starter is heard on the rail. */
    public float audible(float rpm) { return variant.jet() && flightTicks() >= 0 ? rpm * jetFlame() : rpm; }

    public int startTicks() { return variant.geran() ? GERAN_START_TICKS : START_TICKS; }

    public long flightTicks() {
        return awaitingStart() ? -startTicks() : level().getGameTime() - entityData.get(START);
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
        int setting = hasCourse() || cruiseDirection != null ? power() : 65;
        cruiseDirection = null;
        super.connect(player);
        settingInput = 0;
        if (!damaged()) entityData.set(POWER, awaitingStart() ? 0 : setting);
    }

    @Override protected void disconnect() {
        entityData.set(OPTICS, 0);
        settingInput = 0;
        // Closing the laptop before release leaves the aircraft on its cradle.
        if (flightTicks() <= 0 && launcher != null && ((ServerLevel)level()).getEntity(launcher) instanceof Launcher frame
                && !frame.loaded() && position().distanceToSqr(frame.mountedPosition(this)) < .04) {
            frame.returnToFrame(variant);
            discard();
            return;
        }
        if (flightTicks() >= 0 && launcher != null && !damaged() && !netted() && signal() && ownerAvailable()) {
            // Preserve the actual direction of travel, including the vertical component.
            // A commanded waypoint takes precedence over this fallback heading.
            Vec3 travel = getDeltaMovement();
            cruiseDirection = (travel.lengthSqr() > .0001 ? travel : getLookAngle()).normalize();
            return;
        }
        cruiseDirection = null;
        if (damaged() || !hasCourse()) super.disconnect();
    }

    @Override void controls(FlightControl.Keys packet) {
        super.controls(packet);
        if (!hasObservationCamera() || downed()) return;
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

    void setOptics(ServerPlayer player, int angles) {
        if (variant.geran() && controlledBy(player) && available(player) && !downed())
            entityData.set(OPTICS, angles);
    }

    public static int packOptics(Quaternionf local) {
        var ray = local.transformPositiveZ(new Vector3f());
        int yaw = (int)Math.round(Math.atan2(ray.x, ray.z) * 10000);
        int pitch = (int)Math.round(-Math.atan2(ray.y, Math.hypot(ray.x, ray.z)) * 10000);
        return (yaw << 16) | (pitch & 0xffff);
    }

    public static Quaternionf unpackOptics(int angles) {
        return new Quaternionf().rotationY((short)(angles >>> 16) * .0001f)
                .rotateX(Math.clamp((int)(short)angles, -15708, 15708) * .0001f);
    }

    public Quaternionf optics(float partial) {
        if (!level().isClientSide) return unpackOptics(entityData.get(OPTICS));
        return unpackOptics(previousOptics).slerp(unpackOptics(currentOptics), partial);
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
                && SkyRadar.clearSight(this, eye, point);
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

    public float elevonAngle(float partial) {
        if (!variant.geran() || flightTicks() < 7) return 0;
        float position = level().isClientSide ? Mth.lerp(partial, (float)lastElevon, elevon)
                : entityData.get(ELEVON);
        return position * (24f * Mth.DEG_TO_RAD / 127f);
    }

    @Override public void tick() {
        if (level().isClientSide) {
            if (variant.geran()) {
                previousOptics = currentOptics;
                currentOptics = entityData.get(OPTICS);
            }
            lastAileron = aileron;
            aileron = entityData.get(AILERON);
            lastElevon = elevon;
            elevon = entityData.get(ELEVON);
            lastSway = sway;
            sway = entityData.get(GUST) / 127f;
        }
        if (level() instanceof ServerLevel server && flightTicks()==0 && boostPower(0)>0) {
            server.playSound(null,getX(),getY()+variant.pivot(),getZ(),KvnMod.GERAN_BOOSTER.near().get(),
                    SoundSource.BLOCKS,1.0f,1.0f);
        }
        super.tick();
    }

    // The synced setting selects speed on Lancet and Bulava, and throttle on Hornet.
    double pilotSetting(int direction, FlightControl.Keys keys) {
        if (keys != null && keys.analog()) return (keys.throttleStick() + 1) * .5;
        return Mth.clamp(power() + 2 * direction, 0, 100) * .01;
    }

    @Override protected void command(double[] input, boolean connected, FlightControl.Keys keys) {
        if (burning() || downed()) connected = false;
        // With the laptop closed, keep the heading towards the mark. Once it is passed
        // or lost, fly on from there instead of turning back to the heading at closing.
        if (cruiseDirection != null && hasCourse() && getDeltaMovement().lengthSqr() > .0001)
            cruiseDirection = getDeltaMovement().normalize();
        if (damaged() || !connected && !ownerAvailable()
                || entityData.get(TARGET) != -1 && !canLock(lockedTarget())) clearCourse();
        if (!connected || tickCount - lastInput > 5) {
            pitchInput = rollInput = 0;
            yawInput = settingInput = 0;
        }
        if (connected || damaged() || netted() || burning() || !signal() || !ownerAvailable())
            cruiseDirection = null;
        boolean powered = connected || hasCourse() || cruiseDirection != null;
        input[3] = powered ? 1 : 0;
        input[15] = powered ? pilotSetting(settingInput, keys) : 0;
        input[16] += pitchInput;
        input[17] += yawInput;
        input[18] += rollInput;
        if (!hasCourse()) {
            input[25] = cruiseDirection == null ? 0 : 3;
            if (cruiseDirection != null) {
                input[26] = cruiseDirection.x * 128;
                input[27] = cruiseDirection.y * 128;
                input[28] = cruiseDirection.z * 128;
            }
        }
    }

    @Override protected void afterFlight(double[] state) {
        // The blades are checked after this. What the impact itself breaks must not disarm the warhead.
        falling = downed();
        // Use the simulation's changing wind, excluding the steady drift already
        // included in the flight path. Observers receive the same gust as the pilot.
        double side = crosswind();
        if (flightTicks() <= 7) meanWind = side;
        meanWind += (side-meanWind)*.052;
        double gust = (side-meanWind)*1.35 + state[24]*2.4 + state[25]*.85;
        double fade = Math.clamp((flightTicks()-7)/10., 0, 1);
        if (variant.geran()) sway = 0;
        else sway += (float) (fade * Math.tanh(gust) - sway) * .24f;
        entityData.set(GUST,(byte)Math.round(127 * sway));
        entityData.set(AILERON, (byte)Math.round(127 * Mth.clamp(state[62], -1., 1.)));
        if (variant.geran()) entityData.set(ELEVON, (byte)Math.round(127 * Mth.clamp(state[63], -1., 1.)));
        if (state[46] != 0) clearCourse();
    }

    @Override protected void afterMove(Airframe hull, Vec3 travel, Vec3 velocity) {
        if (falling) {
            if (horizontalCollision || verticalCollision || onGround() || hull.hitsEntity(this, travel))
                breakApart((ServerLevel) level(), HornetBurst.Damage.WRECK);
        } else if (horizontalCollision || verticalCollision || hull.hitsEntity(this, travel)) {
            detonate((ServerLevel) level(), 0, position().add(0,variant.pivot(),0), null);
        }
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.put("HornetDamage",entityData.get(DAMAGE).copy());
        tag.putLong("Start", entityData.get(START));
        if (launcher != null) tag.putUUID("Launcher", launcher);
        if (cruiseDirection != null && !damaged()) {
            tag.putDouble("CruiseX", cruiseDirection.x);
            tag.putDouble("CruiseY", cruiseDirection.y);
            tag.putDouble("CruiseZ", cruiseDirection.z);
            tag.putInt("Throttle", power());
        }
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
        int points=damage.getInt("Points");
        entityData.set(DAMAGE,length%4==0 && length<=MAX_HOLES*4 && points>=0 && points<FAILURE
                && FallPattern.valid(damage.getInt("Fall")) ? damage.copy() : new CompoundTag());
        clearCourse();
        entityData.set(START, tag.getLong("Start"));
        if (tag.hasUUID("Launcher")) launcher = tag.getUUID("Launcher");
        cruiseDirection = null;
        if (tag.contains("CruiseX") && launcher != null && !damaged() && flightTicks() >= 0) {
            Vec3 travel = new Vec3(tag.getDouble("CruiseX"),tag.getDouble("CruiseY"),tag.getDouble("CruiseZ"));
            if (Double.isFinite(travel.lengthSqr()) && travel.lengthSqr() > .0001) {
                cruiseDirection = travel.normalize();
                entityData.set(POWER, Mth.clamp(tag.getInt("Throttle"),0,100));
            }
        }
        if (tag.contains("PointX") && !damaged()) {
            setWaypoint(new Vec3(tag.getDouble("PointX"), tag.getDouble("PointY"), tag.getDouble("PointZ")));
            entityData.set(POWER, Mth.clamp(tag.getInt("Throttle"),0,100));
        }
        if (!tag.contains("NetQw")) updateRotation();
    }
}
