package dev.kvn;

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

public final class SkyRanger extends Entity {
    public static final int DRIVER = 1, GUNNER = 2, COMMANDER = 3;
    public static final int CAPACITY = 256, RELOAD_TICKS = 60;
    // Negative heat keeps the cutout engaged until fully cooled, even across reloads.
    private static final int HEAT_PER_SHOT=12, MAX_HEAT=100*HEAT_PER_SHOT;
    private static final int COOLING_TICKS=12*20;
    private static final EntityDataAccessor<Integer> HEAT=integer();
    public static final float MIN_ELEVATION = -10, MAX_ELEVATION = 89;
    private static final List<EntityDataAccessor<Integer>> SEATS = List.of(integer(), integer(), integer());
    private static final EntityDataAccessor<Integer> AMMO = integer(), RELOAD = integer(), MARK_ENTITY = integer();
    // Three byte-sized animation cursors, followed by three target-open bits.
    private static final EntityDataAccessor<Integer> HATCHES = integer(), BELTS = integer();
    // 0 = off, -1 = search, positive = server-selected contact.
    private static final EntityDataAccessor<Integer> RADAR = integer();
    private static final EntityDataAccessor<Integer> SIGHT = integer();
    private static final EntityDataAccessor<Byte> DRIVER_INPUT =
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Byte> SPEED_KMH =
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Byte> ENGINE_LOAD =
            SynchedEntityData.defineId(SkyRanger.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Vector3f> LEAD =
            SynchedEntityData.defineId(SkyRanger.class,EntityDataSerializers.VECTOR3);
    public static final int ACQUIRING = 0, TRACKING = 1, READY = 2, LIMIT = 3, BLOCKED = 4;
    private final SkySight cannon = new SkySight();
    private int lookAroundUntil;
    private float barrelImpulse;
    private int nextDeflection;
    private int trackedId, samples;
    private final double[] contactHistory = new double[6]; // XYZ, filtered velocity
    private Vector3f correction = new Vector3f(), oldCorrection = correction;
    private int nextRadarInput;
    private float scanRate;
    private final SkyWhip[] whips = {new SkyWhip(),new SkyWhip()};
    private int currentLids, lastLids, boardingSeat, armorLids;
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
    private SkyTumble tumble;
    private final SkyDrive drive = new SkyDrive();
    private Vec3 pushVelocity=Vec3.ZERO;
    private final SkyCabin cabin = new SkyCabin();
    private int throttle, steer, driveUntil, fireUntil, nextShot, markedUntil;
    private int shotTick=-10;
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
        builder.define(HULL, new Vector3f());
        builder.define(GUN, new Vector3f());
        builder.define(AMMO, CAPACITY);
        builder.define(HEAT,0);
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
        public Deploy() { super(new Properties().stacksTo(1)); }

        @Override public InteractionResult useOn(UseOnContext context) {
            var player = context.getPlayer();
            var level = context.getLevel();
            var pos = context.getClickedPos().above();
            if (player == null || context.getClickedFace() != Direction.UP || !level.mayInteract(player, pos)
                    || !player.mayUseItemAt(pos, Direction.UP, context.getItemInHand())) return InteractionResult.FAIL;
            if (level.isClientSide) return InteractionResult.SUCCESS;
            var vehicle = KvnMod.SKYRANGER_ENTITY.get().create(level);
            if (vehicle == null) return InteractionResult.FAIL;
            vehicle.setYRot(player.getDirection().toYRot());
            vehicle.setPos(pos.getX() + 0.5, context.getClickLocation().y, pos.getZ() + 0.5);
            if (StackData.contains(context.getItemInHand(),"Ammo"))
                vehicle.readWeapon(StackData.read(context.getItemInHand()));
            vehicle.syncHull();
            vehicle.setBoundingBox(vehicle.makeBoundingBox());
            var box = vehicle.getBoundingBox();
            if (box.maxY > level.getMaxBuildHeight() || !level.getWorldBorder().isWithinBounds(box)
                    || vehicle.blocked(vehicle.armor(),null,false) || !level.getEntitiesOfClass(SkyRanger.class, box).isEmpty()) {
                player.displayClientMessage(Component.translatable("kvn.sky.space"), true);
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
    private static int openFlag(int role) { return 1 << (23+role); }

    public float hatchTime(int role, float partial) {
        return Mth.lerp(partial,frame(lastLids,role),frame(currentLids,role));
    }

    private void hatches() {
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

    private void toggleHatch(int role) {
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
        Vec3 offset = role == DRIVER ? new Vec3(8.55, 10, -21.48)
                : turretPoint(role == GUNNER ? -11.72 : 11.72, 24.62, 20.33, 1);
        Vec3 position = worldPoint(offset, 1);
        move.accept(e, position.x, position.y, position.z);
    }

    @Override public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        Vec3 side = Vec3.directionFromRotation(0, getYRot()+90);
        var center=tumble==null ? position() : getBoundingBox().getCenter();
        for (int sign : new int[]{1,-1}) {
            Vec3 p = center.add(side.scale((tumble==null ? 2.5 : 3.35) * sign));
            for (int i = 1; i >= (tumble==null ? -2 : -5); i--) {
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
        if (input.hatch()) toggleHatch(role);
        if (role == GUNNER || role == COMMANDER) {
            if (input.radar()) {
                entityData.set(RADAR,radarOn() ? 0 : -1);
                playSound(SoundEvents.UI_BUTTON_CLICK.value(),0.45f,radarOn() ? 1.4f : 0.8f);
            }
            if (input.lock() && tickCount>=nextRadarInput) {
                nextRadarInput = tickCount+3;
                if (!radarOn()) {
                    sender.displayClientMessage(Component.translatable("kvn.sky.radar_off"),true);
                } else if (lockId()>0 && (input.selection()==0 || lockId()==input.selection())) {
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
            throttle = Mth.clamp(input.throttle(), -1, 1);
            steer = Mth.clamp(input.steer(), -1, 1);
            driveUntil = tickCount + 5;
        } else if (role == GUNNER) {
            lookAroundUntil = input.interior() ? tickCount+5 : 0;
            fireUntil = input.action() && !input.interior() ? tickCount + 4 : 0;
            if (input.reload() && reload() == 0 && ammo() < CAPACITY) {
                entityData.set(RELOAD, RELOAD_TICKS);
                playSound(SoundEvents.IRON_TRAPDOOR_OPEN, 1, 0.75f);
            }
        } else if (role == COMMANDER && input.action()) {
            var hit = SkySight.trace(this, camera(COMMANDER, 1), sender.getLookAngle());
            entityData.set(MARK, Optional.of(BlockPos.containing(hit.point())));
            entityData.set(MARK_ENTITY, hit.entity() == null ? -1 : hit.entity().getId());
            markedUntil = tickCount + 20 * 15;
            playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.3f);
        }
    }

    public int ammo() { return entityData.get(AMMO); }
    public float heat() { return Math.abs(entityData.get(HEAT))/(float)MAX_HEAT; }
    public boolean overheated() { return entityData.get(HEAT)<0; }
    public boolean canFire() { return !overheated() && reload()==0 && ammo()>0; }
    public void beginRecoil(float partial) {
        shotTick=tickCount;
        shotPartial=partial;
    }

    public float shotAge(float partial) { return (tickCount-shotTick)+partial-shotPartial; }

    public float recoil(float partial) { return SkyArmor.stroke(shotAge(partial)); }
    public int reload() { return entityData.get(RELOAD); }
    public boolean radarOn() { return entityData.get(RADAR)!=0; }
    public int lockId() { return entityData.get(RADAR); }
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

    public Vec3 radarOrigin(float partial) {
        var p = SkyArmor.SCANNER;
        return worldPoint(turretPoint(p.x,p.y+10,p.z,partial),partial);
    }

    private Entity scan() {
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
        int heat=entityData.get(HEAT);
        if (heat<0 || (heat>0 && tickCount-shotTick>5)) {
            // Distribute fractional heat units without changing saved heat values.
            int phase=tickCount%COOLING_TICKS;
            int cooling=(phase+1)*MAX_HEAT/COOLING_TICKS-phase*MAX_HEAT/COOLING_TICKS;
            entityData.set(HEAT,heat<0 ? Math.min(0,heat+cooling) : Math.max(0,heat-cooling));
        }
        if (reload() > 0) {
            entityData.set(RELOAD, reload()-1);
            if (reload() == 0) {
                entityData.set(AMMO, CAPACITY);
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
        var solution = SkyBallistics.solve(camera(GUNNER,1),getDeltaMovement(),center,motion);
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
        entityData.set(AMMO, ammo() - 1);
        int heat=entityData.get(HEAT)+HEAT_PER_SHOT;
        entityData.set(HEAT,heat>=MAX_HEAT ? -MAX_HEAT : heat);
        cannon.fire((ServerLevel) level(), this, gunner, camera(GUNNER,1), barrelDirection(1));
        beginRecoil(1);
    }

    private void deflect(float impulse) {
        if (tickCount<nextDeflection || barrelImpulse!=0) return;
        barrelImpulse=Mth.clamp(impulse,-3.6f,3.6f);
        nextDeflection=tickCount+18;
    }

    // The horizontal lever arm determines which way the turret is pushed.
    // At dead centre prefer the direction opposing the chassis rotation.
    private void barrelImpact(AABB block) {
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

    private Vec3 turretPoint(double x, double y, double z, float partial) {
        return new Vec3(x, y, z-18.32).yRot(traverse(partial)*Mth.DEG_TO_RAD).add(0,0,18.32);
    }

    private Vec3 worldPoint(Vec3 model, float partial) {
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

    public float heading(float partial) {
        return Mth.rotLerp(partial, oldHull.z*Mth.RAD_TO_DEG, hull.z*Mth.RAD_TO_DEG);
    }

    public Quaternionf orientation(float partial) {
        return new Quaternionf().rotationYXZ((180-heading(partial))*Mth.DEG_TO_RAD,
                Mth.lerp(partial, oldHull.x, hull.x),
                oldHull.y+partial*(float)Math.IEEEremainder(hull.y-oldHull.y,Math.TAU));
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

    private void syncHull() {
        hull = new Vector3f((float)suspension.pitch, (float)suspension.roll, getYRot()*Mth.DEG_TO_RAD);
        entityData.set(HULL, hull);
        for (int side=0; side<2; side++) {
            long packed = NativeCommon.packWheels(suspension.compression, side);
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
        float delta = Mth.wrapDegrees((hull.z-oldHull.z)*Mth.RAD_TO_DEG);
        Vec3 next = steps > 0 ? start.lerp(destination, 1.0 / steps--) : start;
        double travel = next.subtract(start).dot(Vec3.directionFromRotation(0, hull.z*Mth.RAD_TO_DEG))
                / Math.cos(hull.x);
        for (int side=0; side<2; side++) {
            oldWheels[side] = wheels[side];
            wheels[side] = entityData.get(WHEELS.get(side));
            previous[side] = distance[side];
            if (Math.abs(travel)<2 && Math.abs(hull.y)<=0.41)
                distance[side]+=SkySuspension.travel(travel, delta*Mth.DEG_TO_RAD, side);
        }
        setPos(next);
        var frame = orientation(1).rotateY(traverse(1)*Mth.DEG_TO_RAD);
        for (int i=0;i<whips.length;i++) {
            var root = worldPoint(turretPoint(i==0 ? -13.66 : 13.66,55.99,43.41,1),1);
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

    private void drive() {
        if (tumble!=null) {
            tumbleStep();
            return;
        }
        if (tickCount >= driveUntil || occupant(DRIVER) == null) throttle = steer = 0;
        // Only replicate demand changes. Wheel travel alone cannot distinguish
        // braking, coasting and a driver pushing against an obstacle.
        entityData.set(ENGINE_LOAD, NativeCommon.engineLoad(drive.speed, throttle, steer));
        entityData.set(DRIVER_INPUT,SkyCabin.input(steer,throttle,drive.speed));
        double oldSpeed = drive.speed;
        drive.step(throttle,steer,suspension.pitch,suspension.grounded,suspension.immersion());
        if (!suspension.grounded && suspension.immersion()==0 && suspension.vertical < -0.32) {
            drive.speed*=0.968;
            drive.turn*=0.86;
        }
        float yaw = Mth.wrapDegrees(getYRot() + (float)drive.turn);
        Vec3 push=pushVelocity;
        Vec3 motion=Vec3.directionFromRotation(0,yaw).scale(drive.speed).add(push);
        Vec3 next = position().add(motion);
        if (pushVelocity!=Vec3.ZERO) {
            double drag=suspension.grounded ? 0.90 : 0.97;
            pushVelocity=pushVelocity.lengthSqr()<1e-6 ? Vec3.ZERO : pushVelocity.scale(drag);
        }
        if (!clearDrive(next, yaw, true)) {
            var straight = position().add(Vec3.directionFromRotation(0,getYRot()).scale(drive.speed)).add(push);
            pushVelocity=Vec3.ZERO;
            var delta=next.subtract(position());
            var slide=Math.abs(delta.x)>Math.abs(delta.z) ? position().add(delta.x,0,0)
                    : position().add(0,0,delta.z);
            if (yaw!=getYRot() && drive.speed!=0 && clearDrive(straight,getYRot())) {
                // A blocked outside corner must not cancel a clear way out.
                drive.turn = 0;
                yaw = getYRot();
                next = straight;
            } else if (drive.speed!=0 && !slide.equals(next)
                    && slide.distanceToSqr(position())>motion.lengthSqr()*0.66
                    && clearDrive(slide,getYRot())) {
                // A glancing contact loses the component pointing into the wall.
                drive.turn=0;
                yaw=getYRot();
                next=slide;
            } else {
                drive.stop();
                next = position();
                if (!clearDrive(next,yaw)) {
                    drive.turn = 0;
                    yaw = getYRot();
                }
                // Stop at the contact, not one full tick of travel short of it.
                if (straight.distanceToSqr(position())>0.0001 && yaw==getYRot()) {
                    double lo=0,hi=1;
                    for (int i=0;i<6;i++) {
                        double mid=(lo+hi)/2;
                        if (clearDrive(position().lerp(straight,mid),yaw)) lo=mid;
                        else hi=mid;
                    }
                    // The outer lip also sweeps forward slightly at the
                    // start of the deflection. Leave room for that first turn.
                    if (barrelImpulse!=0) lo=Math.max(0,lo-0.004/position().distanceTo(straight));
                    next=position().lerp(straight,lo);
                }
            }
        }
        if (yaw!=getYRot() || !next.equals(position())) {
            // Use the untyped section lookup extended by SkySectionMixin.
            // A hull overhang can touch us while its anchor is still in the
            // next chunk. Target.inflate would retain the old narrow phase.
            var path=armor().bounds().expandTowards(next.subtract(position())).inflate(0.18);
            var nearby=level().getEntities(this,path,e->e instanceof SkyRanger && e.isAlive());
            if (!nearby.isEmpty()) {
                var shape=yaw==getYRot() ? armor() : turned(yaw);
                if (yaw!=getYRot() && turnBlocked(shape,nearby)) {
                    yaw=getYRot();
                    drive.turn=0;
                    next=position();
                } else if (!next.equals(position())) next=pushVehicles(next,shape,nearby);
            }
        }
        sample(next,yaw);
        if (suspension.lostSupport(getY())) {
            tumble=new SkyTumble(suspension,Vec3.directionFromRotation(0,getYRot()),next.subtract(position()));
            drive.stop();
            drive.turn=0;
            pushVelocity=Vec3.ZERO;
            tumbleStep();
            return;
        }
        double acceleration = Mth.clamp(drive.speed-oldSpeed,-0.035,0.035);
        double pitch=suspension.pitch, roll=suspension.roll;
        double y = suspension.step(getY(),acceleration,drive.speed*Math.toRadians(drive.turn));
        // The nose dips under braking *after* the translation was clipped.
        // Limit only the new suspension stroke if that would drive the muzzle
        // into a wall. The tracks can still back out along the surface.
        if ((Math.abs(pitch-suspension.pitch)+Math.abs(roll-suspension.roll)+Math.abs(y-getY())>0.00001)
                && !clearPose(new Vec3(next.x,y,next.z),yaw,suspension.pitch,suspension.roll,true)) {
            double lo=0,hi=1;
            for (int i=0;i<7;i++) {
                double f=(lo+hi)*0.5;
                var trial=new Vec3(next.x,Mth.lerp(f,getY(),y),next.z);
                if (clearPose(trial,yaw,Mth.lerp(f,pitch,suspension.pitch),
                        Mth.lerp(f,roll,suspension.roll),false)) lo=f;
                else hi=f;
            }
            if (barrelImpulse!=0) lo=Math.max(0,lo-0.12);
            suspension.pitch=Mth.lerp(lo,pitch,suspension.pitch);
            suspension.roll=Mth.lerp(lo,roll,suspension.roll);
            y=Mth.lerp(lo,getY(),y);
            suspension.vertical=0;
        }
        finishMove(next,y,yaw);
    }

    private void tumbleStep() {
        entityData.set(ENGINE_LOAD,(byte)0);
        entityData.set(DRIVER_INPUT,(byte)0);
        Vec3 next=tumble.step(this,suspension,pushVelocity);
        pushVelocity=Vec3.ZERO;
        if (tumble.recovered()) tumble=null;
        finishMove(next,next.y,getYRot());
    }

    private void finishMove(Vec3 next,double y,float yaw) {
        setYRot(yaw);
        setDeltaMovement(next.x-getX(), y-getY(), next.z-getZ());
        // A single signed byte only changes at whole km/h. Avoid using
        // client position corrections to drive the tachometer and audio.
        entityData.set(SPEED_KMH,tumble!=null ? (byte)0 :
                (byte)Math.round(Math.copySign(getDeltaMovement().horizontalDistance()*72,drive.speed)));
        syncHull();
        setPos(next.x,y,next.z);
        setOnGround(suspension.grounded);
        checkInsideBlocks();
    }

    private SkyArmor turned(float yaw) {
        return new SkyArmor(this,1,position(),new Quaternionf().rotationYXZ((180-yaw)*Mth.DEG_TO_RAD,
                (float)suspension.pitch,(float)suspension.roll));
    }

    private boolean turnBlocked(SkyArmor turned,List<Entity> nearby) {
        for (var entity:nearby) {
            var other=((SkyRanger)entity).armor();
            if (turned.driveContact(other,Vec3.ZERO)<1 && armor().driveContact(other,Vec3.ZERO)==1) return true;
        }
        return false;
    }

    // Clip the moving hull this tick, then let the other chassis spend its
    // impulse through its own wall tests, suspension and water drag. Never
    // teleport a second vehicle or recursively advance another entity's tick.
    private Vec3 pushVehicles(Vec3 next,SkyArmor shape,List<Entity> nearby) {
        Vec3 motion=next.subtract(position());
        double limit=1;
        SkyRanger hit=null;
        for (var entity:nearby) {
            var other=(SkyRanger)entity;
            if (other.position().subtract(position()).dot(motion)<=0) continue;
            double t=shape.driveContact(other.armor(),motion);
            if (t<limit) {
                limit=t;
                hit=other;
            }
        }
        if (hit==null) return next;
        var direction=motion.normalize();
        var velocity=Vec3.directionFromRotation(0,hit.getYRot()).scale(hit.drive.speed).add(hit.pushVelocity);
        // Equal masses, inelastic contact. Continued throttle supplies fresh
        // torque, including when the other tank is parked across the road.
        double impulse=Math.max(0,motion.length()-velocity.dot(direction))*0.5;
        if (impulse>0) {
            hit.pushVelocity=hit.pushVelocity.add(direction.scale(impulse));
            double retain=Math.max(0,1-impulse/motion.length());
            drive.speed*=retain;
            pushVelocity=pushVelocity.scale(retain);
        }
        return position().lerp(next,Math.max(0,limit-0.0005/motion.length()));
    }

    // Probe collision shapes, including slabs and stairs. A single vanilla
    // rectangular step would lift the entire hull when only one shoe is high.
    private void sample(Vec3 center, float yaw) {
        Vec3 forward = Vec3.directionFromRotation(0,yaw);
        suspension.sampleWater(level(),center,forward,drive.speed);
        // In open water a single empty test covers all 18 contact stations.
        // As soon as the bed or either bank comes within reach, use the full
        // per-wheel solver, including its lookahead for the leading sprockets.
        if (suspension.immersion()>=0.95) {
            double length=SkySuspension.forward(0), width=SkySuspension.lateral(0);
            double fx=Math.abs(forward.x), fz=Math.abs(forward.z);
            double vertical=length*Math.abs(Math.sin(suspension.pitch))+width*Math.abs(Math.sin(suspension.roll));
            double extent=Math.hypot(SkySuspension.EDGE,0.23);
            double dx=length*fx+width*fz+extent, dz=length*fz+width*fx+extent;
            var area=new AABB(center.x-dx,center.y-vertical-0.55,center.z-dz,center.x+dx,
                    suspension.stepCeiling(center.y+vertical+SkySuspension.EDGE),center.z+dz);
            if (!level().getBlockCollisions(this,area).iterator().hasNext()) {
                java.util.Arrays.fill(suspension.floor,Double.NEGATIVE_INFINITY);
                return;
            }
        }
        Vec3 right = new Vec3(-forward.z,0,forward.x);
        for (int side=0; side<2; side++) {
            Vec3 belt = center.add(right.scale(SkySuspension.lateral(side)));
            for (int i=0; i<9; i++) {
                Vec3 p = belt.add(forward.scale(SkySuspension.forward(i)*Math.cos(suspension.pitch)));
                double rest = center.y + suspension.lift(side,i);
                double floor = Double.NEGATIVE_INFINITY;
                double edge = SkySuspension.EDGE;
                double extent = Math.hypot(edge,0.23);
                double ceiling = suspension.stepCeiling(Math.max(rest,center.y)+SkySuspension.EDGE);
                boolean end=i==0 || i==SkySuspension.STATIONS-1;
                AABB probe = new AABB(p.x-extent,rest-3.2,p.z-extent,p.x+extent,ceiling+(end?1:0),p.z+extent);
                for (var shape : level().getBlockCollisions(this, probe)) {
                    if (shape.max(Direction.Axis.Y)<=floor) continue;
                    for (var box : shape.toAabbs()) {
                        if (box.maxY<=floor) continue;
                        double gap = SkySuspension.gap((box.minX+box.maxX)*0.5-p.x,(box.minZ+box.maxZ)*0.5-p.z,
                                box.getXsize()*0.5,box.getZsize()*0.5,forward.x,forward.z);
                        if (gap>edge || foliage(box)) continue;
                        // Suspension probes extend ahead of the actual tread.
                        // Only the physical collision profiles may stop travel.
                        if (box.maxY<=ceiling || end && rampLip(box,center,forward,ceiling)) {
                            // A buried block in a wall cannot support the belt.
                            var above=BlockPos.containing(box.getCenter().x,box.maxY+1e-5,box.getCenter().z);
                            if (Math.abs(box.maxY-above.getY())<1e-5
                                    && level().getBlockState(above).isCollisionShapeFullBlock(level(),above)) continue;
                            floor = Math.max(floor,SkySuspension.edgeHeight(box.maxY,gap));
                        }
                    }
                }
                suspension.floor[side*9+i] = floor;
            }
        }
    }

    // The upper lip can reach the sloping nose before the spring beneath the
    // previous riser has extended. Only borrow height from an exposed step
    // immediately behind this one, never from a block buried inside a wall.
    private boolean rampLip(AABB lip,Vec3 center,Vec3 forward,double ceiling) {
        if (lip.maxY>ceiling+1.001 || suspension.immersion()>0.15) return false;
        var contact=lip.getCenter();
        double along=contact.subtract(center).dot(forward);
        if (Math.abs(along)<1.65) return false;
        var p=contact.subtract(forward.scale(Math.copySign(0.94,along)));
        var probe=new AABB(p.x-0.04,lip.maxY-1.02,p.z-0.04,p.x+0.04,lip.maxY+0.01,p.z+0.04);
        double highest=Double.NEGATIVE_INFINITY;
        for (var shape:level().getBlockCollisions(this,probe)) {
            for (var box:shape.toAabbs()) if (box.intersects(probe) && !foliage(box))
                highest=Math.max(highest,box.maxY);
        }
        return highest>=lip.maxY-1.001 && highest<=Math.min(ceiling,lip.maxY-0.125);
    }

    private boolean clearDrive(Vec3 center,float yaw) {
        return clearDrive(center,yaw,false);
    }

    private boolean clearDrive(Vec3 center,float yaw,boolean impact) {
        if (center.equals(position()) && yaw==getYRot()) return true;
        return clearPose(center,yaw,suspension.pitch,suspension.roll,impact);
    }

    private boolean clearPose(Vec3 center,float yaw,double pitch,double roll,boolean impact) {
        var rotation=new Quaternionf().rotationYXZ((180-yaw)*Mth.DEG_TO_RAD,(float)pitch,(float)roll);
        SkyArmor candidate = new SkyArmor(this,1,center,rotation);
        return level().getWorldBorder().isWithinBounds(candidate.bounds())
                && !blocked(candidate,center,impact);
    }

    boolean foliage(AABB box) {
        return level().getBlockState(BlockPos.containing(box.getCenter())).is(net.minecraft.tags.BlockTags.LEAVES);
    }

    // Leaves bend out of the way. A solid trunk must intersect a rigid
    // component, not just the vehicle's world-aligned search bounds.
    private boolean blocked(SkyArmor candidate,Vec3 drivingAt,boolean impact) {
        var before=drivingAt==null ? null : armor();
        var area=before==null ? candidate.bounds() : before.bounds().minmax(candidate.bounds());
        // The next riser reaches the nose long before the chassis centre.
        // Measure step clearance from the pitched tread plane at the contact.
        var up=candidate.hullUp();
        var forward=OrientedBox.rotate(candidate.boxes().getFirst().rotation,new Vec3(0,0,-1)).multiply(1,0,1).normalize();
        for (var shape : level().getBlockCollisions(this,area)) {
            for (AABB block : shape.toAabbs()) {
                if (drivingAt!=null) {
                    double x=Mth.clamp(drivingAt.x,block.minX,block.maxX)-drivingAt.x;
                    double z=Mth.clamp(drivingAt.z,block.minZ,block.maxZ)-drivingAt.z;
                    double rise=-(x*up.x+z*up.z)/up.y;
                    if (block.maxY<=suspension.stepCeiling(drivingAt.y+Math.max(0,rise)+SkySuspension.EDGE)) continue;
                }
                if (foliage(block)) continue;
                if (before==null) {
                    if (candidate.overlaps(block)) return true;
                    continue;
                }
                var part=candidate.entering(block,before,false);
                if (part==null) continue;
                if (part.part==OrientedBox.Part.BODY || part.part==OrientedBox.Part.TRACK) {
                    var d=block.getCenter().subtract(drivingAt);
                    double rise=-(d.x*up.x+d.z*up.z)/up.y;
                    if (rampLip(block,drivingAt,forward,drivingAt.y+Math.max(0,rise)+SkySuspension.EDGE)) continue;
                }
                if (impact && part.part==OrientedBox.Part.BARREL) barrelImpact(block);
                return true;
            }
        }
        return false;
    }

    private void writeWeapon(CompoundTag tag) {
        tag.putInt("Ammo", ammo());
        tag.putInt("BarrelHeat",entityData.get(HEAT));
        tag.putInt("Reload", reload());
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Hatches",entityData.get(HATCHES));
        writeWeapon(tag);
        tag.putFloat("Traverse", gun.x);
        tag.putFloat("Elevation", gun.y);
        tag.putFloat("Scanner",gun.z);
        tag.putDouble("Pitch", suspension.pitch);
        tag.putDouble("Roll", suspension.roll);
        if (tumble!=null) tumble.save(tag,suspension);
    }

    private void readWeapon(CompoundTag tag) {
        if (tag.contains("Ammo")) {
            int rounds=tag.getInt("Ammo");
            // Preserve rounds spent on existing V5.3 vehicles with the old feed.
            if (!tag.contains("BarrelHeat") && rounds>=0 && rounds<=35) rounds+=CAPACITY-35;
            entityData.set(AMMO,Mth.clamp(rounds,0,CAPACITY));
        }
        // Older saves can contain positive heat above the new cutout.
        int heat=tag.getInt("BarrelHeat");
        entityData.set(HEAT,heat>=MAX_HEAT ? -MAX_HEAT : Math.max(-MAX_HEAT,heat));
        entityData.set(RELOAD, Mth.clamp(tag.getInt("Reload"), 0, RELOAD_TICKS));
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        currentLids = lastLids = tag.getInt("Hatches");
        entityData.set(HATCHES,currentLids);
        readWeapon(tag);
        gun = new Vector3f(tag.getFloat("Traverse"),Mth.clamp(tag.getFloat("Elevation"),MIN_ELEVATION,MAX_ELEVATION),
                tag.getFloat("Scanner"));
        entityData.set(GUN, gun);
        suspension.pitch = tag.getDouble("Pitch");
        suspension.roll = tag.getDouble("Roll");
        tumble=tag.contains("Tumble") ? new SkyTumble(tag,suspension) : null;
        syncHull();
        setBoundingBox(makeBoundingBox());
    }
}
