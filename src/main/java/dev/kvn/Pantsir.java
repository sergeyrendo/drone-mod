package dev.kvn;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static dev.kvn.PantsirArmor.*;

/** The radar, crew protocol, sight and packing rules are shared with SkyRanger. */
public final class Pantsir extends SkyRanger {
    // Low four bits count spent tubes. Higher bits timestamp the last launch for late observers.
    private static final EntityDataAccessor<Long> LAUNCH =
            SynchedEntityData.defineId(Pantsir.class,EntityDataSerializers.LONG);
    private static final int COOLDOWN=14;
    static final int HEAT_LIMIT=250;
    // Negative while the overheat interlock is engaged. Zero releases it.
    private static final EntityDataAccessor<Integer> HEAT =
            SynchedEntityData.defineId(Pantsir.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> TRANSMISSION =
            SynchedEntityData.defineId(Pantsir.class,EntityDataSerializers.BYTE);
    private static final int PARK=16, SHIFT_TICKS=12, BRAKE_TICKS=12;
    private static final int[] UP={0,8,15,24,34,46,60,76,90};
    /** The antenna looks no higher than this. Above it is a cone where a drone breaks the lock. */
    public static final double RADAR_ELEVATION=60;
    private static final double BLIND=Math.sin(Math.toRadians(RADAR_ELEVATION));
    private int lastGear,previousGear,shiftTick=-100,brakeTick=-100;
    private boolean lastPark;
    private final List<PantsirMissile> airborne=new ArrayList<>();
    final PantsirPhysics truck=new PantsirPhysics();
    private final float[] spin=new float[8], oldSpin=new float[8];

    public Pantsir(EntityType<? extends Pantsir> type,Level level) { super(type,level); }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(LAUNCH,0L);
        builder.define(HEAT,0);
        builder.define(TRANSMISSION,(byte)1);
    }

    @Override public ItemStack getPickResult() { return new ItemStack(KvnMod.PANTSIR.get()); }
    @Override public int capacity() { return 1400; }
    public float heat() { return Math.abs(entityData.get(HEAT))/(float)HEAT_LIMIT; }
    public boolean overheated() { return entityData.get(HEAT)<0; }
    @Override public boolean canFire() { return super.canFire() && !overheated(); }
    @Override int shotCount() { return overheated() ? 0 : Math.min(Math.min(4,ammo()),HEAT_LIMIT-entityData.get(HEAT)); }

    public int gear() { return (entityData.get(TRANSMISSION)&15)-1; }
    public boolean parkingBrake() { return (entityData.get(TRANSMISSION)&PARK)!=0; }
    public int previousGear() { return previousGear; }
    public int selectorGear() { return lastGear; }
    public boolean leverRaised() { return lastPark; }
    public float shiftProgress(float t) { return Mth.clamp((tickCount-shiftTick+t)/SHIFT_TICKS,0,1); }
    public float brakeProgress(float t) { return Mth.clamp((tickCount-brakeTick+t)/BRAKE_TICKS,0,1); }

    void toggleParking(ServerPlayer driver) {
        if (tickCount-brakeTick<BRAKE_TICKS) return;
        brakeTick=tickCount;
        entityData.set(TRANSMISSION,(byte)(entityData.get(TRANSMISSION)^PARK));
        driver.displayClientMessage(Component.translatable(parkingBrake() ?
                "kvn.pantsir.brake_on" : "kvn.pantsir.brake_off"),true);
    }

    // Leave a small gap between upshift and downshift thresholds so rolling
    // over a joint in the road cannot make the lever oscillate.
    void shift(int throttle) {
        if (tickCount-brakeTick==4) playSound(KvnMod.PANTSIR_PARKING.get(),0.62f,parkingBrake()?0.93f:1.13f);
        if (tickCount-shiftTick==5 && occupied(DRIVER)) playSound(KvnMod.PANTSIR_SHIFT.get(),0.52f,1);
        if (tickCount-shiftTick<SHIFT_TICKS || tickCount-brakeTick<BRAKE_TICKS) return;
        double speed=truck.speed*72;
        int next=gear();
        if (!occupied(DRIVER) || Math.abs(speed)<0.6 && (throttle==0 || parkingBrake())) next=0;
        else if (speed< -0.6 || speed<=0.6 && throttle<0) next=-1;
        else {
            next=Math.max(1,next);
            while (next<8 && speed>=UP[next]) next++;
            while (next>1 && speed<UP[next-1]-3) next--;
        }
        if (gear()==next) return;
        shiftTick=tickCount;
        entityData.set(TRANSMISSION,(byte)((parkingBrake()?PARK:0)|(next+1)));
    }

    public float revs() {
        int g=gear();
        if (g==0) return 0;
        float low=g>1 ? UP[g-1]-4 : 0;
        return Mth.clamp((Math.abs(speedKmh())-low)/((g<0 ? 18 : UP[g])-low),0,1);
    }

    public static Vec3 seatPoint(int role) {
        return PantsirArmor.seatPoint(role);
    }

    @Override public float seatHeading(int role,float partial) {
        return heading(partial)+(role==DRIVER ? 0 : 180);
    }

    @Override public Vec3 seatEye(int role,float partial) {
        return worldPoint(seatPoint(role).add(0,11.75+1.7*(1-cabin().seated(role,partial)),role==DRIVER ? -0.6 : 0.6),partial);
    }

    @Override Vec3 turretPoint(double x,double y,double z,float partial) {
        return new Vec3(x,y,z-TOWER.z).yRot(traverse(partial)*Mth.DEG_TO_RAD).add(0,0,TOWER.z);
    }

    private Vec3 elevated(Vec3 point,Vec3 pivot,float partial) {
        float angle=pivot==RACK_PIVOT ? rackAngle(elevation(partial)) : elevation(partial);
        var p=point.subtract(pivot).xRot(-angle*Mth.DEG_TO_RAD).add(pivot);
        return worldPoint(turretPoint(p.x,p.y,p.z,partial),partial);
    }

    @Override public Vec3 radarOrigin(float t) { return worldPoint(turretPoint(0,76.4,SCAN.z,t),t); }
    @Override public int radarRange() { return SkyRadar.LONG_RANGE; }
    @Override boolean radarBlind(Vec3 direction) { return direction.y>direction.length()*BLIND; }

    /** Whether the radar still sees a missile's target, even after the gunner has locked another one. */
    boolean illuminates(Entity target) {
        return lockId()==target.getId() || SkyRadar.visible(this,radarOrigin(1),target);
    }
    @Override public Vec3 gunnerEye(float t) { return worldPoint(turretPoint(0,68,9,t),t); }

    /** Distance along the actual gun axis. The edge of loaded terrain isn't a target. */
    public double gunRange() {
        var pivot=camera(GUNNER,1);
        var hit=SkySight.trace(this,pivot,barrelDirection(1));
        return hit.block()!=null || hit.entity()!=null ? pivot.distanceTo(hit.point()) : 0;
    }

    Vec3 missileAim(double range) {
        double hit=gunRange();
        return camera(GUNNER,1).add(barrelDirection(1).scale(hit>0 ? hit : Math.max(SkyRadar.RANGE,range)));
    }
    @Override public Vec3 enginePosition() { return worldPoint(new Vec3(0,25,-54),1); }
    @Override public Vec3 exhaust(float x,float age,float t) {
        return worldPoint(new Vec3(19,39+age*1.4,-39+age),t);
    }
    @Override public Vec3 camera(int role,float t) {
        return switch (role) {
            case DRIVER -> worldPoint(new Vec3(-11.42,54,-74),t);
            // Preserve the sight's fixed pivot-to-muzzle distance for lead and range tests.
            case GUNNER -> elevated(new Vec3(0,61.78,-21.45+16*SkyBallistics.MUZZLE),GUN,t);
            case COMMANDER -> worldPoint(turretPoint(10,69,20,t),t);
            default -> worldPoint(new Vec3(0,58,0),t);
        };
    }

    @Override public Vec3 muzzle(float t) { return muzzleAt(0,t); }
    public Vec3 muzzleAt(int i,float t) {
        return elevated(PantsirArmor.muzzle(i).add(0,0,recoil(t)*0.46875),GUN,t);
    }

    public Vec3 casePortAt(int i,float t) {
        return elevated(new Vec3(i<2 ? -16 : 16,64.15,33+3*(i&1)),GUN,t);
    }

    void salvo(ServerLevel level,Player gunner,int count,SkyBallistics.Solution solution) {
        int heat=entityData.get(HEAT)+count;
        entityData.set(HEAT,heat>=HEAT_LIMIT ? -HEAT_LIMIT : heat);
        if (overheated()) gunner.displayClientMessage(Component.translatable("kvn.sky.optic.overheat"),true);
        var direction=barrelDirection(1);
        var center=camera(GUNNER,1);
        double distance=solution==null ? gunRange() : solution.aim().distanceTo(center);
        distance=distance>0 ? Math.max(6,distance) : SkyBallistics.RANGE;
        var aim=center.add(direction.scale(distance));
        // Alternate sides even on the last partial salvo of a belt or heat cycle.
        for (int n=0;n<count;n++) {
            int i=(n&1)*2+(n>>1);
            var mouth=muzzleAt(i,1);
            var pivot=mouth.subtract(direction.scale((GUN.z+21.45)/16));
            cannon.fire(level,this,gunner,pivot,mouth,aim.subtract(mouth).normalize(),SkyBurst.pantsirRound(this,i));
        }
    }

    public static float rackAngle(float angle) { return PantsirArmor.rackAngle(angle); }
    public record Tube(Vec3 mouth,Vec3 axis) {
        public Vec3 at(double extension) { return mouth.add(axis.scale(extension)); }
    }
    public Tube tube(int index,float t) { return PantsirArmor.socket(this,index,t); }
    public int missiles() { return 12-(int)(entityData.get(LAUNCH)&15); }
    public boolean spent(int tube) { return 2*(tube%6)+tube/6<12-missiles(); }
    private long elapsed() { return level().getGameTime()-(entityData.get(LAUNCH)>>4); }
    public float capAge(int tube,float partial) {
        return missiles()<12 && tube==tubeAt(11-missiles()) ? Math.max(0,elapsed()-1+partial) : 1000;
    }
    public boolean launchReady() { return missiles()>0 && reload()==0 && (missiles()==12 || elapsed()>=COOLDOWN); }
    @Override boolean needsReload() { return super.needsReload() || missiles()!=12; }
    @Override void reloaded() {
        super.reloaded();
        entityData.set(LAUNCH,0L);
    }

    void launch(ServerPlayer gunner) {
        if (!launchReady()) {
            if (missiles()==0) gunner.displayClientMessage(Component.translatable("kvn.pantsir.empty"),true);
            return;
        }
        var level=(ServerLevel)level();
        int index=12-missiles();
        int tube=tubeAt(index);
        var socket=tube(tube,1);
        var missile=KvnMod.PANTSIR_MISSILE.get().create(level);
        if (missile==null) return;
        var contact=lockedTarget();
        if (lockId()>0 && !SkyRadar.visible(this,radarOrigin(1),contact)) return;
        missile.launch(this,gunner,tube,socket,contact);
        if (!level.addFreshEntity(missile)) return;
        airborne.add(missile);
        entityData.set(LAUNCH,(level.getGameTime()<<4)|(index+1));
        FlightControl.broadcast(level,this,new SkyBurst(SkyBurst.key(this,-missile.getId()),SkyBurst.Kind.LAUNCH,
                socket.mouth(),socket.axis()));
    }

    // Four 4-bit cursors plus one target bit per door, independent of the three seats.
    private static int frame(int state,int role) { return state>>>((role-1)*4)&15; }
    @Override public float hatchTime(int role,float partial) {
        return Mth.lerp(partial,frame(lastLids,role),frame(currentLids,role));
    }
    public float doorAngle(int role,float t) { return PantsirArmor.doorAngle(role,hatchTime(role,t)); }
    public int lookedAtDoor(Player player) {
        int role=seat(player);
        if (role==0) return 0;
        var eye=seatEye(role,1);
        double reach=player.entityInteractionRange();
        var hit=armor().access(eye,eye.add(player.getLookAngle().scale(reach)),reach);
        return hit==null ? 0 : hit.lid();
    }

    private static int slamFlag(int id) { return 1<<(15+id); }

    // An open hinged panel folds on impact instead of arresting the chassis.
    boolean slam(OrientedBox panel) {
        int id=PantsirArmor.doorId(panel);
        int state=entityData.get(HATCHES);
        if (id==0 || frame(state,id)==0) return false;
        if ((state&slamFlag(id))==0)
            entityData.set(HATCHES,(state&~openFlag(id))|slamFlag(id));
        return true;
    }
    @Override void toggleHatch(int role) {
        if (role<1 || role>4) return;
        if ((entityData.get(HATCHES)&slamFlag(role))!=0) return;
        int state=entityData.get(HATCHES)^openFlag(role);
        entityData.set(HATCHES,state);
        if ((state&openFlag(role))!=0) doorSound(role,true);
    }
    private void doorSound(int id,boolean opening) {
        var p=worldPoint(new Vec3(id<=2 ? -20 : 20,36,front(id) ? -74 : -19),1);
        level().playSound(null,p.x,p.y,p.z,(opening ? KvnMod.PANTSIR_DOOR_OPEN : KvnMod.PANTSIR_DOOR).get(),
                getSoundSource(),opening ? 0.72f : 0.84f,0.97f+random.nextFloat()*0.06f);
    }
    @Override void hatches() {
        lastLids=currentLids;
        int state=entityData.get(HATCHES);
        if (!level().isClientSide) {
            for (int i=1;i<=4;i++) {
                int cursor=frame(state,i);
                int goal=(state&openFlag(i))==0 ? 0 : 11;
                int delta=Integer.compare(goal,cursor);
                if ((state&slamFlag(i))!=0) delta=-Math.min(4,cursor);
                state+=delta<<((i-1)*4);
                if (delta<0 && cursor+delta==0) {
                    state&=~slamFlag(i);
                    doorSound(i,false);
                }
            }
            entityData.set(HATCHES,state);
        }
        currentLids=state;
        if (tickCount<=1) lastLids=state;
    }

    @Override public void onRemovedFromLevel() {
        super.onRemovedFromLevel();
        // Nobody else would ever move a missile that is over unloaded terrain.
        if (level() instanceof ServerLevel server) for (var missile:List.copyOf(airborne))
            if (!server.isPositionEntityTicking(missile.blockPosition())) missile.discard();
        airborne.clear();
    }

    @Override public void tick() {
        super.tick();
        if (level() instanceof ServerLevel server) {
            airborne.removeIf(Entity::isRemoved);
            for (var missile:airborne) missile.sustain(server);
            int heat=entityData.get(HEAT);
            if (heat!=0 && shotAge(1)>4) {
                int cooled=Math.max(0,Math.abs(heat)-2);
                entityData.set(HEAT,heat<0 ? -cooled : cooled);
            }
            return;
        }
        // Latch the displayed state and its animation clock on the same tick.
        // A packet between frames must never show the end pose before the pull.
        // Both levers use the same hand, so finish one motion before the next.
        if (tickCount<=1) {
            previousGear=lastGear=gear();
            lastPark=parkingBrake();
        } else if (tickCount-brakeTick>=BRAKE_TICKS && tickCount-shiftTick>=SHIFT_TICKS) {
            if (lastPark!=parkingBrake()) {
                lastPark=parkingBrake();
                brakeTick=tickCount;
            } else if (lastGear!=gear()) {
                previousGear=lastGear;
                lastGear=gear();
                shiftTick=tickCount;
            }
        }
        for (int i=0;i<8;i++) {
            oldSpin[i]=spin[i]%Mth.TWO_PI;
            spin[i]=oldSpin[i]+PantsirPhysics.spin(currentWheels(i/4),1+i%4)*Mth.DEG_TO_RAD;
        }
    }

    @Override public Vec3 massCenter() { return truck.massCenter(); }
    @Override public float wheelHeight(int side,int axle,float t) {
        return Mth.lerp(t,PantsirPhysics.height(previousWheels(side),axle),PantsirPhysics.height(currentWheels(side),axle));
    }
    public float steering(int side,int axle,float t) {
        return Mth.lerp(t,PantsirPhysics.steering(previousWheels(side),axle,side),
                PantsirPhysics.steering(currentWheels(side),axle,side));
    }
    public float steeringWheel(float t) {
        return 72*Mth.lerp(t,PantsirPhysics.steer(previousWheels(0)),PantsirPhysics.steer(currentWheels(0)));
    }
    public float wheelSpin(int side,int axle,float t) {
        int i=4*side+axle-1;
        return Mth.lerp(t,oldSpin[i],spin[i]);
    }
    @Override public double trackDistance(int side,float t) {
        return -wheelSpin(side,4,t)*PantsirProfile.RADIUS;
    }
    @Override public double beltSpeed(int side) { return 20*(trackDistance(side,1)-trackDistance(side,0)); }
    public static double axleZ(int axle) { return PantsirProfile.Z[axle-1]; }
    public record AxlePose(float rise,float roll) {
        public static final AxlePose REST=new AxlePose(0,0);
    }
    public AxlePose axlePose(int axle,float partial) {
        float left=wheelHeight(0,axle,partial), right=wheelHeight(1,axle,partial);
        return new AxlePose((left+right)*0.5f,(float)Math.atan2(right-left,32*PantsirProfile.HALF_TRACK));
    }

    @Override void writeWeapon(CompoundTag tag) {
        super.writeWeapon(tag);
        tag.putLong("Launch",entityData.get(LAUNCH));
        tag.putInt("BarrelHeat",entityData.get(HEAT));
        tag.putBoolean("ParkingBrake",parkingBrake());
    }
    @Override void readWeapon(CompoundTag tag) {
        super.readWeapon(tag);
        int heat=Mth.clamp(tag.getInt("BarrelHeat"),-HEAT_LIMIT,HEAT_LIMIT);
        entityData.set(HEAT,heat==HEAT_LIMIT ? -HEAT_LIMIT : heat);
        long launch=tag.getLong("Launch");
        long time=Math.min(level().getGameTime(),launch>>4);
        entityData.set(LAUNCH,(time<<4)|Math.min(12L,launch&15));
        entityData.set(TRANSMISSION,(byte)(tag.getBoolean("ParkingBrake") ? PARK|1 : 1));
    }
    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        truck.save(tag);
    }
    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        truck.load(tag);
        super.readAdditionalSaveData(tag);
    }
}
