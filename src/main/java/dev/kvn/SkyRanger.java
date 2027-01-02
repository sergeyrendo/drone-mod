package dev.kvn;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;
import java.util.Optional;

public class SkyRanger extends Entity {
    public static final int DRIVER = 1, GUNNER = 2, COMMANDER = 3;
    public static final int CAPACITY = 256, RELOAD_TICKS = 60;
    public static final float MIN_ELEVATION = -10, MAX_ELEVATION = 89;
    private static final List<EntityDataAccessor<Integer>> SEATS = List.of(integer(), integer(), integer());
    private static final EntityDataAccessor<Integer> AMMO = integer(), RELOAD = integer(), MARK_ENTITY = integer();
    // Three byte-sized animation cursors, followed by three target-open bits.
    static final EntityDataAccessor<Integer> HATCHES = integer();
    private static final EntityDataAccessor<Integer> BELTS = integer();
    // 0 = off, -1 = search, positive = server-selected contact.
    private static final EntityDataAccessor<Integer> RADAR = integer();
    private static final EntityDataAccessor<Integer> SIGHT = integer();
    // SkyCabin uses the lower four bits. Keep the latch independent of pedals.
    private static final byte PARKED=16;
    private static final EntityDataAccessor<Byte> DRIVER_INPUT =
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Byte> SPEED_KMH =
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Byte> ENGINE_LOAD =
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Vector3f> LEAD =
            SynchedEntityData.defineId(SkyRanger.class,EntityDataSerializers.VECTOR3);
    public static final int ACQUIRING = 0, TRACKING = 1, READY = 2, LIMIT = 3, BLOCKED = 4;
    final SkySight cannon = new SkySight();
    private int lookAroundUntil;
    private int radarRelease;
    private float barrelImpulse;
    private int nextDeflection;
    private int trackedId, samples;
    private final double[] contactHistory = new double[6]; // XYZ, filtered velocity
    private Vector3f correction = new Vector3f(), oldCorrection = correction;
    private int nextRadarInput;
    private static final int ECHO_TICKS=40;
    private final Int2IntOpenHashMap echoes=new Int2IntOpenHashMap();
    private float scanRate;
    private final SkyWhip[] whips = {new SkyWhip(),new SkyWhip()};
    int currentLids, lastLids;
    private int boardingSeat, armorLids;
    private static final EntityDataAccessor<Optional<BlockPos>> MARK =
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);
    // Pitch, roll, heading (radians), and turret traverse/elevation/scanner (degrees).
    private static final EntityDataAccessor<Vector3f> HULL =
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Vector3f> GUN =
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.VECTOR3);
    private static final List<EntityDataAccessor<Long>> WHEELS = List.of(
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.LONG),
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.LONG));

    private final SkySuspension suspension = new SkySuspension();
    private static final List<EntityDataAccessor<Long>> LOADS=List.of(
            SynchedEntityData.defineId(SkyRanger.class,EntityDataSerializers.LONG),
            SynchedEntityData.defineId(SkyRanger.class,EntityDataSerializers.LONG));
    private static final EntityDataAccessor<Vector3f> LINKS=
            SynchedEntityData.defineId(SkyRanger.class,EntityDataSerializers.VECTOR3);
    private final SkyChassis body=new SkyChassis();
    private final SkyGround ground=new SkyGround();
    private boolean initialized;
    private int rest;
    private final SkyDrive drive = new SkyDrive();
    private final SkyCabin cabin = new SkyCabin();
    private int throttle, steer, driveUntil, fireUntil, nextShot, markedUntil;
    private int shotTick=-200;
    private float shotPartial, armorStroke;
    private Vec3 destination;
    private boolean localDriver;
    private int steps;
    private final double[] distance = new double[2], previous = new double[2];
    private final long[] wheels = new long[2], oldWheels = new long[2];
    private Vector3f hull = new Vector3f(), oldHull = hull, gun = new Vector3f(), oldGun = gun;
    private SkyArmor armor;
    private Vec3 armorPosition;
    private Vector3f armorHull, armorGun;
    private long leftStroke, rightStroke;

    private static EntityDataAccessor<Integer> integer() {
        return SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.INT);
    }

    public SkyRanger(EntityType<? extends SkyRanger> type, Level level) {
        super(type, level);
        blocksBuilding = true;
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        for (var seat : SEATS) builder.define(seat, -1);
        for (var side : WHEELS) builder.define(side, 0L);
        for (var side:LOADS) builder.define(side,0L);
        builder.define(LINKS,new Vector3f());
        builder.define(HULL, new Vector3f());
        builder.define(GUN, new Vector3f());
        builder.define(AMMO, capacity());
        builder.define(RELOAD, 0);
        builder.define(HATCHES, 0);
        builder.define(BELTS, 0);
        builder.define(RADAR, 0);
        builder.define(SIGHT,ACQUIRING);
        builder.define(ENGINE_LOAD,(byte)0);
        builder.define(SPEED_KMH,(byte)0);
        builder.define(DRIVER_INPUT,(byte)0);
        builder.define(LEAD,new Vector3f());
        builder.define(MARK, Optional.empty());
        builder.define(MARK_ENTITY, -1);
    }

    public static final class Deploy extends Item {
        private final java.util.function.Supplier<? extends EntityType<? extends SkyRanger>> type;

        Deploy(java.util.function.Supplier<? extends EntityType<? extends SkyRanger>> type) {
            super(new Properties().stacksTo(1));
            this.type=type;
        }

        @Override public InteractionResult useOn(UseOnContext context) {
            var player = context.getPlayer();
            var level = context.getLevel();
            var pos = context.getClickedPos().above();
            if (player == null || context.getClickedFace() != Direction.UP || !level.mayInteract(player, pos)
                    || !player.mayUseItemAt(pos, Direction.UP, context.getItemInHand())) return InteractionResult.FAIL;
            if (level.isClientSide) return InteractionResult.SUCCESS;
            SkyRanger vehicle = type.get().create(level);
            if (vehicle == null) return InteractionResult.FAIL;
            vehicle.setYRot(player.getDirection().toYRot());
            vehicle.setPos(pos.getX() + 0.5, context.getClickLocation().y, pos.getZ() + 0.5);
            if (StackData.contains(context.getItemInHand(),"Ammo"))
                vehicle.readWeapon(StackData.read(context.getItemInHand()));
            vehicle.syncHull();
            vehicle.setBoundingBox(vehicle.makeBoundingBox());
            var box = vehicle.getBoundingBox();
            if (box.maxY > level.getMaxBuildHeight() || !level.getWorldBorder().isWithinBounds(box)
                    || vehicle.blocked(vehicle.armor()) || !level.getEntitiesOfClass(SkyRanger.class, box).isEmpty()) {
                player.displayClientMessage(Component.translatable(vehicle instanceof Pantsir ? "kvn.pantsir.space" : "kvn.sky.space"), true);
                return InteractionResult.FAIL;
            }
            if (!level.addFreshEntity(vehicle)) return InteractionResult.FAIL;
            if (!player.isCreative()) context.getItemInHand().shrink(1);
            return InteractionResult.CONSUME;
        }

    }

    @Override protected AABB makeBoundingBox() {
        // Entity construction can call this before the crew and pose fields exist.
        return hull == null ? super.makeBoundingBox() : new SkyArmor.Target(armor());
    }

    public SkyArmor armor() {
        if (armor == null || !position().equals(armorPosition) || !hull.equals(armorHull) || !gun.equals(armorGun)
                || wheels[0] != leftStroke || wheels[1] != rightStroke || armorLids != currentLids
                || armorStroke != recoil(1)) {
            armor = new SkyArmor(this,1);
            armorStroke = recoil(1);
            armorPosition = position();
            armorHull = hull;
            armorGun = gun;
            leftStroke = wheels[0];
            rightStroke = wheels[1];
            armorLids = currentLids;
        }
        return armor;
    }

    @Override public boolean isPickable() { return true; }
    @Override public boolean canBeCollidedWith() { return isAlive(); }
    @Override public ItemStack getPickResult() { return new ItemStack(KvnMod.SKYRANGER.get()); }
    @Override public AABB getBoundingBoxForCulling() { return getBoundingBox().inflate(0.6); }

    public int seat(Entity passenger) {
        for (int i = 0; i < SEATS.size(); i++) {
            if (entityData.get(SEATS.get(i)) == passenger.getId()) return i + 1;
        }
        return 0;
    }

    private Player occupant(int role) {
        for (Entity e : getPassengers()) if (e instanceof Player p && seat(e) == role) return p;
        return null;
    }

    @Override protected boolean canAddPassenger(Entity e) {
        return e instanceof Player && getPassengers().size() < 3;
    }

    private static int frame(int state, int role) { return (state >>> (8*(role-1))) & 255; }
    static int openFlag(int role) { return 1 << (23+role); }

    public float hatchTime(int role, float partial) {
        return Mth.lerp(partial,frame(lastLids,role),frame(currentLids,role));
    }

    void hatches() {
        lastLids = currentLids;
        int state = entityData.get(HATCHES);
        if (!level().isClientSide) {
            int step = NativeCommon.advanceHatches(state, SkyArmor.duration(DRIVER),
                    SkyArmor.duration(GUNNER), SkyArmor.duration(COMMANDER));
            // Only the three cursors and open flags belong in the synchronized state.
            state = step & 0x07ff_ffff;
            for (int stops = step >>> 27; stops > 0; stops--)
                playSound(SoundEvents.IRON_TRAPDOOR_CLOSE, 0.5f, 1.15f);
            entityData.set(HATCHES,state);
        }
        currentLids = state;
        if (tickCount <= 1) lastLids = currentLids;
    }

    public SkyArmor.Access access(Player player) {
        Vec3 start = player.getEyePosition();
        double reach = player.entityInteractionRange();
        Vec3 end = start.add(player.getLookAngle().scale(reach+2));
        var block = level().clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player));
        return armor().access(start,block.getLocation(),reach);
    }

    public boolean occupied(int role) { return entityData.get(SEATS.get(role-1)) >= 0; }

    void toggleHatch(int role) {
        int cursor = frame(currentLids,role);
        int state = entityData.get(HATCHES);
        if (cursor != ((state & openFlag(role)) == 0 ? 0 : SkyArmor.duration(role))) return;
        entityData.set(HATCHES,state ^ openFlag(role));
        playSound(SoundEvents.IRON_TRAPDOOR_OPEN,0.7f,0.8f);
    }

    private InteractionResult pack(Player player) {
        if (!player.getMainHandItem().is(KvnMod.WRENCH.get())) return InteractionResult.PASS;
        if (level().isClientSide) return InteractionResult.SUCCESS;
        if (!player.mayBuild() || !level().mayInteract(player,blockPosition())) return InteractionResult.FAIL;
        int slot = player.getInventory().getFreeSlot();
        if (isVehicle() || slot < 0) {
            player.displayClientMessage(Component.translatable(isVehicle() ? "kvn.sky.crew" : "kvn.sky.full"), true);
            return InteractionResult.FAIL;
        }
        var packed = getPickResult();
        StackData.update(packed,this::writeWeapon);
        player.getInventory().setItem(slot,packed);
        playSound(SoundEvents.IRON_TRAPDOOR_CLOSE,0.7f,0.85f);
        discard();
        return InteractionResult.CONSUME;
    }

    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND || player.isSpectator() || player.isPassenger() || !isAlive())
            return InteractionResult.PASS;
        var hit = access(player);
        if (hit == null) return InteractionResult.PASS;
        if (hit.lid() == 0 && hit.seat() == 0) return pack(player);
        if (level().isClientSide) return InteractionResult.SUCCESS;
        if (hit.lid() != 0) {
            toggleHatch(hit.lid());
        } else {
            int role = hit.seat();
            if (occupied(role)) {
                player.displayClientMessage(Component.translatable("kvn.sky.occupied"),true);
            } else if ((entityData.get(HATCHES) & openFlag(role)) != 0) {
                boardingSeat = role;
                try {
                    player.startRiding(this);
                } finally {
                    boardingSeat = 0;
                }
            }
        }
        return InteractionResult.CONSUME;
    }

    @Override protected void addPassenger(Entity e) {
        super.addPassenger(e);
        if (level().isClientSide) return;
        if (boardingSeat != 0) {
            entityData.set(SEATS.get(boardingSeat-1),e.getId());
            return;
        }
        for (var slot : SEATS) {
            if (entityData.get(slot) < 0) {
                entityData.set(slot, e.getId());
                break;
            }
        }
    }

    private void vacate(Entity e) {
        int role = seat(e);
        if (role == 0) return;
        entityData.set(BELTS,entityData.get(BELTS) & ~(1<<role));
        entityData.set(SEATS.get(role - 1), -1);
        if (role == DRIVER) throttle = steer = 0;
        if (role == GUNNER) fireUntil = lookAroundUntil = 0;
    }

    @Override protected void removePassenger(Entity e) {
        if (!level().isClientSide) vacate(e);
        super.removePassenger(e);
    }

    @Override protected void positionRider(Entity e, MoveFunction move) {
        if (!hasPassenger(e)) return;
        int role = seat(e);
        Vec3 offset = this instanceof Pantsir ? Pantsir.seatPoint(role).add(0,-5,0)
                : role == DRIVER ? new Vec3(8.55, 10, -21.48)
                : turretPoint(role == GUNNER ? -11.72 : 11.72, 24.62, 20.33, 1);
        Vec3 position = worldPoint(offset, 1);
        move.accept(e, position.x, position.y, position.z);
    }

    @Override public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        Vec3 side = Vec3.directionFromRotation(0, getYRot()+90);
        boolean upright=armor().hullUp().y>0.65;
        var center=upright ? position() : getBoundingBox().getCenter();
        for (int sign : new int[]{1,-1}) {
            Vec3 p = center.add(side.scale((upright ? 2.5 : 3.35) * sign));
            for (int i = 1; i >= (upright ? -2 : -5); i--) {
                Vec3 feet = new Vec3(p.x, Math.floor(p.y + 0.5) + i, p.z);
                AABB box = passenger.getDimensions(passenger.getPose()).makeBoundingBox(feet);
                if (!armor().overlaps(box) && level().noCollision(passenger, box)
                        && !level().noCollision(passenger, box.move(0,-0.1,0))) return feet;
            }
        }
        return super.getDismountLocationForPassenger(passenger);
    }

    public boolean belted(int role) { return role>=DRIVER && role<=COMMANDER && (entityData.get(BELTS)&(1<<role))!=0; }
    public boolean braking() { return (entityData.get(DRIVER_INPUT)&8)!=0; }

    public boolean parkingBrake() { return (entityData.get(DRIVER_INPUT)&PARKED)!=0; }

    void toggleParking(ServerPlayer driver) {
        entityData.set(DRIVER_INPUT,parkingBrake() ? (byte)0 : PARKED);
        rest=0;
        playSound(SoundEvents.LEVER_CLICK,0.55f,parkingBrake() ? 0.85f : 1.15f);
        driver.displayClientMessage(Component.translatable(parkingBrake() ?
                "kvn.sky.brake_on" : "kvn.sky.brake_off"),true);
    }

    void controls(ServerPlayer sender, FlightControl.Crew input) {
        if (sender.getVehicle() != this || !sender.isAlive() || sender.isSpectator()) return;
        int role = seat(sender);
        if (role==0) return;
        if (input.belt()) {
            entityData.set(BELTS,entityData.get(BELTS)^(1<<role));
            playSound(SoundEvents.ARMOR_EQUIP_LEATHER.value(),0.55f,belted(role) ? 1.4f : 1.1f);
            sender.displayClientMessage(Component.translatable(belted(role) ? "kvn.sky.belt_on" : "kvn.sky.belt_off"),true);
        }
        int requested = input.seat();
        if (requested >= DRIVER && requested <= COMMANDER && requested != role) {
            if (belted(role)) {
                sender.displayClientMessage(Component.translatable("kvn.sky.belt_seat"),true);
                return;
            }
            var slot = SEATS.get(requested - 1);
            if (entityData.get(slot) != -1) {
                sender.displayClientMessage(Component.translatable("kvn.sky.occupied"), true);
            } else {
                vacate(sender);
                entityData.set(slot, sender.getId());
            }
            return;
        }
        if (input.hatch()) {
            if (this instanceof Pantsir truck && input.interior()) {
                int door=truck.lookedAtDoor(sender);
                if (door!=0) toggleHatch(door);
            } else toggleHatch(role);
        }
        if (role == GUNNER || role == COMMANDER) {
            if (input.radar()) {
                if (radarOn()) radarRelease++;
                entityData.set(RADAR,radarOn() ? 0 : -1);
                playSound(SoundEvents.UI_BUTTON_CLICK.value(),0.45f,radarOn() ? 1.4f : 0.8f);
            }
            if (input.lock() && tickCount>=nextRadarInput) {
                nextRadarInput = tickCount+3;
                if (!radarOn()) {
                    sender.displayClientMessage(Component.translatable("kvn.sky.radar_off"),true);
                } else if (lockId()>0 && (input.selection()==0 || lockId()==input.selection())) {
                    radarRelease++;
                    entityData.set(RADAR,-1);
                } else {
                    var sweep = SkyRadar.Sweep.capture(this,sender,SkyRadar.contacts(this));
                    // The console can nominate a distant contact outside the player's view.
                    // Only a fresh server scan can confirm the requested track.
                    var target = input.selection()==0
                            ? SkyRadar.select(sweep.contacts(),level(),camera(role,1),sender.getLookAngle())
                            : sweep.contacts().stream().filter(c -> c.id()==input.selection()).findFirst().orElse(null);
                    if (target == null) sender.displayClientMessage(Component.translatable("kvn.sky.no_target"),true);
                    else {
                        entityData.set(RADAR,target.id());
                        playSound(SoundEvents.EXPERIENCE_ORB_PICKUP,0.65f,1.7f);
                    }
                }
            }
        }
        if (role == DRIVER) {
            if (input.parking()) toggleParking(sender);
            throttle = Mth.clamp(input.throttle(), -1, 1);
            steer = Mth.clamp(input.steer(), -1, 1);
            driveUntil = tickCount + 5;
        } else if (role == GUNNER) {
            lookAroundUntil = input.interior() ? tickCount+5 : 0;
            fireUntil = input.action() && !input.interior() ? tickCount + 4 : 0;
            if (input.reload() && reload() == 0 && needsReload()) {
                entityData.set(RELOAD, RELOAD_TICKS);
                playSound(SoundEvents.IRON_TRAPDOOR_OPEN, 1, 0.75f);
            }
            if (input.missile() && !input.interior() && this instanceof Pantsir truck) truck.launch(sender);
        } else if (role == COMMANDER && input.action()) {
            var hit = SkySight.trace(this, camera(COMMANDER, 1), sender.getLookAngle());
            entityData.set(MARK, Optional.of(BlockPos.containing(hit.point())));
            entityData.set(MARK_ENTITY, hit.entity() == null ? -1 : hit.entity().getId());
            markedUntil = tickCount + 20 * 15;
            playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.3f);
        }
    }

    public int ammo() { return entityData.get(AMMO); }
    public int capacity() { return CAPACITY; }
    boolean needsReload() { return ammo()<capacity(); }
    void reloaded() { entityData.set(AMMO,capacity()); }
    public boolean canFire() { return reload()==0 && ammo()>0; }
    int shotCount() { return Math.min(ammo(),1); }
    public void beginRecoil(float partial) {
        shotTick=tickCount;
        shotPartial=partial;
    }

    public float shotAge(float partial) { return (tickCount-shotTick)+partial-shotPartial; }

    public float recoil(float partial) { return SkyArmor.stroke(shotAge(partial)); }
    public int reload() { return entityData.get(RELOAD); }
    public boolean radarOn() { return entityData.get(RADAR)!=0; }
    public int lockId() { return entityData.get(RADAR); }
    int radarRelease() { return radarRelease; }
    public int sightState() { return entityData.get(SIGHT); }
    public Vec3 lead(float partial) {
        if (!level().isClientSide) return new Vec3(entityData.get(LEAD));
        return new Vec3(oldCorrection).lerp(new Vec3(correction),partial);
    }
    Entity lockedTarget() {
        int id = entityData.get(RADAR);
        return id > 0 ? level().getEntity(id) : null;
    }

    public Vec3 casePort(float partial) {
        return worldPoint(turretPoint(24,47,10,partial),partial);
    }

    public int radarRange() { return SkyRadar.RANGE; }
    /** Whether the antenna cannot see in this direction at any distance. */
    boolean radarBlind(Vec3 direction) { return false; }

    public Vec3 radarOrigin(float partial) {
        var p = SkyArmor.SCANNER;
        return worldPoint(turretPoint(p.x,p.y+10,p.z,partial),partial);
    }

    /** Keeps a contact for a moment while new chunks under the beam are looked up.
     * One that has not been seen yet has to wait for a clear line. */
    boolean echo(Entity e,SkyRadar.Sight sight) {
        if (sight==SkyRadar.Sight.UNKNOWN) return echoes.containsKey(e.getId()) && tickCount-echoes.get(e.getId())<ECHO_TICKS;
        if (sight==SkyRadar.Sight.CLEAR) echoes.put(e.getId(),tickCount);
        else echoes.remove(e.getId());
        return sight==SkyRadar.Sight.CLEAR;
    }

    private Entity scan() {
        if (tickCount%200==0) echoes.values().removeIf((int tick)->tickCount-tick>=ECHO_TICKS);
        if (!isVehicle() && radarOn()) entityData.set(RADAR,0);
        scanRate = Mth.approach(scanRate,radarOn() ? 6 : 0,0.45f);
        if (scanRate > 0) {
            gun = new Vector3f(gun.x,gun.y,Mth.wrapDegrees(gun.z+scanRate));
            entityData.set(GUN,gun);
        }
        if (radarOn() && tickCount%4 == 0) {
            var gunner = occupant(GUNNER);
            var commander = occupant(COMMANDER);
            if (gunner != null || commander != null) {
                var echoes = SkyRadar.contacts(this);
                if (gunner instanceof ServerPlayer p) FlightControl.sweep(p,SkyRadar.Sweep.capture(this,p,echoes));
                if (commander instanceof ServerPlayer p) FlightControl.sweep(p,SkyRadar.Sweep.capture(this,p,echoes));
            }
        }
        if (entityData.get(RADAR)<=0) return null;
        Entity target = lockedTarget();
        if (SkyRadar.visible(this,radarOrigin(1),target)) return target;
        entityData.set(RADAR,-1);
        playSound(SoundEvents.EXPERIENCE_ORB_PICKUP,0.45f,0.6f);
        return null;
    }

    public Vec3 marker(float partial) {
        int id = entityData.get(MARK_ENTITY);
        Entity target = id < 0 ? null : level().getEntity(id);
        if (target != null) return target.getPosition(partial).add(0,target.getBbHeight()*0.5,0);
        return entityData.get(MARK).map(Vec3::atCenterOf).orElse(null);
    }

    @Override public void tick() {
        super.tick();
        hatches();
        if (level().isClientSide) {
            interpolate();
            return;
        }
        drive();
        cannon.tick((ServerLevel)level(),this);
        if (reload() > 0) {
            entityData.set(RELOAD, reload()-1);
            if (reload() == 0) {
                reloaded();
                playSound(SoundEvents.IRON_TRAPDOOR_CLOSE, 1, 0.85f);
            }
        }
        if (markedUntil != 0 && tickCount >= markedUntil) {
            markedUntil = 0;
            entityData.set(MARK, Optional.empty());
            entityData.set(MARK_ENTITY, -1);
        }
        Player gunner = occupant(GUNNER);
        Entity contact = scan();
        if (contact == null && trackedId!=0) {
            trackedId = 0;
            samples = 0;
            entityData.set(SIGHT,ACQUIRING);
            entityData.set(LEAD,new Vector3f());
        }
        if (barrelImpulse!=0) {
            drive.parkTurret();
            boolean stopped=moveGun(Mth.wrapDegrees(gun.x+barrelImpulse),gun.y);
            barrelImpulse*=0.72f;
            if (stopped || Math.abs(barrelImpulse)<0.09f) barrelImpulse=0;
            entityData.set(GUN,gun);
            if (contact!=null) {
                track(contact);
                entityData.set(SIGHT,BLOCKED);
            }
        } else if (gunner != null && gunner.isAlive() && !gunner.isSpectator()
                && (contact!=null || tickCount>=lookAroundUntil)) aim(gunner,contact);
        else {
            drive.parkTurret();
            if (contact!=null) {
                track(contact);
                entityData.set(SIGHT,samples<6 ? ACQUIRING : TRACKING);
            }
        }
        setBoundingBox(makeBoundingBox());
        separateMobs();
    }

    // The chassis moves by setPos, outside vanilla's Entity.move collision
    // response. Resolve the opposite direction as well when we drive into a mob.
    private void separateMobs() {
        var body=armor();
        for (var mob : level().getEntitiesOfClass(Mob.class,body.bounds(),
                m->m.isAlive() && !m.noPhysics && !m.isPassenger() && !m.isPassengerOfSameVehicle(this))) {
            var box=mob.getBoundingBox();
            if (!body.overlaps(box)) continue;
            var forward=Vec3.directionFromRotation(0,getYRot());
            var side=new Vec3(-forward.z,0,forward.x);
            var relative=box.getCenter().subtract(position());
            if (relative.dot(forward)<0) forward=forward.reverse();
            if (relative.dot(side)<0) side=side.reverse();
            Vec3 best=null;
            for (var direction : List.of(side,forward,new Vec3(0,1,0),side.reverse())) {
                double limit=direction.y>0 ? 1.1 : 2.6;
                if (best!=null) limit=Math.min(limit,best.length());
                double lo=0, hi=Math.min(0.035,limit);
                while (hi<limit && body.overlaps(box.move(direction.scale(hi)))) {
                    lo=hi;
                    hi=Math.min(limit,hi*2);
                }
                if (body.overlaps(box.move(direction.scale(hi)))) continue;
                for (int i=0;i<7;i++) {
                    double mid=(lo+hi)*0.5;
                    if (body.overlaps(box.move(direction.scale(mid)))) lo=mid;
                    else hi=mid;
                }
                var push=Entity.collideBoundingBox(mob,direction.scale(hi+0.002),box,level(),List.of());
                if ((best==null || push.lengthSqr()<best.lengthSqr()) && !body.overlaps(box.move(push))) best=push;
            }
            if (best==null) continue;
            mob.setPos(mob.position().add(best));
            var n=best.normalize();
            var v=mob.getDeltaMovement();
            mob.setDeltaMovement(v.subtract(n.scale(Math.min(0,v.dot(n)))));
        }
    }

    private SkyBallistics.Solution track(Entity contact) {
        Vec3 center = SkyRadar.center(contact,1);
        Vec3 velocity = contact.getDeltaMovement();
        samples = NativeCommon.trackContact(contactHistory, trackedId == contact.getId() ? samples : 0,
                center.x, center.y, center.z, velocity.x, velocity.y, velocity.z);
        trackedId = contact.getId();
        Vec3 motion = new Vec3(contactHistory[3], contactHistory[4], contactHistory[5]);
        var solution = SkyBallistics.solve(camera(GUNNER,1),getDeltaMovement(),center,motion,SkyBallistics.speed(this));
        cannon.route.lock((ServerLevel)level(),this,center,motion,solution);
        entityData.set(LEAD,solution.aim().subtract(center).toVector3f());
        return solution;
    }

    private void aim(Player gunner, Entity contact) {
        var solution = contact == null ? null : track(contact);
        Vec3 direction = solution == null ? gunner.getLookAngle()
                : solution.aim().subtract(camera(GUNNER,1)).normalize();
        Vector3f local = orientation(1).transformInverse(direction.toVector3f());
        float azimuth = (float)Math.atan2(-local.x, -local.z) * Mth.RAD_TO_DEG;
        float elevation = (float)Math.asin(Mth.clamp(local.y, -1, 1)) * Mth.RAD_TO_DEG;
        drive.follow(contact!=null,azimuth,elevation);
        boolean obstructed=moveGun(drive.traverse(gun.x,azimuth),
                drive.elevate(gun.y,Mth.clamp(elevation,MIN_ELEVATION,MAX_ELEVATION)));
        entityData.set(GUN, gun);
        if (solution!=null) {
            Vec3 pivot = camera(GUNNER,1);
            Vec3 ray = solution.aim().subtract(pivot);
            Vec3 barrel = barrelDirection(1);
            boolean inRange = solution.inRange() && elevation >= MIN_ELEVATION && elevation <= MAX_ELEVATION;
            int state = NativeCommon.sightState(samples, inRange, obstructed,
                    ray.x, ray.y, ray.z, barrel.x, barrel.y, barrel.z);
            if (state == READY) state = SkySight.clearance(this,pivot,barrel,solution.ticks());
            entityData.set(SIGHT,state);
        }
        if (fireUntil <= tickCount || tickCount < nextShot || !canFire()) return;
        nextShot = tickCount + 2;
        int count=shotCount();
        entityData.set(AMMO, ammo() - count);
        if (this instanceof Pantsir truck) truck.salvo((ServerLevel)level(),gunner,count,solution);
        else cannon.fire((ServerLevel) level(), this, gunner, camera(GUNNER,1), barrelDirection(1));
        beginRecoil(1);
    }

    private void deflect(float impulse) {
        if (tickCount<nextDeflection || barrelImpulse!=0) return;
        barrelImpulse=Mth.clamp(impulse,-3.6f,3.6f);
        nextDeflection=tickCount+18;
    }

    // The horizontal lever arm determines which way the turret is pushed.
    // At dead centre prefer the direction opposing the chassis rotation.
    void barrelImpact(AABB block) {
        var side=orientation(1).rotateY(gun.x*Mth.DEG_TO_RAD).transform(new Vector3f(-1,0,0));
        var pivot=worldPoint(new Vec3(0,45.1,18.32),1);
        double offset=block.getCenter().subtract(pivot).dot(new Vec3(side));
        double motion=Math.abs(drive.speed)+0.12*Math.abs(drive.turn);
        if (motion<0.018) return;
        double sign=Math.abs(offset)>0.01 ? -offset : drive.turn;
        deflect((float)Math.copySign(0.75+3.8*motion,sign));
    }

    // Check the moving parts on the server for both mouse and radar inputs.
    // Resolve the axes separately so a blocked barrel can still be lifted.
    private boolean moveGun(float yaw,float pitch) {
        float turn=Mth.wrapDegrees(yaw-gun.x), lift=pitch-gun.y;
        if (turn==0 && lift==0) return false;
        var before=armor();
        var after=new SkyArmor(this,yaw,pitch);
        var area=before.towerBounds().minmax(after.towerBounds()).inflate(0.004);
        var obstacles=new java.util.ArrayList<AABB>();
        for (var shape:level().getBlockCollisions(this,area)) {
            for (var block:shape.toAabbs()) if (!foliage(block)) obstacles.add(block);
        }
        var touched=turnContact(before,after,obstacles);
        if (touched==null && !obstacles.isEmpty()) {
            touched=turnContact(before,new SkyArmor(this,gun.x+turn*0.5f,gun.y+lift*0.5f),obstacles);
        }
        if (touched==null) {
            gun=new Vector3f(yaw,pitch,gun.z);
            return false;
        }
        float a=turnFraction(before,obstacles,gun.x,gun.y,turn,0);
        float x=Mth.wrapDegrees(gun.x+turn*a);
        var pivot=a==0 ? before : new SkyArmor(this,x,gun.y);
        float b=turnFraction(pivot,obstacles,x,gun.y,0,lift);
        gun=new Vector3f(x,gun.y+lift*b,gun.z);
        drive.stopAtContact(a<1,b<1);
        if (a<1 && touched.part==OrientedBox.Part.BARREL && Math.abs(turn)>0.25f) {
            deflect(-turn*0.86f);
        }
        return a<1 || b<1;
    }

    private static OrientedBox turnContact(SkyArmor from,SkyArmor to,List<AABB> blocks) {
        for (var block:blocks) {
            var part=to.entering(block,from,true);
            if (part!=null) return part;
        }
        return null;
    }

    private float turnFraction(SkyArmor from,List<AABB> blocks,float x,float y,float dx,float dy) {
        if (dx==0 && dy==0) return 1;
        float low=0,high=1;
        if (turnContact(from,new SkyArmor(this,x+dx*0.5f,y+dy*0.5f),blocks)==null) {
            if (turnContact(from,new SkyArmor(this,x+dx,y+dy),blocks)==null) return 1;
            low=0.5f;
        } else high=0.5f;
        for (int i=0;i<5;i++) {
            float t=(low+high)*0.5f;
            if (turnContact(from,new SkyArmor(this,x+dx*t,y+dy*t),blocks)==null) low=t;
            else high=t;
        }
        return low;
    }

    public Vec3 barrelDirection(float partial) {
        var rotation = orientation(partial).rotateY(traverse(partial) * Mth.DEG_TO_RAD)
                .rotateX(elevation(partial) * Mth.DEG_TO_RAD);
        return new Vec3(rotation.transform(new Vector3f(0,0,-1)));
    }

    public Vec3 muzzle(float partial) {
        return camera(GUNNER,partial).add(barrelDirection(partial)
                .scale(SkyBallistics.MUZZLE-recoil(partial)/16.0));
    }

    Vec3 turretPoint(double x, double y, double z, float partial) {
        return new Vec3(x, y, z-18.32).yRot(traverse(partial)*Mth.DEG_TO_RAD).add(0,0,18.32);
    }

    Vec3 worldPoint(Vec3 model, float partial) {
        return getPosition(partial).add(new Vec3(orientation(partial).transform(model.scale(1/16.0).toVector3f())));
    }

    // The optic rides above the left cheek. Keep its position independent
    // from the trunnion used by the gun, lead solver and trajectory checks.
    public Vec3 gunnerEye(float partial) {
        return worldPoint(turretPoint(-12.8,58.6,9.8,partial),partial);
    }

    public Vec3 seatEye(int role,float partial) {
        float rise=1.7f*(1-cabin.seated(role,partial));
        return worldPoint(role==DRIVER ? new Vec3(8.55,26.7+rise,-21.3)
                : turretPoint(role==GUNNER ? -11.72 : 11.72,42.2+rise,20.2,partial),partial);
    }

    public Vec3 camera(int role, float partial) {
        return switch (role) {
            case DRIVER -> worldPoint(new Vec3(8.55, 41, -24), partial);
            case GUNNER -> worldPoint(turretPoint(0, 45.1, -1.28, partial), partial);
            case COMMANDER -> worldPoint(turretPoint(11.72, 65, 20.33, partial), partial);
            default -> worldPoint(new Vec3(0,26.4,0),partial).add(0,1.05,0);
        };
    }

    public float seatHeading(int role,float partial) {
        return heading(partial)-(role==DRIVER ? 0 : traverse(partial));
    }

    public float heading(float partial) {
        return Mth.rotLerp(partial, oldHull.z*Mth.RAD_TO_DEG, hull.z*Mth.RAD_TO_DEG);
    }

    public Quaternionf orientation(float partial) {
        var q=new Quaternionf().rotationYXZ((float)Math.PI-hull.z,hull.x,hull.y);
        return partial==1 ? q : new Quaternionf().rotationYXZ((float)Math.PI-oldHull.z,oldHull.x,oldHull.y)
                .slerp(q,partial);
    }

    public float traverse(float partial) { return Mth.rotLerp(partial, oldGun.x, gun.x); }
    public float elevation(float partial) { return Mth.lerp(partial, oldGun.y, gun.y); }
    public float radarAngle(float partial) { return Mth.rotLerp(partial,oldGun.z,gun.z); }
    public Quaternionf antennaBend(int side,float partial,float scale) {
        return whips[side].bend(partial,scale);
    }
    public double trackDistance(int side, float partial) { return Mth.lerp(partial, previous[side], distance[side]); }
    public SkyCabin cabin() { return cabin; }
    public int speedKmh() { return entityData.get(SPEED_KMH); }
    public float engineLoad() { return entityData.get(ENGINE_LOAD)/100f; }
    public Vec3 enginePosition() { return worldPoint(new Vec3(0,25,50),1); }
    public Vec3 exhaust(float x,float age,float partial) {
        return worldPoint(new Vec3(x,21+0.11*age*age,61.9+1.82*age),partial);
    }
    public long previousWheels(int side) { return oldWheels[side]; }
    public long currentWheels(int side) { return wheels[side]; }
    public float wheelHeight(int side, int index, float partial) {
        return NativeCommon.wheelHeight(oldWheels[side], wheels[side], index, partial);
    }

    public float beltLift(int side, float z, float partial) {
        return NativeCommon.beltLift(oldWheels[side], wheels[side], z, partial);
    }

    public Vec3 massCenter() { return point(SkyChassis.P.com); }
    public double load(int side,int wheel) {
        return ((entityData.get(LOADS.get(side))>>>((wheel-1)*8))&255)*1000.;
    }
    public double beltSpeed(int side) { return (distance[side]-previous[side])*20; }

    private void syncHull() {
        entityData.set(LINKS,new Vector3f((float)(body.travel[0]%256),(float)(body.travel[1]%256),0));
        hull = new Vector3f((float)suspension.pitch, (float)suspension.roll, getYRot()*Mth.DEG_TO_RAD);
        entityData.set(HULL, hull);
        for (int side=0; side<2; side++) {
            long loads=0;
            if (this instanceof Pantsir p) {
                for (int i=1;i<=4;i++) loads|=Math.min(255L,Math.round(p.truck.load(side,i)/1000))<<((i-1)*8);
            } else for (int i=1;i<=7;i++) loads|=Math.min(255L,Math.round(body.load[side*9+i]/1000))<<((i-1)*8);
            entityData.set(LOADS.get(side),loads);
            long packed = this instanceof Pantsir p ? p.truck.packed(side) : NativeCommon.packWheels(body.stroke, side);
            wheels[side] = packed;
            entityData.set(WHEELS.get(side), packed);
        }
    }

    @Override public void lerpTo(double x, double y, double z, float yaw, float pitch, int count) {
        setRot(yaw, pitch);
        if (steps > 0 && x == destination.x && y == destination.y && z == destination.z) return;
        destination = new Vec3(x,y,z);
        steps = Math.clamp(count, 1, 2);
    }

    // Rotation-only packets reuse the current interpolation target.
    @Override public double lerpTargetX() { return steps > 0 ? destination.x : getX(); }
    @Override public double lerpTargetY() { return steps > 0 ? destination.y : getY(); }
    @Override public double lerpTargetZ() { return steps > 0 ? destination.z : getZ(); }

    private void interpolate() {
        cabin.tick(entityData.get(DRIVER_INPUT),entityData.get(SEATS.get(0)),
                entityData.get(SEATS.get(1)),entityData.get(SEATS.get(2)));
        cabin.belts(entityData.get(BELTS));
        if (this instanceof Pantsir) {
            for (int role=DRIVER;role<=COMMANDER;role++) {
                if (cabin.belt(role,0)<0.76f && cabin.belt(role,1)>=0.76f) {
                    var seat=seatEye(role,1);
                    level().playLocalSound(seat.x,seat.y,seat.z,SoundEvents.TRIPWIRE_CLICK_ON,
                            net.minecraft.sounds.SoundSource.PLAYERS,0.48f,1.45f,false);
                }
            }
        }
        Vec3 start = position();
        oldHull = hull;
        oldGun = gun;
        oldCorrection = correction;
        correction = entityData.get(LEAD);
        hull = entityData.get(HULL);
        gun = entityData.get(GUN);
        if (tickCount <= 1) {
            oldHull = hull;
            oldGun = gun;
        }
        cabin.turret(Mth.wrapDegrees(gun.x-oldGun.x),gun.y-oldGun.y);
        Vec3 next = steps > 0 ? start.lerp(destination, 1.0 / steps--) : start;
        float delta=Mth.wrapDegrees((hull.z-oldHull.z)*Mth.RAD_TO_DEG);
        var links=entityData.get(LINKS);
        for (int side=0; side<2; side++) {
            oldWheels[side] = wheels[side];
            wheels[side] = entityData.get(WHEELS.get(side));
            double phase=side==0 ? links.x : links.y;
            previous[side]=distance[side];
            distance[side]+=Math.IEEEremainder(phase-distance[side],256);
            if (tickCount<=1) previous[side]=distance[side];
        }
        setPos(next);
        var frame = orientation(1).rotateY(traverse(1)*Mth.DEG_TO_RAD);
        for (int i=0;i<whips.length;i++) {
            var root = this instanceof Pantsir
                    ? worldPoint(turretPoint(i==0 ? -8.47 : 8.47,67.46,44.77,1),1)
                    : worldPoint(turretPoint(i==0 ? -13.66 : 13.66,55.99,43.41,1),1);
            whips[i].step(root,frame,i);
        }
        Player driver = occupant(DRIVER);
        boolean driving = driver != null && driver.isLocalPlayer();
        if (driving) {
            float change = localDriver ? delta : Mth.wrapDegrees(hull.z*Mth.RAD_TO_DEG-driver.getYRot());
            driver.setYRot(driver.getYRot()+change);
            if (!localDriver) driver.yRotO += change;
        }
        localDriver = driving;
    }

    private static Vec3 point(org.joml.Vector3d p) { return new Vec3(p.x,p.y,p.z); }

    private void ready() {
        if (!initialized || body.origin.distanceSquared(getX(),getY(),getZ())>1e-7) {
            body.place(getX(),getY(),getZ(),Math.toRadians(getYRot()),suspension.pitch,suspension.roll);
            initialized=true;
        }
    }

    SkyChassis collisionBody() {
        ready();
        rest=0;
        return body;
    }

    private void drive() {
        if (this instanceof Pantsir p) {
            if (tickCount >= driveUntil || occupant(DRIVER)==null) throttle=steer=0;
            Vec3 next=p.truck.step(p,throttle,steer);
            p.shift(throttle);
            drive.speed=p.truck.speed;
            drive.turn=p.truck.turn;
            suspension.pitch=p.truck.pitch;
            suspension.roll=p.truck.roll;
            entityData.set(ENGINE_LOAD, NativeCommon.engineLoad(drive.speed,throttle,0));
            entityData.set(DRIVER_INPUT,SkyCabin.input(steer,throttle,drive.speed));
            setYRot(p.truck.yaw);
            setDeltaMovement(next.subtract(position()));
            entityData.set(SPEED_KMH,(byte)Math.round(Math.clamp(drive.speed*72,-127,127)));
            syncHull();
            setPos(next);
            setOnGround(p.truck.grounded);
            checkInsideBlocks();
            return;
        }
        ready();
        body.parked=parkingBrake();
        if (body.parked || tickCount>=driveUntil || occupant(DRIVER)==null) throttle=steer=0;
        entityData.set(ENGINE_LOAD,NativeCommon.engineLoad(drive.speed,throttle,steer));
        entityData.set(DRIVER_INPUT,body.parked ? PARKED : SkyCabin.input(steer,throttle,drive.speed));
        if (rest>=12 && throttle==0 && steer==0 && tickCount%8!=0 && body.velocity.lengthSquared()<1e-8) {
            setDeltaMovement(Vec3.ZERO);
            return;
        }
        boolean unchanged=ground.capture(this,body);
        if (rest>=12 && throttle==0 && steer==0 && unchanged && body.velocity.lengthSquared()<1e-8
                && body.momentum.lengthSquared()<1e-8) {
            setDeltaMovement(Vec3.ZERO);
            return;
        }
        if (!unchanged && rest>=12) rest=0;
        var nearby=level().getEntities(this,armor().bounds().expandTowards(point(body.velocity).scale(.05)).inflate(.35),
                e->e instanceof SkyRanger && e.isAlive());
        var start=new org.joml.Vector3d();
        var previousRotation=new org.joml.Quaterniond();
        for (int i=0;i<SkyProfile.STEPS;i++) {
            start.set(body.center);
            previousRotation.set(body.rotation);
            suspension.pitch=body.angles.x;
            suspension.roll=body.angles.z;
            suspension.vertical=body.velocity.y/20;
            var forward=Vec3.directionFromRotation(0,(float)Math.toDegrees(Math.PI-body.angles.y));
            var keel=point(body.center).add(0,-SkyChassis.P.com.y,0);
            suspension.sampleWater(level(),keel,forward,body.groundSpeed/20);
            ground.step(body,suspension,throttle,steer);
            if (body.center.y<SkyChassis.P.com.y+suspension.entryLimit()) {
                body.center.y=SkyChassis.P.com.y+suspension.entryLimit();
                body.velocity.y=Math.max(-2.4,body.velocity.y);
                body.axes();
            }
            ground.resolve(this,body,suspension,start,previousRotation);
            if (!nearby.isEmpty()) vehicles(nearby,start,previousRotation);
        }
        if (body.grounded && throttle==0 && steer==0 && suspension.immersion()==0
                && body.velocity.lengthSquared()+body.omega.lengthSquared()*3<0.0025) {
            if (++rest>=12) {
                body.velocity.zero();
                body.momentum.zero();
                body.axes();
                java.util.Arrays.fill(body.belt,0);
            }
        } else rest=0;
        drive.speed=body.groundSpeed/20;
        drive.turn=Math.toDegrees(body.turn)/20;
        suspension.pitch=body.angles.x;
        suspension.roll=body.angles.z;
        setYRot(Mth.wrapDegrees((float)Math.toDegrees(Math.PI-body.angles.y)));
        setDeltaMovement(point(body.origin).subtract(position()));
        entityData.set(SPEED_KMH,(byte)Math.round(Math.clamp(body.groundSpeed*3.6,-127,127)));
        syncHull();
        setPos(point(body.origin));
        setOnGround(body.grounded);
        checkInsideBlocks();
    }

    private void vehicles(List<Entity> nearby,org.joml.Vector3d start,org.joml.Quaterniond prior) {
        var base=point(prior.transform(SkyChassis.P.com,new org.joml.Vector3d()).negate().add(start));
        var shape=new SkyArmor(this,1,base,new Quaternionf(prior));
        var motion=point(body.origin).subtract(base);
        // Section iteration order is unrelated to the order of impacts.
        SkyRanger hit=null;
        SkyArmor turned=null;
        double first=1;
        boolean turnBlocked=false;
        var hitPoint=new org.joml.Vector3d();
        var normal=new org.joml.Vector3d();
        for (var entity:nearby) {
            var other=(SkyRanger)entity;
            var target=other.armor();
            var contact=new org.joml.Vector3d();
            var surface=new org.joml.Vector3d();
            double t=shape.driveContact(target,motion,contact,other instanceof Pantsir ? surface : null);
            boolean rotate=t>=1;
            if (rotate) {
                if (Math.abs(prior.dot(body.rotation))>=1-1e-14) continue;
                if (turned==null) turned=new SkyArmor(this,1,point(body.origin),new Quaternionf(body.rotation));
                if (turned.driveContact(target,Vec3.ZERO)>=1 || shape.driveContact(target,Vec3.ZERO)<1) continue;
                t=0;
            }
            if (t>=first) continue;
            var center=other.position().add(OrientedBox.rotate(other.orientation(1),other.massCenter()));
            var otherCenter=new org.joml.Vector3d(center.x,center.y,center.z);
            var n=other instanceof Pantsir && !rotate ? surface : start.sub(otherCenter,new org.joml.Vector3d()).normalize();
            if (!n.isFinite()) continue;
            if (Math.abs(n.y)<0.28) n.set(n.x,0,n.z).normalize();
            if (motion.dot(point(n))>=0 && !rotate) continue;
            if (rotate) start.lerp(otherCenter,0.5,contact);
            hit=other;
            hitPoint.set(contact);
            normal.set(n);
            first=t;
            turnBlocked=rotate;
            if (first==0) break;
        }
        if (hit==null) return;
        if (hit instanceof Pantsir p) p.truck.collide(p,body,point(hitPoint),point(normal).reverse());
        else body.collide(hit.collisionBody(),hitPoint,normal);
        body.center.lerp(start,1-Math.max(0,first-0.00001));
        if (turnBlocked) body.rotation.set(prior);
        body.axes();
    }

    boolean foliage(AABB box) {
        return level().getBlockState(BlockPos.containing(box.getCenter())).is(net.minecraft.tags.BlockTags.LEAVES);
    }

    private boolean blocked(SkyArmor candidate) {
        for (var shape:level().getBlockCollisions(this,candidate.bounds()))
            for (AABB box:shape.toAabbs()) if (!foliage(box) && candidate.overlaps(box)) return true;
        return false;
    }

    private static void saveVector(CompoundTag tag,String key,org.joml.Vector3d v) {
        tag.putDouble(key+"X",v.x);
        tag.putDouble(key+"Y",v.y);
        tag.putDouble(key+"Z",v.z);
    }

    private static void readVector(CompoundTag tag,String key,org.joml.Vector3d v) {
        v.set(tag.getDouble(key+"X"),tag.getDouble(key+"Y"),tag.getDouble(key+"Z"));
        if (!v.isFinite()) v.zero();
    }

    void writeWeapon(CompoundTag tag) {
        tag.putInt("Ammo", ammo());
        tag.putInt("AmmoCapacity",capacity());
        tag.putInt("Reload", reload());
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Hatches",entityData.get(HATCHES));
        tag.putBoolean("ParkingBrake",parkingBrake());
        writeWeapon(tag);
        tag.putFloat("Traverse", gun.x);
        tag.putFloat("Elevation", gun.y);
        tag.putFloat("Scanner",gun.z);
        tag.putDouble("Pitch", suspension.pitch);
        tag.putDouble("Roll", suspension.roll);
        saveVector(tag,"ChassisVelocity",body.velocity);
        saveVector(tag,"ChassisMomentum",body.momentum);
    }

    void readWeapon(CompoundTag tag) {
        if (tag.contains("Ammo")) {
            int rounds=tag.getInt("Ammo");
            // Only the original 35-round feed lacks both format markers.
            // A nearly empty 256-round belt must stay empty across save/load.
            if (!(this instanceof Pantsir) && !tag.contains("AmmoCapacity") && !tag.contains("BarrelHeat") && rounds>=0 && rounds<=35)
                rounds+=CAPACITY-35;
            // Upgrade full legacy belts once. Preserve partial and empty loads.
            if (tag.getInt("AmmoCapacity")==CAPACITY && rounds==CAPACITY) rounds=capacity();
            entityData.set(AMMO,Mth.clamp(rounds,0,capacity()));
        }
        entityData.set(RELOAD, Mth.clamp(tag.getInt("Reload"), 0, RELOAD_TICKS));
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        currentLids = lastLids = tag.getInt("Hatches");
        entityData.set(HATCHES,currentLids);
        readWeapon(tag);
        if (!(this instanceof Pantsir)) entityData.set(DRIVER_INPUT,tag.getBoolean("ParkingBrake") ? PARKED : (byte)0);
        gun = new Vector3f(tag.getFloat("Traverse"),Mth.clamp(tag.getFloat("Elevation"),MIN_ELEVATION,MAX_ELEVATION),
                tag.getFloat("Scanner"));
        entityData.set(GUN, gun);
        suspension.pitch = tag.getDouble("Pitch");
        suspension.roll = tag.getDouble("Roll");
        readVector(tag,"ChassisVelocity",body.velocity);
        readVector(tag,"ChassisMomentum",body.momentum);
        initialized=false;
        ready();
        syncHull();
        setBoundingBox(makeBoundingBox());
    }
}
