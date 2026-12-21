package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

import static dev.kvn.PantsirChassis.P;
import static dev.kvn.PantsirProfile.*;

/** Minecraft adapter. All force integration is server-side, in metres and seconds. */
final class PantsirPhysics {
    private final PantsirChassis body=new PantsirChassis();
    private final PantsirContacts contacts=new PantsirContacts();
    private final ArrayList<PantsirChassis.Surface> road=new ArrayList<>();
    private boolean initialized,handbrake;
    private int rest;
    double speed,turn,pitch,roll;
    float yaw;
    boolean grounded;

    Vec3 massCenter() { return point(P.com); }
    double comHeight() { return P.com.y; }
    double load(int side,int axle) { return body.tyres[2*(axle-1)+side].load; }

    private static Vec3 point(Vector3d v) { return new Vec3(v.x,v.y,v.z); }
    private static Vector3d vector(Vec3 v) { return new Vector3d(v.x,v.y,v.z); }

    // Four 14-bit wheel samples and one signed steering byte per side.
    // Square-root quantization retains small rotations at parking speeds.
    long packed(int side) {
        long value=Math.round(127*body.steer)<<56;
        for (int i=0;i<4;i++) {
            var tyre=body.tyres[2*i+side];
            double angle=-Math.toDegrees(tyre.spin/(20*RADIUS));
            long spin=Math.clamp(Math.round(Math.copySign(Math.sqrt(Math.abs(angle)*30),angle)),-63,63);
            long height=Math.round(tyre.stroke*200);
            value|=((height&127)|((spin&127)<<7))<<(14*i);
        }
        return value;
    }

    private static int signed(long value,int bit) { return ((int)(value>>>bit)&127 ^ 64)-64; }
    static float height(long value,int axle) { return signed(value,14*(axle-1))*0.08f; }
    static float spin(long value,int axle) {
        int s=signed(value,14*(axle-1)+7);
        return s*Math.abs(s)/30f;
    }
    static float steer(long value) { return (value>>56)/127f; }
    static float steering(long value,int axle,int side) {
        return (float)Math.toDegrees(PantsirChassis.angle(axle,side,steer(value)));
    }

    private void ready(Pantsir p) {
        if (!initialized || p.position().distanceToSqr(body.origin)>1e-7) {
            body.place(p.position(),Math.toRadians(p.getYRot()),pitch,roll);
            initialized=true;
            rest=0;
        }
    }

    // Resolve both directions with the same impulse and world-space contact.
    void collide(Pantsir p,SkyChassis other,Vec3 point,Vec3 n) {
        ready(p);
        collide(other,point,n);
    }

    private void collide(SkyChassis other,Vec3 point,Vec3 n) {
        Vec3 a=point.subtract(body.center);
        var b=vector(point).sub(other.center);
        var normal=vector(n);
        double closing=body.speedAt(a).dot(n)-other.approach(b,normal);
        if (closing>=0) return;
        double j=-(1+P.restitution)*closing/(body.compliance(a,n)+other.compliance(b,normal));
        body.impulse(a,n.scale(j));
        other.impulse(b,normal.mul(-j));
        rest=0;
    }

    static void collide(PantsirChassis one,PantsirChassis two,Vec3 point,Vec3 normal) {
        Vec3 a=point.subtract(one.center),b=point.subtract(two.center);
        double closing=one.speedAt(a).subtract(two.speedAt(b)).dot(normal);
        if (closing>=0) return;
        double j=-(1+P.restitution)*closing/(one.compliance(a,normal)+two.compliance(b,normal));
        one.impulse(a,normal.scale(j));
        two.impulse(b,normal.scale(-j));
    }

    private void vehicles(List<Entity> nearby,SkyArmor before,SkyArmor after,
                          Vec3 start,Quaterniond prior) {
        Vec3 motion=body.center.subtract(start);
        double first=1;
        SkyRanger hit=null;
        Vec3 point=null,normal=null;
        boolean turnBlocked=false;
        var patch=new Vector3d();
        var surface=new Vector3d();
        for (var entity:nearby) {
            var other=(SkyRanger)entity;
            var target=other.armor();
            double t=before.driveContact(target,motion,patch,surface);
            boolean rotate=t>=1;
            if (rotate) {
                if (Math.abs(prior.dot(body.rotation))>=1-1e-14 ||
                        after.driveContact(target,Vec3.ZERO,patch,surface)>=1 || before.driveContact(target,Vec3.ZERO)<1) continue;
                t=0;
            }
            if (t>=first) continue;
            Vec3 n=point(surface);
            if (Math.abs(n.y)<0.28) n=n.multiply(1,0,1).normalize();
            if (n.lengthSqr()<0.5 || !rotate && motion.dot(n)>=0) continue;
            first=t;
            hit=other;
            point=point(patch);
            normal=n;
            turnBlocked=rotate;
            if (first==0) break;
        }
        if (hit==null) return;
        if (hit instanceof Pantsir truck) {
            truck.truck.ready(truck);
            collide(body,truck.truck.body,point,normal);
            truck.truck.rest=0;
        } else collide(hit.collisionBody(),point,normal);
        body.center=start.lerp(body.center,Math.max(0,first-0.0001));
        if (turnBlocked) body.rotation.set(prior);
        body.axes();
    }

    private SkyArmor pose(Pantsir p) {
        return new SkyArmor(p,1,body.origin,new Quaternionf(body.rotation));
    }

    Vec3 step(Pantsir p,int throttle,int steer) {
        ready(p);
        if (handbrake!=p.parkingBrake()) {
            handbrake=p.parkingBrake();
            rest=0;
        }
        if (rest>=12 && throttle==0 && steer==0 && p.tickCount%8!=0 && p.lastLids==p.currentLids) return body.origin;
        var level=p.level();
        double margin=Math.min(6,0.5+body.omega.length()*0.35);
        var before=p.armor();
        var area=before.bounds().inflate(Math.max(2,margin),Math.max(1.25,margin),Math.max(2,margin))
                .expandTowards(body.velocity.scale(0.05));
        boolean border=!level.getWorldBorder().isWithinBounds(area);
        var nearby=level.getEntities(p,area,e->e instanceof SkyRanger && e.isAlive());
        road.clear();
        for (var shape:level.getBlockCollisions(p,area)) for (var box:shape.toAabbs()) {
            var state=level.getBlockState(BlockPos.containing(box.getCenter()));
            if (state.is(BlockTags.LEAVES)) continue;
            double mu=state.is(BlockTags.ICE) ? P.ice
                    : state.is(BlockTags.SAND) || state.is(Blocks.GRAVEL) || state.is(Blocks.MUD)
                    || state.is(Blocks.SNOW_BLOCK) ? P.loose : P.grip;
            road.add(new PantsirChassis.Surface(box,mu));
        }
        var prior=new Quaterniond();
        // 5 x 10 ms at 20 TPS. Subdivide unusually fast corner sweeps.
        int splits=body.subdivisions();
        for (int i=0;i<5*splits;i++) {
            Vec3 start=body.center;
            prior.set(body.rotation);
            body.advance(road,throttle,steer,handbrake,DT/splits);
            if (road.isEmpty() && nearby.isEmpty() && !border) continue;
            var after=pose(p);
            if (border && !level.getWorldBorder().isWithinBounds(after.bounds())) {
                body.center=new Vec3(start.x,body.center.y,start.z);
                body.rotation.set(prior);
                body.velocity=body.velocity.multiply(0,1,0);
                body.axes();
                after=pose(p);
            }
            Vec3 predicted=body.origin;
            if (!road.isEmpty()) contacts.resolve(body,road,before.boxes(),after.boxes(),p);
            if (!nearby.isEmpty() && !predicted.equals(body.origin)) after=pose(p);
            if (!nearby.isEmpty()) vehicles(nearby,before,after,start,prior);
            before=predicted.equals(body.origin) ? after : pose(p);
        }
        if (body.grounded && throttle==0 && steer==0 && body.velocity.lengthSqr()+3*body.omega.lengthSqr()<0.0016) {
            if (++rest>=12) {
                body.velocity=body.momentum=Vec3.ZERO;
                for (var tyre:body.tyres) tyre.spin=0;
                body.axes();
            }
        } else rest=0;
        var angles=body.rotation.getEulerAnglesYXZ(new Vector3d());
        pitch=angles.x;
        roll=angles.z;
        yaw=Mth.wrapDegrees((float)Math.toDegrees(Math.PI-angles.y));
        speed=body.velocity.dot(body.forward)/20;
        turn=Math.toDegrees(-body.omega.dot(body.up))/20;
        grounded=body.grounded;
        return body.origin;
    }

    private static void write(CompoundTag tag,String key,Vec3 v) {
        tag.putDouble(key+"X",v.x);
        tag.putDouble(key+"Y",v.y);
        tag.putDouble(key+"Z",v.z);
    }

    private static Vec3 read(CompoundTag tag,String key) {
        var v=new Vec3(tag.getDouble(key+"X"),tag.getDouble(key+"Y"),tag.getDouble(key+"Z"));
        return Double.isFinite(v.lengthSqr()) ? v : Vec3.ZERO;
    }

    void save(CompoundTag tag) {
        write(tag,"PantsirVelocity",body.velocity);
        write(tag,"PantsirMomentum",body.momentum);
        tag.putLong("PantsirLeft",packed(0));
        tag.putLong("PantsirRight",packed(1));
    }

    void load(CompoundTag tag) {
        initialized=false;
        body.velocity=read(tag,"PantsirVelocity");
        body.momentum=read(tag,"PantsirMomentum");
        pitch=tag.getDouble("Pitch");
        roll=tag.getDouble("Roll");
        for (int side=0;side<2;side++) {
            long wheels=tag.getLong(side==0 ? "PantsirLeft" : "PantsirRight");
            body.steer=steer(wheels);
            for (int i=0;i<4;i++) {
                var tyre=body.tyres[2*i+side];
                tyre.stroke=height(wheels,i+1)/16.;
                tyre.spin=-Math.toRadians(spin(wheels,i+1))*20*RADIUS;
            }
        }
    }
}
