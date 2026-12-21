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
    private float yawRate, motorPower;
    private static final EntityDataAccessor<Float> ROTOR = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> BROKEN_ROTORS = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> NETTED = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Optional<BlockPos>> ANCHOR =
            SynchedEntityData.defineId(Drone.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);
    private static final EntityDataAccessor<Direction> OUTLET = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.DIRECTION);
    private static final EntityDataAccessor<Integer> REMAINING = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.INT);
    private int fiberMeters;
    private double paidOut;
    private static final EntityDataAccessor<Integer> WINDING = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.INT);
    public static final int JAM_DEGREES = 720;
    private float cableYaw, cablePitch, cableRoll;
    // Phase and interpolation step on the client, phase and motor power on the server.
    private final float[] rotorState = new float[2];
    private int lastShotId, lastShotTick = -1;
    protected int lastInput;
    private Vec3 target;
    private float lastYaw, lastPitch;
    private int steps;

    public Drone(EntityType<? extends Drone> type, Level level) {
        super(type, level);
    }

    void place(Player player, Vec3 base) {
        owner = player.getUUID();
        moveTo(base.x, base.y, base.z, player.getYRot(), 12);
        levelFrame();
    }

    @Override
    public ItemStack getPickResult() {
        return new ItemStack(KvnMod.DRONE_ITEM.get());
    }

    boolean available(ServerPlayer player) {
        return !netted() && level() == player.level() && (owner == null || owner.equals(player.getUUID()));
    }

    boolean controlledBy(Entity player) {
        return pilot == player;
    }

    // Mavic and fibre links never broadcast an interceptable video channel.
    public boolean analogVideo() {
        return isAlive() && !netted() && this instanceof Hornet hornet && hornet.flightTicks() >= 0;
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
        return pilot == null && (!damaged() || onGround()) && (owner == null || owner.equals(player.getUUID()));
    }

    void connect(ServerPlayer player) {
        boolean resume = getType() == KvnMod.FLYING_DRONE.get() && !lostControl()
                && (holdingThrottle || pilot == player);
        holdingThrottle = false;
        owner = player.getUUID();
        pilot = player;
        resetInput();
        if (!resume) {
            entityData.set(POWER, lostControl() ? 0 : 50);
            motorPower = power();
        }
        lastInput = tickCount;
    }

    void steer(ServerPlayer player, int power, int yaw, float pitch, float roll) {
        if (pilot != player || !Float.isFinite(roll) || !Float.isFinite(pitch)) return;
        lastInput = tickCount;
        if (damaged()) return;
        powerChange = Integer.signum(power);
        turn = Integer.signum(yaw);
        pitchDelta += pitch;
        rollDelta += roll;
    }

    private void resetInput() {
        powerChange = turn = 0;
        yawRate = 0;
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
        return getType() != KvnMod.FLYING_DRONE.get() || port() != null;
    }

    boolean checkSignal(ServerPlayer player) {
        if (signal()) return true;
        player.displayClientMessage(Component.translatable(this instanceof Swift
                ? "kvn.swift.no_battery" : "hint.kvn.fiber"), true);
        return false;
    }

    void clearFiber() {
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
        var port = port();
        if (port != null) port.release();
        clearFiber();
        if (pilot != null) {
            FlightControl.stop(VideoDevice.controls(pilot), level());
            pilot.displayClientMessage(Component.translatable("kvn.fiber.empty"), true);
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

    private Vec3 netSpin = Vec3.ZERO;
    private NetBody.Rest netRest;

    void catchInNet(Vec3 impact, Vec3 incoming) {
        if (this instanceof Mavic m && !lostControl()) {
            entityData.set(ROTATION, MavicCamera.body(m, getYRot(), 1));
        }
        entityData.set(NETTED, true);
        resetInput();
        motorPower = rotorState[1] = 0;
        entityData.set(POWER, 0);
        Vec3 arm = impact.subtract(new Airframe(this, 1).bounds().getCenter());
        Vec3 v = getDeltaMovement();
        var result = new double[6];
        FlightPhysics.catchNet(new double[]{
                v.x, v.y, v.z, incoming.x, incoming.y, incoming.z, arm.x, arm.y, arm.z
        }, result);
        netSpin = FlightPhysics.spin(result);
        setDeltaMovement(FlightPhysics.velocity(result));
        hasImpulse = true;
    }

    private void tumble(Vec3 velocity) {
        if (netRest != null && velocity.lengthSqr() == 0 && netSpin.lengthSqr() == 0 && netRest.unchanged(this)) return;
        var body = new NetBody(this, velocity, netSpin);
        netRest = body.rest;
        Vec3 travel = body.position.subtract(position());
        entityData.set(ROTATION, body.rotation);
        netSpin = body.spin;
        horizontalCollision = body.horizontal;
        verticalCollision = body.vertical;
        setOnGround(body.grounded);
        setPos(body.position);
        payOut(travel);
        setDeltaMovement(body.velocity);
        checkInsideBlocks();
        if (body.impact > .24) {
            level().playSound(null, blockPosition(), SoundEvents.WOOL_FALL, SoundSource.NEUTRAL, 0.8f, 0.7f);
        }
    }

    private void windCable(double[] step) {
        if (cableAnchor().isEmpty()) return;
        cableYaw = (float) step[12];
        cablePitch = (float) step[13];
        cableRoll = (float) step[14];
        entityData.set(WINDING, Mth.clamp((int) step[15], -JAM_DEGREES, JAM_DEGREES));
        if (tangled()) {
            stall(cableRotor());
            rotorState[1] = 0;
            level().playSound(null, blockPosition(), SoundEvents.FISHING_BOBBER_RETRIEVE, SoundSource.NEUTRAL, 1, 0.55f);
        }
    }

    @Override
    protected AABB makeBoundingBox() {
        return new Airframe.Target(this, super.makeBoundingBox());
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

        var part = hit.box();
        if (part.part == OrientedBox.Part.POD) {
            detonate(server, part.index, hit.point(), source.getEntity());
        } else if (part.part == OrientedBox.Part.BLADE) {
            breakRotor(part.index);
            Vec3 p = hit.point();
            server.sendParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 12, 0.06, 0.04, 0.06, 0.13);
            server.playSound(null, p.x, p.y, p.z, SoundEvents.ITEM_BREAK, SoundSource.NEUTRAL, 1, 0.8f);
        }
        return true;
    }

    private void breakRotor(int index) {
        if (brokenRotor(index)) return;
        // The Mavic gimbal can look straight down while the frame is level.
        if (this instanceof Mavic m && damaged() && !lostControl()) {
            entityData.set(ROTATION, MavicCamera.body(m, getYRot(), 1));
        }
        entityData.set(BROKEN_ROTORS, entityData.get(BROKEN_ROTORS) | (1 << index));
        if (lostControl()) stall(index);
    }

    private void stall(int index) {
        resetInput();
        entityData.set(POWER, 0);
        if (onGround() || this instanceof Hornet) return;
        var rotor = Airframe.rotor(this, index);
        Vec3 side = OrientedBox.rotate(entityData.get(ROTATION), new Vec3(rotor.x(), 0, rotor.z()).normalize());
        double kick = this instanceof Mavic ? 0.38 : 0.14;
        setDeltaMovement(getDeltaMovement().add(side.x * kick, 0, side.z * kick));
    }

    protected Vec3 spinOut(Vec3 velocity) {
        // Opposite corners balance the bank. Adjacent losses pull toward their common side.
        int x = 0, z = 0, spin = 0;
        for (int i = 0; i < 4; i++) {
            if (!brokenRotor(i) && !(tangled() && i == cableRotor())) continue;
            var rotor = Airframe.rotor(this, i);
            x += rotor.x() > 0 ? 1 : -1;
            z += rotor.z() > 0 ? 1 : -1;
            spin += rotor.sign();
        }
        var q = entityData.get(ROTATION);
        var step = new double[8];
        FlightPhysics.damaged(new double[]{
                velocity.x, velocity.y, velocity.z, q.x, q.y, q.z, q.w, getYRot(), yawRate,
                x, z, spin, this instanceof Mavic ? 1 : 0, onGround() ? 1 : 0
        }, step);
        yawRate = (float) step[7];
        setYRot(getYRot() + yawRate);
        entityData.set(ROTATION, FlightPhysics.rotation(step));
        return FlightPhysics.velocity(step);
    }

    public float rotorAngle(float partial) {
        return level().isClientSide ? rotorState[0] + rotorState[1] * partial : entityData.get(ROTOR);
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
            FlightControl.stop(radio, level());
            pilot.displayClientMessage(Component.translatable("kvn.link.lost"), true);
        }
        // Closing or putting away the TX12 releases the sticks, not the motors.
        // Actual link failure, cable loss and other aircraft keep their own failsafes.
        holdingThrottle = valid && !pilot.isSpectator() && !damaged() && getType() == KvnMod.FLYING_DRONE.get();
        pilot = null;
        if (holdingThrottle) resetInput();
        else disconnect();
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            FlightPhysics.interpolateRotor(rotorState, entityData.get(ROTOR));
            previous = current;
            current = entityData.get(ROTATION);
            yRotO = getYRot() - Mth.wrapDegrees(getYRot() - lastYaw);
            xRotO = lastPitch;
            lastYaw = getYRot();
            lastPitch = getXRot();
            if (steps > 0) {
                float fraction = 1f / steps--;
                setPos(position().lerp(target, fraction));
            }
            return;
        }

        BlockPos anchor = cableAnchor().orElse(null);
        if (anchor != null && level().hasChunkAt(anchor) && port() == null) clearFiber();
        updatePilot();
        if (isRemoved()) return;
        Vec3 velocity;
        if (netted()) {
            velocity = getDeltaMovement();
        } else {
            velocity = lostControl() ? spinOut(getDeltaMovement())
                    : flightVelocity(getDeltaMovement(), pilot != null || holdingThrottle);
        }
        int refresh = this instanceof Hornet ? 5 : 10;
        if (!(this instanceof Mavic) && (!onGround() || velocity.y > 0) && tickCount % refresh == 1) {
            DroneView.loadFlightPath(this, velocity);
        }
        if (getY() + velocity.y > level().getMaxBuildHeight() - 1) {
            velocity = velocity.with(Direction.Axis.Y, Math.min(0, velocity.y));
        }
        if (this instanceof Hornet) {
            // Test only the space needed by this move. Waiting for terrain must not
            // erase airspeed or allow the wings to cross an ungenerated chunk.
            if (!DroneView.ready(this, velocity)) {
                DroneView.loadFlightPath(this, velocity);
                return;
            }
        } else if (!level().hasChunkAt(blockPosition().offset(Mth.floor(velocity.x * 3), 0, Mth.floor(velocity.z * 3)))) {
            velocity = new Vec3(0, velocity.y, 0);
        }
        setDeltaMovement(velocity);
        FlightPhysics.motor(rotorState, entityData.get(ROTOR), power(), this instanceof Mavic);
        entityData.set(ROTOR, rotorState[0]);
        if (netted()) {
            tumble(velocity);
            return;
        }
        if (velocity.lengthSqr() == 0) return;
        Airframe hull = new Airframe(this, 1);
        Vec3 travel = hull.move(this, velocity);
        boolean xHit = Math.abs(travel.x - velocity.x) > 1e-7;
        boolean zHit = Math.abs(travel.z - velocity.z) > 1e-7;
        horizontalCollision = xHit || zHit;
        verticalCollision = Math.abs(travel.y - velocity.y) > 1e-7;
        setOnGround(verticalCollision && velocity.y < 0);
        setPos(position().add(travel));
        payOut(travel);
        setDeltaMovement(xHit ? 0 : velocity.x, verticalCollision ? 0 : velocity.y, zHit ? 0 : velocity.z);
        checkInsideBlocks();
        afterMove(hull, travel, velocity);
    }

    protected double flightMass() { return 1.5; }

    protected Vec3 flightVelocity(Vec3 velocity, boolean powered) {
        if (!powered) {
            if (onGround()) levelFrame();
            return FlightPhysics.fall(velocity, onGround(), flightMass());
        }
        if (tickCount - lastInput > 6) resetInput();
        Quaternionf q = entityData.get(ROTATION);
        var step = new double[16];
        FlightPhysics.fpv(new double[]{
                velocity.x, velocity.y, velocity.z, q.x, q.y, q.z, q.w,
                power(), powerChange, motorPower, yawRate, turn, pitchDelta, rollDelta,
                cableYaw, cablePitch, cableRoll, flightMass()
        }, step);
        entityData.set(ROTATION, FlightPhysics.rotation(step));
        entityData.set(POWER, (int) step[7]);
        motorPower = (float) step[8];
        yawRate = (float) step[9];
        setYRot(getYRot() + yawRate);
        pitchDelta = (float) step[10];
        rollDelta = (float) step[11];
        windCable(step);
        // A newly jammed rotor applies its own impulse instead of this tick's thrust.
        return tangled() ? FlightPhysics.fall(getDeltaMovement(), false, flightMass()) : FlightPhysics.velocity(step);
    }

    protected void afterMove(Airframe hull, Vec3 travel, Vec3 velocity) {
        // move() clips speed along the surface normal. Sliding along a wall is safe.
        boolean hardImpact = horizontalCollision && (hardHit(velocity.x, travel.x) || hardHit(velocity.z, travel.z))
                || verticalCollision && hardHit(velocity.y, travel.y);
        if ((hardImpact || (velocity.lengthSqr() >= IMPACT_SPEED * IMPACT_SPEED && hull.hitsEntity(this, travel)))
                && level() instanceof ServerLevel server) {
            detonate(server, 0, position().add(0, 0.3, 0), null);
        }
    }

    protected void detonate(ServerLevel server, int slot, Vec3 point, Entity attacker) {
        FlightControl.crashed(server, this);
        FlightControl.broadcast(server, new GrenadeBurst(point, Grenade.Kind.OFSP_25, java.util.List.of()));
        discard();
        server.explode(this, getX(), getY(0.5), getZ(), 2.0f, Level.ExplosionInteraction.BLOCK);
    }

    private static boolean hardHit(double speed, double distance) {
        return Math.abs(speed) >= IMPACT_SPEED && Math.abs(speed - distance) > 1e-6;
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
            player.setItemInHand(hand, getPickResult());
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
        builder.define(ROTOR, 0f);
        builder.define(BROKEN_ROTORS, 0);
        builder.define(NETTED, false);
        builder.define(ANCHOR, Optional.empty());
        builder.define(OUTLET, Direction.NORTH);
        builder.define(REMAINING, 0);
        builder.define(WINDING, 0);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        levelFrame();
        entityData.set(BROKEN_ROTORS, tag.getInt("BrokenRotors") & 15);
        entityData.set(NETTED, tag.getBoolean("Netted"));
        if (netted() && tag.contains("NetQw")) {
            entityData.set(ROTATION, new Quaternionf(tag.getFloat("NetQx"), tag.getFloat("NetQy"),
                    tag.getFloat("NetQz"), tag.getFloat("NetQw")).normalize());
            netSpin = new Vec3(tag.getDouble("SpinX"), tag.getDouble("SpinY"), tag.getDouble("SpinZ"));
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
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        if (netted()) {
            tag.putBoolean("Netted", true);
            Quaternionf q = entityData.get(ROTATION);
            tag.putFloat("NetQx", q.x);
            tag.putFloat("NetQy", q.y);
            tag.putFloat("NetQz", q.z);
            tag.putFloat("NetQw", q.w);
            tag.putDouble("SpinX", netSpin.x);
            tag.putDouble("SpinY", netSpin.y);
            tag.putDouble("SpinZ", netSpin.z);
        }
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
