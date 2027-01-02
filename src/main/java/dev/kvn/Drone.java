package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Optional;
import java.util.UUID;

public class Drone extends Entity {
    private static final double IMPACT_SPEED = 0.50; // blocks per tick
    /** How often the charge of a shot-down drone does not go off on the ground. */
    static final double DUD_CHANCE = .1;
    private UUID owner;
    private ServerPlayer pilot;
    private boolean holdingThrottle;
    public static final float SCALE = 2f / 3f;
    protected static final EntityDataAccessor<Quaternionf> ROTATION =
            SynchedEntityData.defineId(Drone.class, EntityDataSerializers.QUATERNION);
    protected static final EntityDataAccessor<Integer> POWER =
            SynchedEntityData.defineId(Drone.class, EntityDataSerializers.INT);
    private Quaternionf previous = new Quaternionf(), current = new Quaternionf();
    private int powerChange, turn;
    private float pitchDelta, rollDelta;
    private static final EntityDataAccessor<Long> ROTOR = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Integer> BROKEN_ROTORS = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> NETTED = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Optional<BlockPos>> ANCHOR =
            SynchedEntityData.defineId(Drone.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);
    private static final EntityDataAccessor<Direction> OUTLET = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.DIRECTION);
    private static final EntityDataAccessor<Integer> REMAINING = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.INT);
    private int fiberMeters;
    private static final EntityDataAccessor<Optional<BlockPos>> CUT =
            SynchedEntityData.defineId(Drone.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);
    dev.kvn.client.FiberLine serverFiber;
    private boolean cutFall;
    public Optional<BlockPos> fiberCut() { return entityData.get(CUT); }
    private double paidOut;
    private static final EntityDataAccessor<Integer> WINDING = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.INT);
    // Prediction must distinguish the initial throttle setting from a released W key.
    private static final EntityDataAccessor<Boolean> KEYBOARD_THROTTLE =
            SynchedEntityData.defineId(Drone.class, EntityDataSerializers.BOOLEAN);
    public static final int JAM_DEGREES = 720;
    private float cableYaw, cablePitch, cableRoll;
    private int lastShotId, lastShotTick = -1;
    /** Lost control to a round while it was in the air. */
    private boolean shot;
    private Boolean dud;
    private int locatorTicks = -1;
    protected int lastInput;
    private Vec3 target;
    private float lastYaw, lastPitch;
    private int steps;

    public Drone(EntityType<? extends Drone> type, Level level) {
        super(type, level);
    }

    void place(Player player, Vec3 base) {
        place(player, base, player.getYRot());
    }

    void place(Player player, Vec3 base, float yaw) {
        owner = player.getUUID();
        moveTo(base.x, base.y, base.z, yaw, 12);
        levelFrame();
    }

    @Override
    public ItemStack getPickResult() {
        return new ItemStack(KvnMod.DRONE_ITEM.get());
    }

    /** Marks aircraft spawned for target practice, including those already shot down. */
    static final String TARGET_TAG = "kvn_target";
    private boolean hanging;

    /** Hang in the air under power, without a pilot, until damage takes the aircraft down. */
    void hang(Vec3 base, float yaw) {
        moveTo(base.x, base.y, base.z, yaw, 0);
        levelFrame();
        addTag(TARGET_TAG);
        hanging = true;
        runEngines();
    }

    boolean hanging() { return hanging; }

    private boolean holdPosition() {
        if (!hanging) return false;
        if (pilot != null || lostControl()) {
            // The flight model takes over with the engines at their current speed.
            if (pilot != null) removeTag(TARGET_TAG);
            hanging = false;
            flight.restore = true;
            return false;
        }
        setDeltaMovement(Vec3.ZERO);
        setOnGround(false);
        runEngines();
        refreshHull();
        FlightNoise.engines(this);
        return true;
    }

    // Typical cruise or hover speed for each flight preset, in the order of flightModel().
    private static final int[] TARGET_RPM = {6000, 5400, 7800, 8000, 7500, 7000};

    private void runEngines() {
        entityData.set(POWER, this instanceof Hornet ? 65 : 50);
        int rpm = TARGET_RPM[flightModel()];
        for (int i = 0; i < (this instanceof Hornet ? 1 : 4); i++) {
            flight.out[12 + i] = brokenRotor(i) ? 0 : rpm;
            flight.out[38 + i] = (flight.out[38 + i] + flight.out[12 + i] * Mth.TWO_PI / 1200) % Mth.TWO_PI;
        }
        if (this instanceof Hornet wing && wing.variant().jet()) wing.cruisingJet(flight.out);
        syncRotors();
    }

    boolean available(ServerPlayer player) {
        return !netted() && level() == player.level() && (owner == null || owner.equals(player.getUUID()));
    }

    boolean controlledBy(Entity player) {
        return pilot == player;
    }

    Player operator() {
        return owner==null ? null : level().getPlayerByUUID(owner);
    }

    // Chuyka receives Swift's video while the X4 is installed, even before takeoff.
    public boolean analogVideo() {
        return this instanceof Swift && isAlive() && !netted() && signal();
    }

    int videoChannel() {
        return ChuykaScan.channel(getUUID().hashCode());
    }

    boolean alliedTo(Player observer) {
        if (owner == null) return false;
        var operator = level().getPlayerByUUID(owner);
        return owner.equals(observer.getUUID()) || operator != null && observer.isAlliedTo(operator);
    }

    protected boolean ownerAvailable() {
        return owner != null && level().getPlayerByUUID(owner) instanceof ServerPlayer player
                && player.isAlive() && !player.isSpectator() && available(player);
    }

    protected boolean canService(Player player) {
        return !cutFall && pilot == null && (!damaged() || onGround()) && (owner == null || owner.equals(player.getUUID()));
    }

    void connect(ServerPlayer player) {
        locatorTicks = -1;
        boolean resume = getType() == KvnMod.FLYING_DRONE.get() && !lostControl()
                && (holdingThrottle || pilot == player);
        holdingThrottle = false;
        owner = player.getUUID();
        pilot = player;
        resetInput();
        entityData.set(KEYBOARD_THROTTLE, false);
        if (!resume) {
            entityData.set(POWER, lostControl() ? 0 : 50);
        }
        lastInput = tickCount;
    }

    void steer(ServerPlayer player, int power, int yaw, float pitch, float roll) {
        if (pilot != player || !Float.isFinite(roll) || !Float.isFinite(pitch)) return;
        lastInput = tickCount;
        if (damaged()) return;
        powerChange = Integer.signum(power);
        turn = Integer.signum(yaw);
        pitchDelta = Mth.clamp(pitchDelta + pitch, -180, 180);
        rollDelta = Mth.clamp(rollDelta + roll, -180, 180);
    }

    private void resetInput() {
        powerChange = turn = 0;
        sticks = null;
        pitchDelta = rollDelta = 0;
    }

    private void levelFrame() {
        entityData.set(ROTATION, new Quaternionf().rotationY(-getYRot() * Mth.DEG_TO_RAD));
    }

    public Quaternionf orientation(float partial) {
        return level().isClientSide ? new Quaternionf(previous).slerp(current, partial) : new Quaternionf(entityData.get(ROTATION));
    }

    public int power() {
        return entityData.get(POWER);
    }

    public boolean brokenRotor(int index) {
        return (entityData.get(BROKEN_ROTORS) & (1 << index)) != 0;
    }

    public Optional<BlockPos> cableAnchor() { return entityData.get(ANCHOR); }
    public int remainingFiber() { return entityData.get(REMAINING); }
    public Vec3 fiberOutlet() { return FiberModem.outlet(cableAnchor().orElseThrow(), entityData.get(OUTLET)); }

    void attachFiber(ServerPlayer player, BlockPos pos, Direction facing, int meters, double initial) {
        owner = player.getUUID();
        entityData.set(ANCHOR, Optional.of(pos.immutable()));
        entityData.set(CUT, Optional.empty());
        entityData.set(OUTLET, facing);
        fiberMeters = meters;
        paidOut = initial;
        entityData.set(REMAINING, Mth.ceil(meters - initial));
    }

    private FiberModem.Port port() {
        BlockPos pos = cableAnchor().orElse(null);
        return pos != null && level().hasChunkAt(pos) && level().getBlockEntity(pos) instanceof FiberModem.Port port
                && port.matches(this) ? port : null;
    }

    // Pairing a controller is allowed before wiring. Starting a live session requires the socket.
    boolean signal() {
        return flight.battery > 0 && (getType() != KvnMod.FLYING_DRONE.get() || port() != null);
    }

    void loadCharge(ItemStack stack) {
        double charge = StackData.read(stack).getDouble("Charge");
        flight.battery = StackData.contains(stack, "Charge") && Double.isFinite(charge)
                ? Mth.clamp(charge, 0., 1.) : 1;
    }

    boolean checkSignal(ServerPlayer player) {
        if (signal()) return true;
        player.displayClientMessage(Component.translatable(flight.battery <= 0 ? "kvn.flight.depleted" : this instanceof Swift
                ? "kvn.swift.no_battery" : "hint.kvn.fiber"), true);
        return false;
    }

    void clearFiber() {
        serverFiber=null;
        if (holdingThrottle) disconnect();
        entityData.set(ANCHOR, Optional.empty());
        entityData.set(REMAINING, 0);
        entityData.set(WINDING, 0);
        cableYaw = cablePitch = cableRoll = 0;
        paidOut = 0;
        fiberMeters = 0;
    }

    private void payOut(Vec3 travel) {
        if (cableAnchor().isEmpty()) return;
        paidOut = Math.max(paidOut + travel.length(), position().distanceTo(fiberOutlet()));
        entityData.set(REMAINING, Mth.ceil(Math.max(0, fiberMeters - paidOut)));
        if (paidOut < fiberMeters) return;
        dropLink("kvn.fiber.empty");
    }

    void cutFiber(Vec3 point) {
        if (cableAnchor().isEmpty()) return;
        cutFall=!onGround();
        entityData.set(CUT,Optional.of(BlockPos.containing(point)));
        dropLink("kvn.fiber.cut");
        disconnect();
    }

    private void dropLink(String message) {
        var port = port();
        if (port != null) port.release();
        clearFiber();
        if (pilot != null) {
            FlightControl.stop(VideoDevice.controls(pilot), level());
            pilot.displayClientMessage(Component.translatable(message), true);
            armLocator();
            pilot = null;
            disconnect();
        }
        level().playSound(null, blockPosition(), SoundEvents.ITEM_BREAK, SoundSource.NEUTRAL, 1, 1);
    }

    @Override public void remove(RemovalReason reason) {
        if (reason.shouldDestroy() && !level().isClientSide && cableAnchor().isPresent()) {
            var port = port();
            if (port != null) port.release();
        }
        flight.close();
        super.remove(reason);
    }

    public int winding() { return entityData.get(WINDING); }
    public boolean tangled() { return Math.abs(winding()) >= JAM_DEGREES; }

    public int cableRotor() { return winding() < 0 ? 0 : 2; }

    public boolean damaged() {
        return netted() || entityData.get(BROKEN_ROTORS) != 0 || tangled();
    }

    protected boolean lostControl() {
        return damaged();
    }

    protected int brokenRotors() {
        return entityData.get(BROKEN_ROTORS);
    }

    public boolean netted() {
        return entityData.get(NETTED);
    }

    void catchInNet(Vec3 impact, Vec3 incoming) {
        entityData.set(NETTED, true);
        resetInput();
        entityData.set(POWER, 0);
        Vec3 arm = impact.subtract(new Airframe(this, 1).bounds().getCenter());
        Vec3 v = getDeltaMovement();
        var result = new double[6];
        var q = entityData.get(ROTATION);
        FlightPhysics.catchNet(new double[]{
                v.x, v.y, v.z, incoming.x, incoming.y, incoming.z, arm.x, arm.y, arm.z,
                flightModel(),
                this instanceof Swift s && s.payload().getItem() instanceof Swift.Pod pod ? pod.mass : 0,
                this instanceof Mavic m ? m.layout() : -1,
                q.x, q.y, q.z, q.w, flight.out[6], flight.out[7], flight.out[8]
        }, result);
        var spin = FlightPhysics.spin(result);
        flight.out[6] = spin.x; flight.out[7] = spin.y; flight.out[8] = spin.z;
        flight.restore = true;
        setDeltaMovement(FlightPhysics.velocity(result));
        hasImpulse = true;
    }

    private void windCable(double[] step) {
        if (cableAnchor().isEmpty() || tangled() || netted()) return;
        cableYaw -= (float) step[49];
        cablePitch += (float) step[48];
        cableRoll += (float) step[50];
        float twist = Math.abs(cableYaw) > Math.abs(cablePitch) ? cableYaw : cablePitch;
        if (Math.abs(cableRoll) > Math.abs(twist)) twist = cableRoll;
        entityData.set(WINDING, Mth.clamp((int)(twist / 5) * 5, -JAM_DEGREES, JAM_DEGREES));
        if (tangled()) {
            stall();
            level().playSound(null, blockPosition(), SoundEvents.FISHING_BOBBER_RETRIEVE, SoundSource.NEUTRAL, 1, 0.55f);
        }
    }

    @Override
    protected AABB makeBoundingBox() {
        return new Airframe.Target(this, super.makeBoundingBox());
    }

    @Override public boolean canBeCollidedWith() { return isAlive(); }

    final void refreshHull() {
        if (!isRemoved()) setBoundingBox(new ModelBounds(new Airframe(this,1).boxes(),true));
    }

    boolean fits() {
        var hull=new ModelBounds(new Airframe(this,1).boxes(),true);
        if (!hull.fits(this)) return false;
        setBoundingBox(hull);
        return true;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (!(level() instanceof ServerLevel server) || isRemoved() || isInvulnerableTo(source)
                || source.is(DamageTypeTags.IS_EXPLOSION) || amount <= 0) return false;
        Airframe.Hit hit;
        if (source.getDirectEntity() instanceof Projectile shot) {
            // TaCZ applies normal and armour-piercing damage separately for the same bullet.
            if (lastShotTick == tickCount && lastShotId == shot.getId()) return true;
            Vec3 start = shot.position();
            hit = new Airframe(this, 1).pick(this, start, start.add(shot.getDeltaMovement()));
            if (hit == null) return false;
            lastShotId = shot.getId();
            lastShotTick = tickCount;
        } else if (source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity() instanceof Player player) {
            Vec3 end = player.pick(player.entityInteractionRange(), 1, false).getLocation();
            hit = new Airframe(this, 1).pick(this, player.getEyePosition(), end);
            if (hit == null) return false;
        } else return false;

        if (this instanceof Hornet hornet && hornet.impact(hit, source, amount)) return true;
        var part = hit.box();
        if (part.part == OrientedBox.Part.POD) {
            detonate(server, part.index, hit.point(), source.getEntity());
        } else if (part.part == OrientedBox.Part.BLADE) {
            breakRotor(part.index);
            shot |= lostControl() && !onGround();
            Vec3 p = hit.point();
            if (!(this instanceof Hornet))
                server.sendParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 12, 0.06, 0.04, 0.06, 0.13);
            server.playSound(null, p.x, p.y, p.z, KvnMod.AIRFRAME_HIT.near().get(), SoundSource.NEUTRAL, .64f, 1.34f);
        }
        return true;
    }

    /** Drawn once for every drone. A charge that failed on the ground needs a direct hit to go off. */
    final boolean dud() {
        if (dud == null) dud = random.nextDouble() < DUD_CHANCE;
        return dud;
    }

    final void setDud(boolean dud) { this.dud = dud; }

    final boolean spent() { return shot && dud(); }

    /** A shot-down multirotor has come down. Its charge needs no speed for that. */
    final boolean crashed() { return shot && (onGround() || horizontalCollision || verticalCollision); }

    private void breakRotor(int index) {
        if (brokenRotor(index)) return;
        entityData.set(BROKEN_ROTORS, entityData.get(BROKEN_ROTORS) | (1 << index));
        if (this instanceof Hornet) refreshHull();
        if (lostControl()) stall();
    }

    private void stall() {
        resetInput();
        entityData.set(POWER, 0);
        // Failed rotors lose their own thrust in Rust. Remaining rotors coast down.
    }

    public float rotorAngle(float partial) { return rotorAngle(0, partial); }

    public float rotorAngle(int index, float partial) {
        return level().isClientSide ? phase[index] + rotorStep[index] * partial : (float) flight.out[38 + index];
    }

    public float noseAngle() {
        float vertical = current.transform(new Vector3f(0, 0, 1)).y;
        return (float) Math.toDegrees(Math.asin(Mth.clamp(-vertical, -1f, 1f)));
    }

    public boolean atCrashSpeed() {
        return getDeltaMovement().lengthSqr() >= IMPACT_SPEED * IMPACT_SPEED;
    }

    protected void disconnect() {
        holdingThrottle = false;
        entityData.set(POWER, 0);
    }

    // The onboard locator needs battery power, not a working radio or fibre link.
    // Only arm it after an actual pilot has disconnected.
    private void armLocator() {
        if (getType() == KvnMod.FLYING_DRONE.get() || this instanceof Swift) locatorTicks = 40;
    }

    boolean locating() { return locatorTicks >= 0; }

    private void tickLocator() {
        if (!locating()) return;
        if (pilot != null || flight.battery <= 0 || this instanceof Swift swift && swift.battery().isEmpty()) {
            locatorTicks = -1;
        } else if (--locatorTicks <= 0) {
            locatorTicks = 60;
            if (!isSilent()) level().playSound(null, getX(), getY(.5), getZ(), KvnMod.LOCATOR.near().get(),
                    SoundSource.NEUTRAL, .77f, 1f);
        }
    }

    private void updatePilot() {
        if (pilot == null) {
            if (holdingThrottle && (damaged() || !ownerAvailable() || !signal())) disconnect();
            return;
        }
        var radio = VideoDevice.controls(pilot);
        boolean linked = FlightControl.linked(radio, this);
        boolean valid = pilot.isAlive() && !pilot.isRemoved() && pilot.level() == level()
                && available(pilot) && signal() && tickCount - lastInput <= 40;
        if (valid && linked) return;

        if (linked) {
            if (this instanceof Swift swift) swift.linkLost(pilot);
            FlightControl.stop(radio, level());
            pilot.displayClientMessage(Component.translatable("kvn.link.lost"), true);
        }
        // Closing or putting away the TX12 releases the sticks, not the motors.
        // Actual link failure, cable loss and other aircraft keep their own failsafes.
        holdingThrottle = valid && !pilot.isSpectator() && !damaged() && getType() == KvnMod.FLYING_DRONE.get();
        armLocator();
        pilot = null;
        resetInput();
        if (!holdingThrottle) disconnect();
    }

    protected final NativeFlight flight = new NativeFlight();
    private FlightControl.Keys sticks;
    private double[] tickGeometry;
    private final float[] phase = new float[4], rotorStep = new float[4];
    private int lastFrame = -100, predictionTick = -100;
    private Quaternionf predictedRotation;
    private Vec3 predictedPosition, predictedVelocity = Vec3.ZERO;
    // Client ticks since the server's position last changed.
    private int targetAge;

    public double[] telemetry() { return flight.out; }
    public int defaultFlightMode() { return this instanceof Mavic ? 4 : 0; }

    int flightModel() {
        return this instanceof Mavic ? 1 : this instanceof Hornet wing ? wing.variant().model() : this instanceof Swift ? 3 : 0;
    }

    void controls(FlightControl.Keys packet) { sticks = packet; }

    boolean piloted() { return pilot != null; }

    void receive(float[] frame) {
        for (int i = 0; i < frame.length; i++) flight.out[i] = frame[i];
        lastFrame = tickCount;
    }

    // One lookahead tick from the last authoritative pose. Never send a pose
    // back to the server. Correction is blended in render space on client ticks.
    public void predict(FlightControl.Keys keys) {
        if (!level().isClientSide || tickCount - lastFrame > 4 || lostControl()
                || flight.out[29] == 0 || this instanceof Hornet h && h.flightTicks() < 0) return;
        Vec3 base = steps > 0 || targetAge > STALE_TICKS && target != null ? target : position();
        var synced = entityData.get(ROTATION);
        var result = flight.predict(this, keys, synced, base);
        if (result == null) return;
        predictedPosition = NativeFlight.vector(result, 31);
        predictedRotation = NativeFlight.attitude(result);
        predictedVelocity = NativeFlight.vector(result, 0).scale(.05);
        // Server updates do not arrive exactly once per client tick. Carry the
        // motion on through a gap, or the camera stops and then leaps ahead.
        if (targetAge > 0 && targetAge <= STALE_TICKS) {
            predictedPosition = predictedPosition.add(predictedVelocity.scale(targetAge));
            var turn = new Quaternionf(predictedRotation).mul(new Quaternionf(synced).conjugate());
            for (int i = 0; i < Math.min(targetAge, 2); i++) predictedRotation.premul(turn);
            predictedRotation.normalize();
        } else if (targetAge > STALE_TICKS) predictedVelocity = Vec3.ZERO;
        predictionTick = tickCount;
    }

    private static final int STALE_TICKS = 3;

    /** Share of the position error removed this tick. Update jitter is only eased out. */
    static double correction(double error, double speed) {
        double jitter = .25 + 3 * speed;
        return error > Math.max(8, 2 * jitter) ? 1 : .12 + .5 * Mth.clamp((error - jitter) / jitter, 0, 1);
    }

    private void updateClient() {
        long packed = entityData.get(ROTOR);
        float totalRpm = 0;
        for (int i = 0; i < 4; i++) {
            float end = ((packed >>> (i * 16)) & 255) * Mth.TWO_PI / 256;
            float rpm = ((packed >>> (i * 16 + 8)) & 255) * 80;
            // The jet keeps its flame and fuel flow in the slots after the only shaft.
            if (i == 0 || !(this instanceof Hornet)) totalRpm += rpm;
            float start = phase[i] + rotorStep[i];
            phase[i] = start % Mth.TWO_PI;
            float estimate = rpm * Mth.TWO_PI / 1200;
            rotorStep[i] = end - phase[i] + Mth.TWO_PI * Math.round((estimate - end + phase[i]) / Mth.TWO_PI);
        }
        previous = current;
        boolean predicted = tickCount - predictionTick <= 1 && predictedRotation != null && !lostControl();
        current = predicted ? new Quaternionf(current).slerp(predictedRotation, .72f) : entityData.get(ROTATION);
        yRotO = getYRot() - Mth.wrapDegrees(getYRot() - lastYaw);
        xRotO = lastPitch;
        lastYaw = getYRot();
        lastPitch = getXRot();
        if (predicted) {
            // Travel at the flight's own speed and blend in only the difference.
            Vec3 next = position().add(predictedVelocity);
            setPos(next.lerp(predictedPosition, correction(next.distanceTo(predictedPosition), predictedVelocity.length())));
            if (steps > 0) steps--;
        } else if (steps > 0) {
            setPos(position().lerp(target, 1f / steps--));
        }
        targetAge++;
        dev.kvn.client.DroneAudio.update(this, this instanceof Hornet wing ? wing.audible(totalRpm) : totalRpm * .25f);
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide) {
            updateClient();
            refreshHull();
            return;
        }
        BlockPos anchor = cableAnchor().orElse(null);
        if (anchor != null && level().hasChunkAt(anchor) && port() == null) clearFiber();
        updatePilot();
        if (isRemoved()) return;
        tickLocator();
        Vec3 velocity = getDeltaMovement();
        if (!Double.isFinite(velocity.lengthSqr()) || velocity.lengthSqr() > 100) {
            com.mojang.logging.LogUtils.getLogger().warn("Discarding invalid external velocity {} on {}", velocity, getUUID());
            setDeltaMovement(Vec3.ZERO);
            velocity = Vec3.ZERO;
        }
        if (holdPosition()) return;
        int refresh = this instanceof Hornet ? 5 : 10;
        // A hovering Mavic needs no terrain ahead and must not keep the world loaded for good.
        boolean travelling = this instanceof Mavic ? velocity.horizontalDistanceSqr() > .0025
                : !onGround() || velocity.y > 0;
        if (travelling && tickCount % refresh == 1) {
            DroneView.loadFlightPath(this, velocity);
        } else if (this instanceof Hornet && travelling) {
            DroneView.holdPosition(this);
        }
        // Pause the simulation with its momentum intact at unloaded chunk boundaries.
        if (!DroneView.ready(this, velocity)) {
            DroneView.loadFlightPath(this, velocity);
            return;
        }
        if (this instanceof Hornet h && h.flightTicks() < 0 && !netted()) {
            if (pilot == null && h.awaitingStart()) h.disconnect();
            if (!isRemoved()) h.idleOnRail();
            refreshHull();
            return;
        }
        boolean entityHits = this instanceof Hornet || !(this instanceof Mavic)
                && velocity.lengthSqr() >= IMPACT_SPEED * IMPACT_SPEED;
        var hull = flight.contacts.capture(this, velocity, position(), true);
        tickGeometry = flight.contacts.geometry();
        Vec3 next;
        try {
            next = flightVelocity(velocity, pilot != null || holdingThrottle);
        } finally {
            tickGeometry = null;
        }
        var state = flight.out;
        Vec3 position = NativeFlight.vector(state, 31);
        Vec3 travel = position.subtract(position());
        if (!entityHits && hull!=null && travel.lengthSqr()>1e-8) {
            double limit=hull.contactFraction(this,travel,true);
            if (limit<1) {
                travel=travel.scale(Math.max(0,limit-1e-5));
                position=position().add(travel);
                next=Vec3.ZERO;
                state[0]=state[1]=state[2]=0;
                state[31]=position.x;
                state[32]=position.y;
                state[33]=position.z;
            }
        }
        horizontalCollision = state[42] != 0;
        verticalCollision = state[43] != 0;
        setOnGround(state[44] != 0);
        setPos(position);
        setDeltaMovement(next);
        refreshHull();
        payOut(travel);
        if (cableAnchor().isPresent()) {
            if (serverFiber==null) serverFiber=new dev.kvn.client.FiberLine(fiberOutlet());
            serverFiber.update(level(),dev.kvn.client.FiberLine.port(position().add(0,SCALE*.5,0),orientation(1)));
        }
        if (cutFall && onGround() && !spent()) {
            detonate((ServerLevel)level(),0,position(),null);
            return;
        }
        checkInsideBlocks();
        if (netted()) {
            if (state[45] > 4.8) level().playSound(null, blockPosition(), SoundEvents.WOOL_FALL, SoundSource.NEUTRAL, .8f, .7f);
            return;
        }
        for (int i = 0; i < 4; i++) if (((int) state[51] & (1 << i)) != 0) breakRotor(i);
        if (pilot != null) FlightControl.instruments(pilot, this);
        afterMove(hull, travel, velocity);
        FlightNoise.engines(this);
    }

    protected double flightMass() { return 1.65; }

    double fpvThrottle(int direction, FlightControl.Keys keys) {
        if (keys != null && keys.analog()) return (keys.throttleStick() + 1) * .5;
        if (direction == 0 && !entityData.get(KEYBOARD_THROTTLE)) return power() * .01;
        // W and S change throttle by two percentage points per tick. Release drops one.
        int delta = direction == 0 ? -1 : 2 * direction;
        return Mth.clamp(power() + delta, 0, 100) * .01;
    }

    protected void command(double[] input, boolean powered, FlightControl.Keys keys) {
        if (!powered || lostControl()) return;
        if (!holdingThrottle) {
            if (keys != null && keys.analog()) entityData.set(KEYBOARD_THROTTLE, false);
            else if (powerChange != 0) entityData.set(KEYBOARD_THROTTLE, true);
            input[15] = fpvThrottle(powerChange, keys);
        }
        input[16] += pitchDelta / 18.;
        input[17] += turn;
        input[18] += rollDelta / 18.;
        pitchDelta = rollDelta = 0;
    }

    protected void afterFlight(double[] state) {
        windCable(state);
    }

    protected final Vec3 flightVelocity(Vec3 velocity, boolean connected) {
        if (tickCount - lastInput > 6) resetInput();
        flight.prepare(this, position(), velocity, entityData.get(ROTATION), connected && !lostControl(), sticks);
        command(flight.in, connected, sticks);
        if (lostControl()) flight.in[3] = 0;
        if (!flight.tick(tickGeometry)) {
            com.mojang.logging.LogUtils.getLogger().error("Invalid flight state for {}, disarming", getUUID());
            flight.close();
            java.util.Arrays.fill(flight.out, 0);
            flight.out[31] = getX(); flight.out[32] = getY(); flight.out[33] = getZ();
            resetInput();
            entityData.set(POWER, 0);
            if (!entityData.get(ROTATION).isFinite()) levelFrame();
            return Vec3.ZERO;
        }
        double[] state = flight.out;
        entityData.set(ROTATION, NativeFlight.attitude(state));
        entityData.set(POWER, (int) Math.round(state[47]));
        setYRot((float) state[10]);
        if (!(this instanceof Mavic)) setXRot((float) state[9]);
        syncRotors();
        afterFlight(state);
        return NativeFlight.vector(state, 0).scale(.05);
    }

    /** The synced speed of one rotor, in steps of 80 rpm. */
    final float rotorRpm(int index) {
        return ((entityData.get(ROTOR) >>> (index * 16 + 8)) & 255) * 80;
    }

    final void syncRotors() {
        double[] state = flight.out;
        long packed = 0;
        for (int i = 0; i < 4; i++) {
            long angle = Math.round(state[38 + i] * 256 / Mth.TWO_PI) & 255;
            long rpm = Math.min(255, Math.round(state[12 + i] / 80));
            packed |= (angle | rpm << 8) << (16 * i);
        }
        entityData.set(ROTOR, packed);
    }

    protected void afterMove(Airframe hull, Vec3 travel, Vec3 velocity) {
        boolean hardImpact = flight.out[45] >= IMPACT_SPEED * 20;
        if (spent()) return;
        if ((crashed() || hardImpact || (hull != null && velocity.lengthSqr() >= IMPACT_SPEED * IMPACT_SPEED && hull.hitsEntity(this, travel)))
                && level() instanceof ServerLevel server) {
            detonate(server, 0, position().add(0, 0.3, 0), null);
        }
    }

    protected void detonate(ServerLevel server, int slot, Vec3 point, Entity attacker) {
        FlightControl.crashed(server, this);
        FlightControl.broadcast(server, GrenadeBurst.droneImpact(server, this, point, Grenade.Kind.OFSP_25));
        discard();
        crashExplosion(server);
    }

    protected void crashExplosion(ServerLevel server) {
        // Both the sound and the volumetric flash come from the same client burst.
        blast(server,this,getX(),getY(.5),getZ(),getType()==KvnMod.FLYING_DRONE.get() ? 2f*GrenadeBurst.FPV_SCALE : 2f);
    }

    static void blast(ServerLevel server, Entity source, double x, double y, double z, float strength) {
        server.explode(source,null,null,x,y,z,strength,false,Level.ExplosionInteraction.BLOCK,
                false, ParticleTypes.SMOKE, ParticleTypes.LARGE_SMOKE,
                net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.EMPTY));
    }

    // Rotation-only packets reuse the current interpolation target in 1.21.1.
    @Override public double lerpTargetX() { return steps > 0 ? target.x : getX(); }
    @Override public double lerpTargetY() { return steps > 0 ? target.y : getY(); }
    @Override public double lerpTargetZ() { return steps > 0 ? target.z : getZ(); }

    @Override
    public void lerpTo(double x, double y, double z, float yaw, float pitch, int count) {
        // Position-only packets reuse getYRot/getXRot. Keep the full network angles here
        // and interpolate only when rendering, or the next packet can cut a turn short.
        setRot(yaw, pitch);
        if (steps > 0 && x == target.x && y == target.y && z == target.z) return;
        targetAge = 0;
        target = new Vec3(x, y, z);
        steps = Math.max(1, count);
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        if (level().isClientSide && distance < (SkyRadar.RANGE+12)*(SkyRadar.RANGE+12)
                && dev.kvn.client.SkyRangerClient.observing(getId())) return true;
        return super.shouldRenderAtSqrDistance(distance);
    }

    @Override
    public boolean isPickable() {
        return true;
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        var hit = Airframe.pick(player, 1);
        if (hit == null || hit.drone() != this) return InteractionResult.PASS;
        if (player.getItemInHand(hand).getItem() instanceof FiberSpool) {
            if (player instanceof ServerPlayer server) FiberSpool.select(server, player.getItemInHand(hand), this);
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (player.getItemInHand(hand).is(KvnMod.FPV_GOGGLES.get())) {
            if (player instanceof ServerPlayer serverPlayer) {
                FpvGoggles.pair(serverPlayer, player.getItemInHand(hand), this);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!level().isClientSide && canService(player)) {
            var packed = getPickResult();
            if (flight.battery < 1) StackData.update(packed, tag -> tag.putDouble("Charge", flight.battery));
            player.setItemInHand(hand, packed);
            var port = port();
            if (port != null) {
                var cable = port.release();
                if (!cable.isEmpty() && !player.addItem(cable)) player.drop(cable, false);
            }
            discard();
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(ROTATION, new Quaternionf());
        builder.define(POWER, 0);
        builder.define(ROTOR, 0L);
        builder.define(BROKEN_ROTORS, 0);
        builder.define(NETTED, false);
        builder.define(ANCHOR, Optional.empty());
        builder.define(CUT, Optional.empty());
        builder.define(OUTLET, Direction.NORTH);
        builder.define(REMAINING, 0);
        builder.define(WINDING, 0);
        builder.define(KEYBOARD_THROTTLE, false);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        cutFall=tag.getBoolean("FiberCutFall");
        shot=tag.getBoolean("Shot");
        dud=tag.contains("Dud") ? tag.getBoolean("Dud") : null;
        hanging=tag.getBoolean("Hanging");
        levelFrame();
        entityData.set(BROKEN_ROTORS, tag.getInt("BrokenRotors") & 15);
        entityData.set(NETTED, tag.getBoolean("Netted"));
        flight.close();
        flight.restore = true;
        flight.battery = tag.contains("Charge") && Double.isFinite(tag.getDouble("Charge"))
                ? Mth.clamp(tag.getDouble("Charge"), 0, 1) : 1;
        if (tag.contains("NetQw")) {
            entityData.set(ROTATION, new Quaternionf(tag.getFloat("NetQx"), tag.getFloat("NetQy"),
                    tag.getFloat("NetQz"), tag.getFloat("NetQw")).normalize());
            if (!entityData.get(ROTATION).isFinite()) levelFrame();
            for (int i = 0; i < 3; i++) {
                double rate = tag.getDouble("Spin" + "XYZ".charAt(i)) * 20;
                flight.out[6 + i] = Double.isFinite(rate) ? Mth.clamp(rate, -70, 70) : 0;
            }
            for (int i = 0; i < 4; i++) {
                double rpm = tag.getDouble("FlightRPM" + i);
                flight.out[12 + i] = Double.isFinite(rpm) ? Mth.clamp(rpm, 0, 20000) : 0;
            }
        }
        // Old saves had a decorative anchor at takeoff, with no modem or spool.
        int meters = tag.getInt("FiberMeters");
        double used = tag.getDouble("FiberUsed");
        if (getType() == KvnMod.FLYING_DRONE.get() && tag.contains("FiberAnchor")
                && !FiberSpool.spool(meters).isEmpty() && used >= 0 && used < meters) {
            entityData.set(ANCHOR, Optional.of(BlockPos.of(tag.getLong("FiberAnchor"))));
            entityData.set(OUTLET, Direction.from2DDataValue(tag.getInt("FiberFacing")));
            fiberMeters = meters;
            paidOut = used;
            entityData.set(REMAINING, Mth.ceil(meters - used));
            cableYaw = tag.getFloat("FiberYaw");
            cablePitch = tag.getFloat("FiberPitch");
            cableRoll = tag.getFloat("FiberRoll");
            entityData.set(WINDING, Mth.clamp(tag.getInt("FiberAngle"), -JAM_DEGREES, JAM_DEGREES));
        }
        if (tag.hasUUID("Owner")) owner = tag.getUUID("Owner");
        locatorTicks = -1;
        if (tag.getBoolean("Locator")) armLocator();
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        if (cutFall) tag.putBoolean("FiberCutFall",true);
        if (shot) tag.putBoolean("Shot",true);
        if (dud != null) tag.putBoolean("Dud",dud);
        if (hanging) tag.putBoolean("Hanging",true);
        if (netted()) tag.putBoolean("Netted", true);
        if (locating() || pilot != null && (this instanceof Swift || getType() == KvnMod.FLYING_DRONE.get()))
            tag.putBoolean("Locator", true);
        tag.putDouble("Charge", flight.battery);
        Quaternionf q = entityData.get(ROTATION);
        tag.putFloat("NetQx", q.x);
        tag.putFloat("NetQy", q.y);
        tag.putFloat("NetQz", q.z);
        tag.putFloat("NetQw", q.w);
        for (int i = 0; i < 3; i++) tag.putDouble("Spin" + "XYZ".charAt(i), flight.out[6 + i] / 20);
        for (int i = 0; i < 4; i++) tag.putDouble("FlightRPM" + i, flight.out[12 + i]);
        if (entityData.get(BROKEN_ROTORS) != 0) tag.putInt("BrokenRotors", entityData.get(BROKEN_ROTORS));
        cableAnchor().ifPresent(pos -> {
            tag.putLong("FiberAnchor", pos.asLong());
            tag.putInt("FiberFacing", entityData.get(OUTLET).get2DDataValue());
            tag.putInt("FiberMeters", fiberMeters);
            tag.putDouble("FiberUsed", paidOut);
            tag.putFloat("FiberYaw", cableYaw);
            tag.putFloat("FiberPitch", cablePitch);
            tag.putFloat("FiberRoll", cableRoll);
            tag.putInt("FiberAngle", winding());
        });
        if (owner != null) tag.putUUID("Owner", owner);
    }

}
