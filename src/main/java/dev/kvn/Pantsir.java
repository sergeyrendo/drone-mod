package dev.kvn;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import static dev.kvn.PantsirArmor.*;

/** The radar, crew protocol, sight and packing rules are shared with SkyRanger. */
public final class Pantsir extends SkyRanger {
    // Low four bits count spent tubes. Higher bits timestamp the last launch for late observers.
    private static final EntityDataAccessor<Long> LAUNCH =
            SynchedEntityData.defineId(Pantsir.class,EntityDataSerializers.LONG);
    private static final int COOLDOWN=14;
    private static final EntityDataAccessor<Byte> TRANSMISSION =
            SynchedEntityData.defineId(Pantsir.class,EntityDataSerializers.BYTE);
    private static final int PARK=16, SHIFT_TICKS=12, BRAKE_TICKS=12;
    private static final int[] UP={0,8,15,24,34,46,60,76,90};
    private int lastGear,previousGear,shiftTick=-100,brakeTick=-100;
    private boolean lastPark;
    final PantsirPhysics truck=new PantsirPhysics();
    private final float[] spin=new float[8], oldSpin=new float[8];

    public Pantsir(EntityType<? extends Pantsir> type,Level level) { super(type,level); }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(LAUNCH,0L);
        builder.define(TRANSMISSION,(byte)1);
    }

    @Override public ItemStack getPickResult() { return new ItemStack(KvnMod.PANTSIR.get()); }

    public int gear() { return (entityData.get(TRANSMISSION)&15)-1; }
    public boolean parkingBrake() { return (entityData.get(TRANSMISSION)&PARK)!=0; }
    public int previousGear() { return previousGear; }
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
    @Override public Vec3 gunnerEye(float t) { return worldPoint(turretPoint(0,68,9,t),t); }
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

    void salvo(ServerLevel level,Player gunner,int count,SkyBallistics.Solution solution) {
        var direction=barrelDirection(1);
        var center=camera(GUNNER,1);
        double distance=solution==null ? 96 : Math.max(6,solution.aim().distanceTo(center));
        var aim=center.add(direction.scale(distance));
        for (int i=0;i<count;i++) {
            var mouth=muzzleAt(i,1);
            var pivot=mouth.subtract(direction.scale((GUN.z+21.45)/16));
            cannon.fire(level,this,gunner,pivot,mouth,aim.subtract(mouth).normalize(),SkyBurst.key(this,tickCount*4+i));
        }
    }

    public static float rackAngle(float angle) { return PantsirArmor.rackAngle(angle); }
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
        var mouth=elevated(cap(tubeAt(index)),RACK_PIVOT,1);
        var missile=KvnMod.PANTSIR_MISSILE.get().create(level);
        if (missile==null) return;
        var contact=lockedTarget();
        var exit=new Vec3(orientation(1).rotateY(traverse(1)*Mth.DEG_TO_RAD)
                .rotateX(rackAngle(elevation(1))*Mth.DEG_TO_RAD).transform(0,0,-1,new org.joml.Vector3f()));
        missile.launch(this,gunner,mouth,exit,
                SkyRadar.visible(this,radarOrigin(1),contact) ? contact : null);
        if (!level.addFreshEntity(missile)) return;
        entityData.set(LAUNCH,(level.getGameTime()<<4)|(index+1));
        FlightControl.broadcast(level,this,new SkyBurst(SkyBurst.key(this,-missile.getId()),SkyBurst.Kind.LAUNCH,
                mouth,exit));
    }

    // Four 4-bit cursors plus one target bit per door, independent of the three seats.
    private static int frame(int state,int role) { return state>>>((role-1)*4)&15; }
    @Override public float hatchTime(int role,float partial) {
        return Mth.lerp(partial,frame(lastLids,role),frame(currentLids,role));
    }
    public float doorAngle(int role,float t) { return PantsirArmor.doorAngle(role,hatchTime(role,t)); }
    @Override void toggleHatch(int role) {
        if (role<1 || role>4) return;
        int state=entityData.get(HATCHES)^openFlag(role);
        entityData.set(HATCHES,state);
        if ((state&openFlag(role))!=0) playSound(KvnMod.PANTSIR_DOOR.get(),0.65f,1.08f);
    }
    @Override void hatches() {
        lastLids=currentLids;
        int state=entityData.get(HATCHES);
        if (!level().isClientSide) {
            for (int i=1;i<=4;i++) {
                int cursor=frame(state,i);
                int goal=(state&openFlag(i))==0 ? 0 : 11;
                int delta=Integer.compare(goal,cursor);
                state+=delta<<((i-1)*4);
                if (delta<0 && cursor==1) playSound(KvnMod.PANTSIR_DOOR.get(),0.8f,0.94f);
            }
            entityData.set(HATCHES,state);
        }
        currentLids=state;
        if (tickCount<=1) lastLids=state;
    }

    @Override public void tick() {
        super.tick();
        if (!level().isClientSide) return;
        if (tickCount>1 && lastGear!=gear()) {
            previousGear=lastGear;
            shiftTick=tickCount;
        }
        if (tickCount>1 && lastPark!=parkingBrake()) {
            brakeTick=tickCount;
            shiftTick=-100;
        }
        lastGear=gear();
        lastPark=parkingBrake();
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
        tag.putBoolean("ParkingBrake",parkingBrake());
    }
    @Override void readWeapon(CompoundTag tag) {
        super.readWeapon(tag);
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
