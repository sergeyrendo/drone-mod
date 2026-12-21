package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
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
    public static final int START_TICKS = 24;
    public static final double PIVOT = 6.02 / 16;
    private static final EntityDataAccessor<Optional<BlockPos>> LOCK =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);
    private static final EntityDataAccessor<Vector3f> OFFSET =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Long> START =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<CompoundTag> DAMAGE =
            SynchedEntityData.defineId(Hornet.class, EntityDataSerializers.COMPOUND_TAG);
    private static final int FAILURE = 6;
    private int throttle;
    private float pitchInput, rollInput;
    private int yawInput;
    private UUID launcher;

    public Hornet(EntityType<? extends Hornet> type, Level level) {
        super(type, level);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(LOCK, Optional.empty());
        builder.define(OFFSET, new Vector3f());
        builder.define(START, 0L);
        builder.define(DAMAGE, new CompoundTag());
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
        else puncture(position().add(0,PIVOT,0), Mth.ceil(amount));
        return true;
    }

    boolean impact(Airframe.Hit hit, DamageSource source, float amount) {
        if (hit.box().part == OrientedBox.Part.POD || hit.box().part == OrientedBox.Part.BLADE) return false;
        puncture(hit.point(), source.is(DamageTypeTags.IS_PROJECTILE) ? Mth.clamp(Mth.ceil(amount / 5),1,3) : 1);
        return true;
    }

    void puncture(Vec3 point, int severity) {
        if (!(level() instanceof ServerLevel server) || !isAlive() || isInvulnerable()) return;
        Vec3 local = OrientedBox.rotate(orientation(1).conjugate(),point.subtract(position()).subtract(0,PIVOT,0));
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
            entityData.set(LOCK,Optional.empty());
        }
        server.playSound(null,point.x,point.y,point.z,SoundEvents.ANVIL_HIT,SoundSource.NEUTRAL,.45f,1.8f);
    }

    void shatter() {
        if (!(level() instanceof ServerLevel server) || !isAlive()) return;
        HornetBurst.send(server,this);
        FlightControl.crashed(server,this);
        discard();
    }

    @Override protected void detonate(ServerLevel server,int slot,Vec3 point,Entity attacker) {
        if (!isAlive()) return;
        shatter();
        // HornetBurst already renders the flash. Avoid a second vanilla burst on impact.
        server.explode(this,null,null,getX(),getY(.5),getZ(),2.0f,false,Level.ExplosionInteraction.BLOCK,
                false,ParticleTypes.SMOKE,ParticleTypes.LARGE_SMOKE,SoundEvents.GENERIC_EXPLODE);
    }

    void mount(ServerPlayer player, Launcher frame) {
        launcher = frame.getUUID();
        Vec3 pivot = frame.position().add(Launcher.MOUNT.yRot(-frame.getYRot() * Mth.DEG_TO_RAD));
        place(player, pivot.add(0, -PIVOT, 0));
        setYRot(frame.getYRot());
        setXRot(Launcher.PITCH);
        entityData.set(START, level().getGameTime() + START_TICKS);
        updateRotation();
    }

    public long flightTicks() {
        return level().getGameTime() - entityData.get(START);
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

    @Override public ItemStack getPickResult() { return new ItemStack(KvnMod.HORNET.get()); }

    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        if (!player.getItemInHand(hand).isEmpty() || !onGround()) return InteractionResult.PASS;
        return super.interact(player,hand);
    }

    @Override void connect(ServerPlayer player) {
        int setting = entityData.get(LOCK).isPresent() ? power() : 65;
        super.connect(player);
        throttle = 0;
        if (!damaged()) entityData.set(POWER, setting);
    }

    @Override protected void disconnect() {
        throttle = 0;
        // Closing the laptop before release leaves the aircraft on its cradle.
        if (flightTicks() <= 0 && launcher != null && ((ServerLevel)level()).getEntity(launcher) instanceof Launcher frame
                && !frame.loaded() && distanceToSqr(frame) < 9) {
            frame.returnToFrame();
            discard();
            return;
        }
        // A selected point is flown on the server even after the video link closes.
        if (damaged() || entityData.get(LOCK).isEmpty()) super.disconnect();
    }

    @Override void steer(ServerPlayer player, int power, int yaw, float pitch, float roll) {
        if (!controlledBy(player)) return;
        lastInput = tickCount;
        throttle = Integer.signum(power);
        yawInput = Integer.signum(yaw);
        pitchInput = Mth.clamp(pitch, -1, 1);
        rollInput = Mth.clamp(roll, -1, 1);
    }

    public Vec3 lens(float partial) {
        return getPosition(partial).add(0, PIVOT, 0)
                .add(OrientedBox.rotate(orientation(partial), new Vec3(0, 0.23/16, 20.86/16)));
    }

    public Vec3 waypoint() {
        return entityData.get(LOCK).map(pos -> Vec3.atLowerCornerOf(pos).add(
                new Vec3(entityData.get(OFFSET)))).orElse(null);
    }

    // Only steer toward a point. Never query blocks or load chunks at a packet coordinate.
    void designate(ServerPlayer player, Vec3 point) {
        if (!controlledBy(player) || !available(player) || damaged()) return;
        Vec3 delta = point.subtract(position().add(0, PIVOT, 0));
        if (!Double.isFinite(delta.lengthSqr()) || delta.lengthSqr() > (RANGE + 16.0) * (RANGE + 16.0)
                || delta.dot(getLookAngle()) <= 0) return;
        setWaypoint(point);
    }

    private void setWaypoint(Vec3 point) {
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

    @Override public void tick() {
        super.tick();
        if (level().isClientSide && burning() && !isRemoved()) {
            int[] cuts = holes();
            int i = cuts.length-4;
            if (i>=0) {
                Vec3 mark = new Vec3(cuts[i],cuts[i+1],cuts[i+2]).scale(1.0/4096);
                Vec3 at = position().add(0,PIVOT,0).add(OrientedBox.rotate(orientation(1),mark));
                dev.kvn.client.HornetDebris.trail(at,getDeltaMovement());
            }
        }
        // A banking wing or a diving nose can extend above/below the nominal
        // entity dimensions. Include it in projectile and frustum queries.
        if (!isRemoved()) setBoundingBox(new Airframe.Target(this,new Airframe(this,1).bounds()));
    }

    @Override protected void command(double[] input, boolean connected, FlightControl.Keys keys) {
        if (burning()) connected=false;
        if (damaged() || !connected && !ownerAvailable()) entityData.set(LOCK, Optional.empty());
        if (!connected || tickCount - lastInput > 5) {
            pitchInput = rollInput = 0;
            yawInput = throttle = 0;
        }
        boolean powered = connected || entityData.get(LOCK).isPresent();
        input[3] = powered ? 1 : 0;
        input[15] = !powered ? 0 : keys != null && keys.analog() ? (keys.throttleStick() + 1) * .5
                : Mth.clamp(power() + 2 * throttle, 0, 100) * .01;
        input[16] += pitchInput;
        input[17] += yawInput;
        input[18] += rollInput;
        if (!entityData.get(LOCK).isPresent()) input[25] = 0;
        if (flightTicks() == 0) level().playSound(null, blockPosition(), SoundEvents.FIREWORK_ROCKET_LAUNCH,
                SoundSource.NEUTRAL, 1, 0.65f);
    }

    @Override protected void afterFlight(double[] state) {
        if (state[46] != 0) entityData.set(LOCK, Optional.empty());
    }

    @Override protected void afterMove(Airframe hull, Vec3 travel, Vec3 velocity) {
        if (horizontalCollision || verticalCollision || hull.hitsEntity(this, travel)) {
            detonate((ServerLevel) level(), 0, position().add(0,PIVOT,0), null);
        }
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.put("HornetDamage",entityData.get(DAMAGE).copy());
        tag.putLong("Start", entityData.get(START));
        if (launcher != null) tag.putUUID("Launcher", launcher);
        Vec3 point = waypoint();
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
        entityData.set(START, tag.getLong("Start"));
        if (tag.hasUUID("Launcher")) launcher = tag.getUUID("Launcher");
        if (tag.contains("PointX") && !damaged()) {
            setWaypoint(new Vec3(tag.getDouble("PointX"), tag.getDouble("PointY"), tag.getDouble("PointZ")));
            entityData.set(POWER, Mth.clamp(tag.getInt("Throttle"),0,100));
        }
        if (!tag.contains("NetQw")) updateRotation();
    }
}
