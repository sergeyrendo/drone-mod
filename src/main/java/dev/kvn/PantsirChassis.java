package dev.kvn;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.List;

import static dev.kvn.PantsirProfile.*;

/** Chassis and suspension in SI units. World angular momentum is conserved in flight. */
final class PantsirChassis {
    static final PantsirProfile P=new PantsirProfile();
    static final Vec3 UP=new Vec3(0,1,0);
    final Quaterniond rotation=new Quaterniond();
    private final Quaterniond change=new Quaterniond();
    private final Vector3d tmp=new Vector3d();
    Vec3 center=Vec3.ZERO, velocity=Vec3.ZERO, momentum=Vec3.ZERO;
    Vec3 origin=Vec3.ZERO, omega=Vec3.ZERO, up=UP, right=new Vec3(1,0,0), forward=new Vec3(0,0,-1);
    double steer, normal;
    boolean grounded;
    record Surface(AABB box,double grip) {}

    // A massless axle has two DOFs: its midpoint height and the difference
    // between ends. Both springs share the beam's roll; no free wheel camber.
    static final class Tyre {
        Vec3 patch=Vec3.ZERO, travel=Vec3.ZERO, brakeImpulse=Vec3.ZERO;
        double stroke, load, spin, grip, edge, depth;
    }
    final Tyre[] tyres=new Tyre[8];

    PantsirChassis() {
        for (int i=0;i<tyres.length;i++) tyres[i]=new Tyre();
    }

    private static Vec3 vec(Vector3d v) { return new Vec3(v.x,v.y,v.z); }

    void place(Vec3 position,double yaw,double pitch,double roll) {
        rotation.rotationYXZ(Math.PI-yaw,pitch,roll);
        center=position.add(vec(rotation.transform(P.com,tmp)));
        axes();
    }

    void axes() {
        origin=center.subtract(vec(rotation.transform(P.com,tmp)));
        up=vec(rotation.transform(0,1,0,tmp));
        right=vec(rotation.transform(1,0,0,tmp));
        forward=vec(rotation.transform(0,0,-1,tmp));
        omega=inverse(momentum);
    }

    private Vec3 inverse(Vec3 v) {
        rotation.transformInverse(tmp.set(v.x,v.y,v.z));
        P.inverse.transform(tmp);
        return vec(rotation.transform(tmp));
    }

    Vec3 speedAt(Vec3 arm) {
        return velocity.add(omega.cross(arm));
    }

    int subdivisions() {
        return Math.clamp((int)Math.ceil((velocity.length()+7*omega.length())*DT/0.24),1,8);
    }

    double compliance(Vec3 arm,Vec3 n) {
        var a=arm.cross(n);
        return 1/P.mass+inverse(a).dot(a);
    }

    void impulse(Vec3 arm,Vec3 j) {
        velocity=velocity.add(j.scale(1/P.mass));
        momentum=momentum.add(arm.cross(j));
        omega=inverse(momentum);
    }

    void friction(Vec3 arm,Vec3 n,double impulse) {
        if (impulse<=0) return;
        var v=speedAt(arm);
        var slip=v.subtract(n.scale(v.dot(n)));
        double magnitude=slip.length();
        if (magnitude<1e-6) return;
        var tangent=slip.scale(1/magnitude);
        impulse(arm,tangent.scale(-Math.min(impulse*P.friction,magnitude/compliance(arm,tangent))));
    }

    static double angle(int axle,int side,double steer) {
        if (axle>2) return 0;
        double curvature=steer*P.steering;
        double x=side==0 ? -HALF_TRACK : HALF_TRACK;
        return -Math.atan2(curvature*(REAR-Z[axle-1]),1-curvature*x);
    }

    // Intersect longitudinal strips across the tyre width with each top
    // face. A corner lifts the hub along a circular arc, not by the full
    // height of the step. Only the highest patch supports a given tyre.
    private void sample(int i,List<Surface> road) {
        int side=i&1, axle=i/2;
        var t=tyres[i];
        double x=side==0 ? -HALF_TRACK : HALF_TRACK;
        var hub=origin.add(right.scale(x)).subtract(forward.scale(Z[axle])).add(up.scale(RADIUS));
        double angle=angle(axle+1,side,steer);
        var heading=forward.scale(Math.cos(angle)).subtract(right.scale(Math.sin(angle)));
        var line=new Vec3(heading.x,0,heading.z).normalize();
        t.travel=line;
        t.depth=-P.sag;
        t.load=t.edge=0;
        // A full block is taller than the axle. On a road with a solid
        // lower tread contact, round a single exposed step into an approach
        // for the suspension. Keep the actual hull and roof collision tests.
        double floor=Double.NEGATIVE_INFINITY;
        if (up.y>0.84) for (var surface:road) {
            var a=surface.box;
            if (hub.x>=a.minX && hub.x<=a.maxX && hub.z>=a.minZ && hub.z<=a.maxZ
                    && a.maxY<=hub.y+P.bump && a.maxY>=hub.y-RADIUS-1.1) floor=Math.max(floor,a.maxY);
        }
        if (up.y>0.22) for (var surface:road) {
            var a=surface.box;
            boolean step=a.maxY-floor>0.51 && a.maxY-floor<=1.001;
            double radius=step ? 3.25 : RADIUS;
            double range=radius+HALF_WIDTH;
            if (a.maxY<hub.y-RADIUS-P.sag || !step && a.maxY>hub.y+P.bump
                    || a.minX>hub.x+range || a.maxX<hub.x-range || a.minZ>hub.z+range || a.maxZ<hub.z-range) continue;
            double ax=line.x, az=line.z;
            for (int lane=0;lane<3;lane++) {
                double width=(lane==0 ? 0 : lane==1 ? -HALF_WIDTH : HALF_WIDTH);
                double hx=hub.x-az*width,hz=hub.z+ax*width;
                if (Math.abs(ax)<1e-9 && (hx<a.minX || hx>a.maxX)
                        || Math.abs(az)<1e-9 && (hz<a.minZ || hz>a.maxZ)) continue;
                double lo=-radius,hi=radius;
                if (Math.abs(ax)>=1e-9) {
                    lo=Math.max(lo,((ax>0 ? a.minX : a.maxX)-hx)/ax);
                    hi=Math.min(hi,((ax>0 ? a.maxX : a.minX)-hx)/ax);
                }
                if (Math.abs(az)>=1e-9) {
                    lo=Math.max(lo,((az>0 ? a.minZ : a.maxZ)-hz)/az);
                    hi=Math.min(hi,((az>0 ? a.maxZ : a.minZ)-hz)/az);
                }
                if (lo>hi) continue;
                double reach=Math.clamp(0.,lo,hi);
                double rise=Math.sqrt(Math.max(0,RADIUS*RADIUS-reach*reach));
                boolean ramp=step && Math.abs(reach)>0.31;
                if (ramp) rise=RADIUS-0.071-0.325*(Math.abs(reach)-0.31);
                double depth=(a.maxY+rise-hub.y)/up.y;
                // At coplanar block seams use the centre of the tread,
                // regardless of which neighbour was enumerated first.
                if (depth<t.depth || depth==t.depth && lane!=0) continue;
                t.depth=depth;
                double patch=ramp ? Math.copySign(0.31,reach) : reach;
                t.patch=new Vec3(hx+ax*patch,a.maxY,hz+az*patch);
                t.grip=surface.grip;
                t.edge=patch/RADIUS;
            }
        }
        t.stroke=Math.min(t.depth,P.bump);
    }

    private static double demand(int throttle,double speed) {
        if (throttle==0) return -Math.clamp(speed*7,-1.04,1.04);
        if (speed*throttle< -0.08) return throttle*5.7;
        double target=throttle>0 ? P.top : -P.reverse;
        double available=Math.min(P.traction,P.power/Math.max(1,Math.abs(speed)))/P.mass;
        return Math.clamp((target-speed)*2,-available,available);
    }

    private Vec3 force(int i,double accel,double dt,boolean parkingBrake) {
        var t=tyres[i];
        var arm=t.patch.subtract(center);
        var speed=speedAt(arm);
        double along=speed.dot(t.travel);
        double compression=t.stroke+P.sag;
        var peer=tyres[i^1];
        // The stabilizer transfers load across the beam. A walking beam
        // equalizes the rear pair, leaving the unloaded end at full droop.
        double spring=compression+P.stabilizer*(t.stroke-peer.stroke);
        if (i>=4) spring+=P.equalizer*(tyres[i^2].stroke-t.stroke);
        double rate=along*t.edge-speed.y;
        double limit=Math.max(0,t.depth-0.62*P.bump);
        double bump=P.stop*limit*limit/P.bump;
        double reaction=P.spring[i/2]*(spring+bump)+P.damper[i/2]*rate*(rate<0 ? P.rebound : 1);
        t.load=compression<=0 ? 0 : Math.clamp(reaction,0.,P.mass*G*0.95);
        normal+=t.load;
        double free=Math.clamp(t.spin+dt*accel*3,-P.reverse,P.top);
        if (t.load<=0) {
            t.spin=free;
            return Vec3.ZERO;
        }
        if (parkingBrake && i>=4) {
            t.spin=0;
            t.brakeImpulse=Vec3.ZERO;
            // All tangential grip is reserved for the locked contact below.
            return t.travel.scale(-0.28*t.edge*t.load).add(0,t.load,0);
        }
        var lateral=t.travel.cross(UP);
        double longitudinal=accel/G;
        double transverse=-speed.dot(lateral)*13/G;
        double slip=Math.hypot(longitudinal,transverse);
        double ratio=slip>t.grip ? t.grip/slip : 1;
        t.spin=along+(free-along)*(1-ratio);
        // Horizontal reaction at a step edge acts in addition to the
        // traction circle. The carcass yields at a sharp Minecraft corner.
        double drive=t.load*(longitudinal*ratio-0.28*t.edge);
        return t.travel.scale(drive).add(lateral.scale(t.load*transverse*ratio)).add(0,t.load,0);
    }

    void advance(List<Surface> road,int throttle,int steering,double dt) {
        advance(road,throttle,steering,false,dt);
    }

    // A locked rear tyre resists the combined fore-aft and lateral slip.
    // An accumulated impulse limits each tyre to its own load and surface
    // friction. At rest it can cancel a small slope force without creeping.
    private void rearBrake(double dt) {
        omega=inverse(momentum);
        for (int pass=0;pass<5;pass++) for (int i=4;i<8;i+=2) {
            // Calculate both ends before applying either impulse so the
            // iteration order cannot steer the truck on a symmetric slope.
            Vec3 left=brakeDelta(tyres[i],dt),right=brakeDelta(tyres[i+1],dt);
            if (left!=Vec3.ZERO) impulse(tyres[i].patch.subtract(center),left);
            if (right!=Vec3.ZERO) impulse(tyres[i+1].patch.subtract(center),right);
        }
    }

    private Vec3 brakeDelta(Tyre t,double dt) {
        if (t.load<=0) return Vec3.ZERO;
        var arm=t.patch.subtract(center);
        var slip=speedAt(arm).multiply(1,0,1);
        double speed=slip.length();
        if (speed<1e-7) return Vec3.ZERO;
        var direction=slip.scale(1/speed);
        var next=t.brakeImpulse.subtract(slip.scale(0.5/compliance(arm,direction)));
        double limit=t.grip*t.load*dt;
        if (next.lengthSqr()>limit*limit) next=next.scale(limit/next.length());
        var delta=next.subtract(t.brakeImpulse);
        t.brakeImpulse=next;
        return delta;
    }

    void advance(List<Surface> road,int throttle,int steering,boolean parkingBrake,double dt) {
        // Limit requested curvature as speed rises. The tyres still decide
        // how much grip is available and the chassis can still roll on impact.
        double limit=Math.min(1,0.48*G/(P.steering*Math.max(1,velocity.horizontalDistanceSqr())));
        double rate=2.8*dt*(Math.abs(steer)>limit ? 1 : limit);
        steer+=Math.clamp(steering*limit-steer,-rate,rate);
        normal=0;
        for (int i=0;i<8;i++) sample(i,road);
        var force=new Vec3(0,-G*P.mass,0);
        var torque=Vec3.ZERO;
        double speed=velocity.dot(forward);
        // Disengage drive under the handbrake but allow the service brake.
        double accel=parkingBrake && speed*throttle>=-0.08 ? 0 : demand(throttle,speed);
        for (int i=0;i<8;i++) {
            var reaction=force(i,accel,dt,parkingBrake);
            force=force.add(reaction);
            torque=torque.add(tyres[i].patch.subtract(center).cross(reaction));
        }
        grounded=normal>0;
        var previous=velocity;
        velocity=velocity.add(force.scale(dt/P.mass));
        momentum=momentum.add(torque.scale(dt));
        if (parkingBrake && grounded) rearBrake(dt);
        center=center.add(previous.add(velocity).scale(0.5*dt));
        var spin=inverse(momentum);
        double w=spin.length();
        if (w>1e-10) rotation.premul(change.rotationAxis(w*dt,spin.x/w,spin.y/w,spin.z/w)).normalize();
        axes();
    }
}
