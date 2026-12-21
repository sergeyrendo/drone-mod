package dev.kvn;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.List;

/** A thin rigid panel. Position, linear velocity and spin are in world space. */
final class DoorMotion {
    private static final Vec3[] WORLD={new Vec3(1,0,0),new Vec3(0,1,0),new Vec3(0,0,1)};
    private final Vec3[] axis=new Vec3[3];
    private final Vec3[] crossAxes=new Vec3[9];
    private int crossCount;
    private final double[] half, inverse;
    final Quaternionf rotation=new Quaternionf();
    Vec3 center, velocity=Vec3.ZERO, spin=Vec3.ZERO;
    private double depth;
    private Vec3 normal;
    private int quiet;
    boolean resting;
    double impact;

    DoorMotion(Vec3 center,AABB shape) {
        this.center=center;
        // A little play between panel and jambs prevents contact on both sides at once.
        double x=Math.max(0.02,shape.getXsize()*0.5-0.008);
        double z=Math.max(0.02,shape.getZsize()*0.5-0.008);
        half=new double[]{x,0.99,z};
        inverse=new double[]{3/(1+z*z),3/(x*x+z*z),3/(1+x*x)};
        axes();
    }

    void launch(Vec3 hit, Vec3 direction, Vec3 across, boolean metal) {
        double speed=metal ? 0.43 : 0.65;
        velocity=direction.scale(speed).add(0,metal ? 0.12 : 0.19,0);
        // Off-centre impulse, plus a small hinge reaction even on centre hits.
        Vec3 arm=hit.subtract(center).add(across.scale(0.07));
        arm=new Vec3(arm.x,Math.copySign(Math.max(0.24,Math.abs(arm.y)),arm.y),arm.z);
        spin=inertia(arm.cross(direction.scale(speed*0.31)));
        if (spin.length()>0.43) spin=spin.normalize().scale(0.43);
    }

    void restore(Quaternionf orientation) {
        rotation.set(orientation).normalize();
        axes();
    }

    private void axes() {
        for (int i=0;i<3;i++) axis[i]=OrientedBox.rotate(rotation,WORLD[i]);
        crossCount=-1;
    }

    private Vec3 inertia(Vec3 torque) {
        Vec3 result=Vec3.ZERO;
        for (int i=0;i<3;i++) result=result.add(axis[i].scale(torque.dot(axis[i])*inverse[i]));
        return result;
    }

    AABB bounds() {
        double x=radius(WORLD[0]),y=radius(WORLD[1]),z=radius(WORLD[2]);
        return new AABB(center.x-x,center.y-y,center.z-z,center.x+x,center.y+y,center.z+z);
    }

    AABB searchBounds() {
        // The farthest corner travels at most radius * angular displacement.
        return bounds().expandTowards(velocity).inflate(0.075+Math.min(1.13,1.13*spin.length()));
    }

    private double radius(Vec3 n) {
        return Math.abs(n.dot(axis[0]))*half[0]+Math.abs(n.dot(axis[1]))*half[1]+Math.abs(n.dot(axis[2]))*half[2];
    }

    // Separating axes of a rotating panel against a Minecraft collision box.
    private boolean overlap(Vec3 n, Vec3 delta, AABB box) {
        double projection=n.dot(delta);
        double distance=radius(n)+0.5*(box.getXsize()*Math.abs(n.x)+box.getYsize()*Math.abs(n.y)
                +box.getZsize()*Math.abs(n.z))-Math.abs(projection);
        if (distance<=0) return false;
        if (distance<depth-1e-6) {
            depth=distance;
            normal=projection<0 ? n.reverse() : n;
        }
        return true;
    }

    private boolean contact(AABB box) {
        Vec3 delta=center.subtract(box.getCenter());
        depth=Double.POSITIVE_INFINITY;
        for (Vec3 n:WORLD) if (!overlap(n,delta,box)) return false;
        for (Vec3 a:axis) if (!overlap(a,delta,box)) return false;
        // All block shapes share axes, so reuse the nine edge tests for
        // every contact at the same orientation, including adjacent tiles.
        if (crossCount<0) {
            crossCount=0;
            for (Vec3 a:axis) for (Vec3 n:WORLD) {
                Vec3 cross=a.cross(n);
                if (cross.lengthSqr()>1e-8) crossAxes[crossCount++]=cross.normalize();
            }
        }
        for (int i=0;i<crossCount;i++) if (!overlap(crossAxes[i],delta,box)) return false;
        return true;
    }

    private double effectiveMass(Vec3 arm,Vec3 direction) {
        Vec3 moment=arm.cross(direction);
        return 1/(1+moment.dot(inertia(moment)));
    }

    private void impulse(Vec3 r,Vec3 impulse) {
        velocity=velocity.add(impulse);
        spin=spin.add(inertia(r.cross(impulse)));
    }

    private void resolve(AABB box) {
        center=center.add(normal.scale(depth+0.0001));
        // The contact is on the supporting edge or corner, not at the centre.
        Vec3 arm=Vec3.ZERO;
        Vec3 offset=box.getCenter().subtract(center);
        for (int i=0;i<3;i++) {
            double d=normal.dot(axis[i]);
            double extent=Math.abs(d)<0.008 ? Math.clamp(axis[i].dot(offset),-half[i],half[i])
                    : -Math.copySign(half[i],d);
            arm=arm.add(axis[i].scale(extent));
        }
        double incoming=-velocity.add(spin.cross(arm)).dot(normal);
        if (incoming<=0) return;
        impact=Math.max(impact,incoming);
        double force=incoming*(incoming>0.12 ? 1.19 : 1)*effectiveMass(arm,normal);
        impulse(arm,normal.scale(force));
        Vec3 surface=velocity.add(spin.cross(arm));
        Vec3 tangent=surface.subtract(normal.scale(surface.dot(normal)));
        double speed=tangent.length();
        if (speed>1e-5) {
            Vec3 dir=tangent.scale(1/speed);
            impulse(arm,dir.scale(-Math.min(force*0.62,speed*effectiveMass(arm,dir))));
        }
    }

    private void rotate(double fraction) {
        double rate=spin.length();
        if (rate<=1e-6) return;
        rotation.premul(new Quaternionf().rotationAxis((float)(rate*fraction),
                (float)(spin.x/rate),(float)(spin.y/rate),(float)(spin.z/rate))).normalize();
        axes();
    }

    void advance(List<AABB> obstacles,boolean water) {
        impact=0;
        if (resting) return;
        velocity=velocity.scale(water ? 0.78 : 0.986);
        spin=spin.scale(water ? 0.75 : 0.986);
        double gravity=water ? 0.017 : 0.052;
        if (velocity.y < -1.8) velocity=new Vec3(velocity.x,-1.8,velocity.z);
        int count=Math.clamp((int)Math.ceil((velocity.length()+1.13*spin.length())/0.11),3,24);
        if (obstacles.isEmpty()) {
            // Closed form of the substeps in free flight.
            center=center.add(velocity).add(0,-gravity*(count+1)/(2*count),0);
            velocity=velocity.add(0,-gravity,0);
            rotate(1);
            quiet=0;
            return;
        }
        boolean supported=false;
        for (int step=0;step<count;step++) {
            velocity=velocity.add(0,-gravity/count,0);
            center=center.add(velocity.scale(1.0/count));
            rotate(1.0/count);
            AABB bounds=bounds();
            for (int i=0;i<obstacles.size();i++) {
                AABB box=obstacles.get(i);
                if (bounds.intersects(box) && contact(box)) {
                    resolve(box);
                    supported|=normal.y>0.6;
                    bounds=bounds();
                }
            }
        }
        if (supported) {
            velocity=velocity.scale(0.87);
            spin=spin.scale(0.86);
            if (velocity.lengthSqr()+spin.lengthSqr()<0.0016) {
                if (++quiet>=6) {
                    resting=true;
                    velocity=spin=Vec3.ZERO;
                }
                return;
            }
        }
        quiet=0;
    }
}
