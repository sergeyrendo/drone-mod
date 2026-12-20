package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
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
import net.minecraftforge.network.NetworkHooks;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Optional;
import java.util.UUID;

public class Drone extends Entity {
    private static final double IMPACT_SPEED = 0.50; // blocks per tick
    private static final double GRAVITY = 0.075;
    private static final float MASS = 1.5f;
    private static final float MOTOR_RESPONSE = 0.18f;
    private UUID owner;
    private ServerPlayer pilot;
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
    private static final EntityDataAccessor<Integer> WINDING = SynchedEntityData.defineId(Drone.class, EntityDataSerializers.INT);
    public static final int JAM_DEGREES = 720;
    private float cableYaw, cablePitch, cableRoll;
    private float rotorAngle, rotorStep, rotorPower;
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
        // KVN test flights have no radio range cutoff. World tracking still applies.
        return !netted() && level() == player.level() && (owner == null || owner.equals(player.getUUID()));
    }

    boolean controlledBy(Entity player) {
        return pilot == player;
    }

    // Mavic and fibre links never broadcast an interceptable video channel.
    public boolean analogVideo() {
        return isAlive() && !netted() && !(this instanceof Mavic) && cableAnchor().isEmpty()
                && (this instanceof Hornet hornet ? hornet.flightTicks() >= 0 : power() > 0);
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
        owner = player.getUUID();
        pilot = player;
        if (getType() == KvnMod.FLYING_DRONE.get() && cableAnchor().isEmpty()) entityData.set(ANCHOR, Optional.of(blockPosition()));
        resetInput();
        entityData.set(POWER, damaged() ? 0 : 50);
        motorPower = power();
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
    public int winding() { return entityData.get(WINDING); }
    public boolean tangled() { return Math.abs(winding()) >= JAM_DEGREES; }

    public int cableRotor() { return winding() < 0 ? 0 : 2; }

    public boolean damaged() {
        return netted() || entityData.get(BROKEN_ROTORS) != 0 || tangled();
    }

    public boolean netted() {
        return entityData.get(NETTED);
    }

    private Vec3 netSpin = Vec3.ZERO;

    void catchInNet(Vec3 impact, Vec3 incoming) {
        if (this instanceof Mavic m && !damaged()) {
            entityData.set(ROTATION, MavicCamera.body(m, getYRot(), 1));
        }
        entityData.set(NETTED, true);
        resetInput();
        motorPower = rotorPower = 0;
        entityData.set(POWER, 0);
        // An off-centre strike twists the frame. The trailing mesh pulls above its centre of mass.
        var centre = new Airframe(this, 1).bounds().getCenter();
        Vec3 arm = impact.subtract(centre).add(0, 0.18, 0);
        Vec3 torque = arm.cross(incoming.subtract(getDeltaMovement()));
        netSpin = torque.scale(0.32 / Math.max(0.32, torque.length()));
        Vec3 drift = getDeltaMovement().scale(0.24).add(incoming.scale(0.18));
        setDeltaMovement(drift.scale(0.42 / Math.max(0.42, drift.length())));
        hasImpulse = true;
    }

    private Vec3 tumble() {
        Vec3 motion = getDeltaMovement();
        if (netSpin.lengthSqr() > 1e-6) {
            Quaternionf old = entityData.get(ROTATION);
            float angle = (float)netSpin.length();
            var rotation = new Quaternionf().rotationAxis(angle, netSpin.normalize().toVector3f()).mul(old).normalize();
            entityData.set(ROTATION, rotation);
            // Reject a turn that would drive a rotor or wing through a solid block.
            var hull = new Airframe(this, 1);
            boolean blocked = false;
            outer: for (var shape : level().getBlockCollisions(this, hull.bounds())) {
                for (var block : shape.toAabbs()) for (var part : hull.boxes()) {
                    if (part.part != OrientedBox.Part.SOCKET && part.intersects(block)) {
                        blocked = true;
                        break outer;
                    }
                }
            }
            if (blocked) entityData.set(ROTATION, old);
            netSpin = netSpin.scale(blocked ? -0.32 : onGround() ? 0.48 : 0.965);
        }
        if (onGround() && motion.horizontalDistanceSqr() < 0.0001) motion = Vec3.ZERO;
        return motion.multiply(onGround() ? 0.48 : 0.88, 0.955, onGround() ? 0.48 : 0.88)
                .add(0, -0.065, 0);
    }

    private void rebound(Vec3 velocity, boolean xHit, boolean zHit) {
        if (horizontalCollision) netSpin = netSpin.scale(-0.45);
        if (!onGround() || velocity.y > -0.24) return;
        double bounce = -velocity.y * 0.25;
        setDeltaMovement(xHit ? 0 : velocity.x * 0.55, bounce, zHit ? 0 : velocity.z * 0.55);
        setOnGround(false);
        netSpin = netSpin.scale(-0.42).add(-velocity.z * 0.3, 0, velocity.x * 0.3);
        level().playSound(null, blockPosition(), SoundEvents.WOOL_FALL, SoundSource.NEUTRAL, 0.8f, 0.7f);
    }

    // Count actual signed frame rotations, including rolls beyond 360 degrees.
    // Turning back unwinds the same axis. Tilting the camera alone cannot wind the fibre.
    private void windCable(float yaw, float pitch, float roll) {
        if (cableAnchor().isEmpty()) return;
        cableYaw += yaw;
        cablePitch += pitch;
        cableRoll += roll;
        float twist = Math.abs(cableYaw) > Math.abs(cablePitch) ? cableYaw : cablePitch;
        if (Math.abs(cableRoll) > Math.abs(twist)) twist = cableRoll;
        // Replicate in five-degree steps. Preserve the full precision for the next tick.
        int angle = Mth.clamp((int)(twist / 5) * 5, -JAM_DEGREES, JAM_DEGREES);
        entityData.set(WINDING, angle);
        if (tangled()) {
            stall(cableRotor());
            rotorPower = 0;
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
            Vec3 end = player.pick(player.getEntityReach(), 1, false).getLocation();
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
        if (this instanceof Mavic m && !damaged()) {
            entityData.set(ROTATION, MavicCamera.body(m, getYRot(), 1));
        }
        entityData.set(BROKEN_ROTORS, entityData.get(BROKEN_ROTORS) | (1 << index));
        stall(index);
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
        if (onGround() && velocity.y <= 0) {
            levelFrame();
            return new Vec3(0, -GRAVITY, 0);
        }
        // Opposite corners balance the bank. Adjacent losses pull toward their common side.
        int x = 0, z = 0, spin = 0;
        for (int i = 0; i < 4; i++) {
            if (!brokenRotor(i) && !(tangled() && i == cableRotor())) continue;
            var rotor = Airframe.rotor(this, i);
            x += rotor.x() > 0 ? 1 : -1;
            z += rotor.z() > 0 ? 1 : -1;
            spin += rotor.sign();
        }
        boolean mavic = this instanceof Mavic;
        yawRate = mavic ? Mth.lerp(0.13f, yawRate, 12f * Integer.signum(spin)) : 0;
        setYRot(getYRot() + yawRate);
        Vec3 side = new Vec3(x, 0, z).normalize();
        float heading = -getYRot() * Mth.DEG_TO_RAD;
        Quaternionf bank = new Quaternionf().rotationY(heading);
        if (x != 0 || z != 0) {
            bank.rotateAxis(mavic ? 0.76f : 1.12f, (float) side.z, 0, (float) -side.x);
        }
        entityData.set(ROTATION, new Quaternionf(entityData.get(ROTATION))
                .rotateLocalY(-yawRate * Mth.DEG_TO_RAD).slerp(bank, 0.18f).normalize());
        Vec3 drift = side.yRot(heading).scale(mavic ? 0.053 : 0.029);
        return velocity.add(drift).add(0, mavic ? -GRAVITY : -GRAVITY * MASS, 0)
                .multiply(0.965, 0.956, 0.965);
    }

    public float rotorAngle(float partial) {
        return level().isClientSide ? rotorAngle + rotorStep * partial : entityData.get(ROTOR);
    }

    public float noseAngle() {
        float vertical = current.transform(new Vector3f(0, 0, 1)).y;
        return (float) Math.toDegrees(Math.asin(Mth.clamp(-vertical, -1f, 1f)));
    }

    private Vec3 fly(Vec3 velocity) {
        if (tickCount - lastInput > 6) resetInput();
        entityData.set(POWER, Mth.clamp(power() + powerChange, 0, 100));
        motorPower += (power() - motorPower) * MOTOR_RESPONSE / MASS;
        yawRate += (turn * 3f - yawRate) * 0.20f / MASS;
        float heading = yawRate;
        // Consume part of the pending mouse movement each tick, preserving total travel.
        float pitchStep = Mth.clamp(pitchDelta * 0.28f / MASS, -14f / MASS, 14f / MASS);
        float rollStep = Mth.clamp(rollDelta * 0.28f / MASS, -14f / MASS, 14f / MASS);
        setYRot(getYRot() + heading);
        // World heading, then body-local pitch and roll. Never decompose into Euler angles.
        Quaternionf rotation = new Quaternionf(entityData.get(ROTATION))
                .rotateLocalY(-heading * Mth.DEG_TO_RAD)
                .rotateX(pitchStep * Mth.DEG_TO_RAD)
                .rotateZ(rollStep * Mth.DEG_TO_RAD).normalize();
        pitchDelta -= pitchStep;
        rollDelta -= rollStep;
        entityData.set(ROTATION, rotation);
        windCable(heading, pitchStep, rollStep);
        if (tangled()) return getDeltaMovement();
        Vector3f thrust = rotation.transform(new Vector3f(0, 1, 0));
        // Hover at half throttle. A heavy airframe has less excess lift above hover.
        double force = GRAVITY * (motorPower <= 50 ? motorPower / 50.0 : 1 + (motorPower - 50) / (85.0 * MASS));
        return velocity.add(thrust.x * force / MASS, thrust.y * force, thrust.z * force / MASS);
    }

    public boolean atCrashSpeed() {
        return getDeltaMovement().lengthSqr() >= IMPACT_SPEED * IMPACT_SPEED;
    }

    protected float rotorSpeed(float power) {
        return 1.65f * Mth.sqrt(power / 100f);
    }

    protected void disconnect() {
        entityData.set(POWER, 0);
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            rotorAngle = (rotorAngle + rotorStep) % Mth.TWO_PI;
            rotorStep = (entityData.get(ROTOR) - rotorAngle + Mth.TWO_PI) % Mth.TWO_PI;
            if (rotorStep > Mth.PI) {
                rotorAngle = entityData.get(ROTOR);
                rotorStep = 0;
            }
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

        var radio = pilot == null ? ItemStack.EMPTY : VideoDevice.controls(pilot);
        if (pilot != null && (!pilot.isAlive() || pilot.isRemoved() || pilot.level() != level()
                || !available(pilot) || tickCount - lastInput > 40 || !FlightControl.linked(radio, this))) {
            if (FlightControl.linked(radio, this)) {
                FlightControl.stop(radio, level());
                pilot.displayClientMessage(net.minecraft.network.chat.Component.translatable("kvn.link.lost"), true);
            }
            pilot = null;
            disconnect();
            if (isRemoved()) return;
        }
        Vec3 velocity;
        if (netted()) {
            velocity = tumble();
        } else {
            velocity = damaged() ? spinOut(getDeltaMovement()) : flightVelocity(getDeltaMovement(), pilot != null);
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
        rotorPower += (power() - rotorPower) * MOTOR_RESPONSE;
        if (rotorPower > 0.05f) entityData.set(ROTOR, (entityData.get(ROTOR) + rotorSpeed(rotorPower)) % Mth.TWO_PI);
        if (velocity.lengthSqr() == 0) return;
        Airframe hull = new Airframe(this, 1);
        Vec3 travel = hull.move(this, velocity);
        boolean xHit = Math.abs(travel.x - velocity.x) > 1e-7;
        boolean zHit = Math.abs(travel.z - velocity.z) > 1e-7;
        horizontalCollision = xHit || zHit;
        verticalCollision = Math.abs(travel.y - velocity.y) > 1e-7;
        setOnGround(verticalCollision && velocity.y < 0);
        setPos(position().add(travel));
        setDeltaMovement(xHit ? 0 : velocity.x, verticalCollision ? 0 : velocity.y, zHit ? 0 : velocity.z);
        checkInsideBlocks();
        if (netted()) rebound(velocity, xHit, zHit);
        else afterMove(hull, travel, velocity);
    }

    protected Vec3 flightVelocity(Vec3 velocity, boolean powered) {
        if (powered) {
            velocity = fly(velocity);
        } else if (onGround()) {
            levelFrame();
            velocity = velocity.multiply(0.65, 1, 0.65);
        }
        velocity = velocity.add(0, -GRAVITY, 0);
        return velocity.scale(1.0 / (1 + (0.025 + 0.065 * velocity.length()) / MASS));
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

    @Override
    public void lerpTo(double x, double y, double z, float yaw, float pitch, int count, boolean teleport) {
        // Position-only packets reuse getYRot/getXRot. Keep the full network angles here
        // and interpolate only when rendering, or the next packet can cut a turn short.
        setRot(yaw, pitch);
        if (!teleport && steps > 0 && x == getX() && y == getY() && z == getZ()) return;
        target = new Vec3(x, y, z);
        steps = teleport ? 1 : Math.max(1, count);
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
        if (player.getItemInHand(hand).is(KvnMod.FPV_GOGGLES.get())) {
            if (player instanceof ServerPlayer serverPlayer) {
                FpvGoggles.pair(serverPlayer, player.getItemInHand(hand), this);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!level().isClientSide && canService(player)) {
            player.setItemInHand(hand, getPickResult());
            discard();
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(ROTATION, new Quaternionf());
        entityData.define(POWER, 0);
        entityData.define(ROTOR, 0f);
        entityData.define(BROKEN_ROTORS, 0);
        entityData.define(NETTED, false);
        entityData.define(ANCHOR, Optional.empty());
        entityData.define(WINDING, 0);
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
        if (getType() == KvnMod.FLYING_DRONE.get() && tag.contains("FiberAnchor")) {
            entityData.set(ANCHOR, Optional.of(BlockPos.of(tag.getLong("FiberAnchor"))));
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
            tag.putFloat("FiberYaw", cableYaw);
            tag.putFloat("FiberPitch", cablePitch);
            tag.putFloat("FiberRoll", cableRoll);
            tag.putInt("FiberAngle", winding());
        });
        if (owner != null) tag.putUUID("Owner", owner);
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
