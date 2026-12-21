package dev.kvn;

import org.joml.Quaterniond;
import org.joml.Vector3d;
import java.util.Arrays;

import static dev.kvn.SkyProfile.*;

/** One SI rigid body, including airborne motion. Local +X is right, -Z is forward. */
final class SkyChassis {
    static final SkyProfile P=new SkyProfile();
    final Vector3d center=new Vector3d(), velocity=new Vector3d(), momentum=new Vector3d();
    final Quaterniond rotation=new Quaterniond();
    final Vector3d origin=new Vector3d(), up=new Vector3d(), forward=new Vector3d(), right=new Vector3d();
    final Vector3d angles=new Vector3d(), omega=new Vector3d();
    final double[] belt=new double[2], travel=new double[2], load=new double[18], stroke=new double[18];
    private final double[] lastFloor=new double[18];
    private final Vector3d force=new Vector3d(), torque=new Vector3d(), arm=new Vector3d();
    private final Vector3d speed=new Vector3d(), tmp=new Vector3d(), reaction=new Vector3d();
    private final Quaterniond change=new Quaterniond();
    boolean grounded, parked;
    double groundSpeed, turn, total;
    private double powerDemand;

    SkyChassis() { Arrays.fill(lastFloor,Double.NEGATIVE_INFINITY); }

    void place(double x,double y,double z,double yaw,double pitch,double roll) {
        rotation.rotationYXZ(Math.PI-yaw,pitch,roll);
        center.set(P.com);
        rotation.transform(center).add(x,y,z);
        axes();
    }

    void axes() {
        rotation.transform(P.com,origin).negate().add(center);
        rotation.transform(0,1,0,up);
        rotation.transform(0,0,-1,forward);
        rotation.transform(1,0,0,right);
        rotation.getEulerAnglesYXZ(angles);
        inverse(momentum,omega);
        groundSpeed=velocity.dot(forward);
        turn=-omega.dot(up);
    }

    private void inverse(Vector3d world,Vector3d out) {
        rotation.transformInverse(world,out);
        P.inverse.transform(out);
        rotation.transform(out);
    }

    void impulse(Vector3d r,Vector3d j) {
        velocity.fma(1/P.mass,j);
        momentum.add(r.cross(j,tmp));
        inverse(momentum,omega);
    }

    double compliance(Vector3d r,Vector3d normal) {
        r.cross(normal,tmp);
        inverse(tmp,tmp);
        return 1/P.mass+tmp.cross(r).dot(normal);
    }

    double approach(Vector3d r,Vector3d normal) {
        return omega.cross(r,tmp).add(velocity).dot(normal);
    }

    // Split position correction is done by the collision caller. No bias velocity.
    void impact(Vector3d r,Vector3d n) {
        double v=approach(r,n);
        if (v>=0) return;
        double j=-(v< -1 ? 1+P.restitution : 1)*v/compliance(r,n);
        impulse(r,reaction.set(n).mul(j));
        omega.cross(r,speed).add(velocity);
        speed.fma(-speed.dot(n),n);
        double slip=speed.length();
        if (slip<1e-7) return;
        speed.div(slip);
        double drag=Math.min(P.friction*j,slip/compliance(r,speed));
        impulse(r,reaction.set(speed).mul(-drag));
    }

    /** Both bodies receive the same impulse at the same world-space point. */
    void collide(SkyChassis other,Vector3d point,Vector3d normal) {
        Vector3d a=point.sub(center,new Vector3d()), b=point.sub(other.center,new Vector3d());
        double v=approach(a,normal)-other.approach(b,normal);
        if (v>=0) return;
        double j=-(1+P.restitution)*v/(compliance(a,normal)+other.compliance(b,normal));
        reaction.set(normal).mul(j);
        impulse(a,reaction);
        other.impulse(b,reaction.negate());
    }

    void rollingResistance(double impulse) {
        // Energy dissipated by the armour scraping the ground. Bound the
        // resisting torque by the pressure patch and the real normal impulse.
        double l=momentum.length();
        if (l>0) momentum.mul(Math.max(0,1-0.43*impulse/l));
    }

    private void power(int throttle,int steer,double wet,double[] grip) {
        if (parked) {
            powerDemand=0;
            // Lock the drive sprockets. Only ground contact can brake the body.
            for (int side=0;side<2;side++) {
                belt[side]-=Math.clamp(belt[side],-DT*32,DT*32);
                travel[side]+=belt[side]*DT;
            }
            return;
        }
        double hill=Math.max(0,throttle*forward.y-0.04);
        double limit=(throttle>=0 ? P.top : -P.reverse)/(1+hill*9);
        boolean brake=throttle*groundSpeed< -0.12;
        double a=throttle==0 ? -Math.clamp(groundSpeed*5,-0.94,0.94)
                : brake ? throttle*5.4 : Math.clamp((limit-groundSpeed)*2,-2.85,2.85);
        double available=P.power/(P.mass*Math.max(1,Math.abs(groundSpeed)));
        if (a*groundSpeed>0) a=Math.clamp(a,-available,available);
        powerDemand+=Math.clamp(a-powerDemand,-DT*12,DT*12);
        double yaw=steer*0.54/(1+Math.abs(groundSpeed)*0.046);
        // On low-grip surfaces request a wider turn before the belts saturate.
        // Steering still comes exclusively from forces at loaded contacts.
        if (steer!=0 && grip!=null && Math.abs(groundSpeed)>1) {
            double weight=0,traction=0;
            for (int i=1;i<load.length;i++) {
                weight+=load[i];
                traction+=load[i]*grip[i];
            }
            if (weight>0) {
                double limitYaw=0.90*G*traction/(weight*Math.abs(groundSpeed));
                yaw=Math.clamp(yaw,-limitYaw,limitYaw);
            }
        }
        for (int side=0;side<2;side++) {
            double x=side==0 ? GAUGE : -GAUGE;
            double target=groundSpeed-x*yaw+powerDemand/7;
            // Free-running links can slip on ice or keep spinning off the ground.
            if (throttle==0 && steer==0 && Math.abs(groundSpeed)<0.025) target=0;
            if (brake && grip!=null) {
                double traction=0,weight=0;
                for (int i=side*9+1;i<=side*9+7;i++) {
                    traction+=load[i]*grip[i];
                    weight+=load[i];
                }
                if (weight>0 && traction*G<weight*Math.abs(powerDemand)) target=0;
            }
            if (wet>0) target+=(throttle*4-x*yaw-target)*wet;
            belt[side]+=Math.clamp(target-belt[side],-DT*13,DT*13);
            travel[side]+=belt[side]*DT;
        }
    }

    private void contact(int side,int i,double[] floor,double[] grip,double sideSlip) {
        int id=side*9+i;
        double x=side==0 ? GAUGE : -GAUGE;
        double z=(i-4)*PITCH;
        double base=origin.y+right.y*x+forward.y*(-z);
        double level=floor[id];
        // Transfer the raised guide's load to the end torsion bar, never add
        // an eighth spring. The lever reaches the actual sloping belt contact.
        if (i==1 || i==7) {
            double reach=i==1 ? 50.6/16 : -50.6/16;
            double guide=floor[id+(i==1?-1:1)]-0.40*up.y;
            double extra=forward.y*(reach+z);
            if (guide-extra>level) {
                level=guide;
                z=-reach;
                base+=extra;
            }
        }
        double extension=level-base;
        double prior=lastFloor[id];
        lastFloor[id]=level;
        stroke[id]=Math.clamp(extension,-P.sag,P.bump);
        double compression=P.sag+extension;
        if (compression<=0 || !onTreads()) return;
        arm.set(origin).sub(center).fma(x,right).fma(-z,forward).fma(stroke[id],up);
        omega.cross(arm,speed).add(velocity);
        double road=Double.isFinite(prior) ? Math.clamp((level-prior)/DT,-2,2) : 0;
        double rate=road-speed.y;
        double end=Math.max(0,extension-P.bump*0.60);
        double elastic=P.k[i]*(compression+P.stop*end*end/P.bump);
        double normal=Math.max(0,elastic+P.c[i]*rate*(rate<0 ? P.rebound : 1));
        // Beyond the stroke limit, the rigid skid takes the rest of the impulse.
        normal=Math.min(normal,P.mass*G*0.42);
        if (normal==0) return;
        load[id]=normal;
        total+=normal;
        double mu=grip==null ? P.grip : grip[id];
        double longitudinal=speed.dot(forward);
        double along=(belt[side]-longitudinal)*7/G;
        // Track ends must scrub in opposite directions during a pivot. Only
        // the shared translation gets the stronger lateral grip of both belts.
        double drag=Math.abs(turn)>0.01 ? 1.45 : 2.5;
        double scrub=parked ? speed.dot(right)*7 : Math.clamp(speed.dot(right)*drag,-1.3,1.3);
        double across=-(scrub+sideSlip*mu)/G;
        double scale=normal*Math.min(1,mu/Math.max(1e-9,Math.hypot(along,across)));
        reaction.set(forward).mul(along*scale).fma(across*scale,right);
        reaction.y=normal;
        force.add(reaction);
        torque.add(arm.cross(reaction,tmp));
    }

    // Resolve one impact at the centre of the deepest contact patch. Find its
    // depth first so the impulse is independent of which tread is scanned first.
    private final Vector3d vertical=new Vector3d(0,1,0), patch=new Vector3d();
    private final double[] penetration=new double[18];
    private void bottom(double[] floor) {
        if (velocity.y>=-2 || !onTreads()) return;
        double depth=0;
        for (int side=0;side<2;side++) {
            double base=origin.y+(side==0?GAUGE:-GAUGE)*right.y+P.bump*up.y;
            for (int i=1;i<=7;i++) {
                int id=side*9+i;
                penetration[id]=floor[id]-base-(4-i)*PITCH*forward.y;
                depth=Math.max(depth,penetration[id]);
            }
        }
        if (depth<=0) return;
        int count=0;
        patch.zero();
        for (int side=0;side<2;side++) for (int i=1;i<=7;i++) {
            double d=penetration[side*9+i];
            if (d<=0 || d<depth-.012) continue;
            arm.set(origin).sub(center).fma(side==0?GAUGE:-GAUGE,right)
                    .fma((4-i)*PITCH,forward).fma(P.bump,up);
            patch.add(arm);
            count++;
        }
        patch.div(count);
        if (count==14) patch.set(0,patch.y,0);
        center.y+=depth;
        impact(patch,vertical);
        grounded=true;
        axes();
    }

    boolean onTreads() { return up.y>0.48 && Math.abs(right.y)<0.37; }

    private void tension(int start) {
        for (int i=start+1;i<=start+6;i++) stroke[i]=Math.max(stroke[i],stroke[i-1]-0.215);
        for (int i=start+5;i>=start;i--) stroke[i]=Math.max(stroke[i],stroke[i+1]-0.215);
        for (int a=start;a<=start+4;a++) for (int b=a+2;b<=start+6;b++) {
            for (int i=a+1;i<b;i++) {
                double sag=0.012*(i-a)*(b-i);
                double line=stroke[a]+(stroke[b]-stroke[a])*(i-a)/(b-a);
                stroke[i]=Math.max(stroke[i],line-sag);
            }
        }
    }

    void advance(double[] floor,double[] grip,int throttle,int steer,double wet,double waterY,double trim,double heel) {
        force.set(0,-P.mass*G,0);
        torque.zero();
        total=0;
        if (parked) throttle=steer=0;
        power(throttle,steer,wet,grip);
        // During a side impact or a drop there is no second belt to brace
        // against. Ramp up lateral grip as both tracks take the weight.
        double left=0,rightLoad=0;
        for (int i=1;i<=7;i++) {
            left+=load[9+i];
            rightLoad+=load[i];
        }
        double support=Math.min(1,Math.min(left,rightLoad)/(P.mass*G*.2));
        Arrays.fill(load,0);
        // Project onto the horizontal transverse axis so a vertical landing
        // or suspension stroke cannot act as a steering input. Blend in with
        // speed to preserve low-speed pivots and broadside vehicle pushes.
        double h=Math.hypot(forward.x,forward.z);
        double drift=h>1e-6 ? (velocity.z*forward.x-velocity.x*forward.z)/h : 0;
        double speed=h>1e-6 ? Math.abs(velocity.x*forward.x+velocity.z*forward.z)/h : 0;
        double sideSlip=drift*18*speed/(speed+1.5)*support;
        for (int side=0;side<2;side++) {
            for (int i=1;i<=7;i++) contact(side,i,floor,grip,sideSlip);
            tension(side*9+1);
        }
        grounded=total>0;
        if (wet>0) {
            double depth=waterY+P.com.y-center.y;
            double lift=G+Math.clamp(36*depth,-G,38)-velocity.y*8;
            force.y+=P.mass*wet*Math.max(0,lift);
            double drive=throttle>0 ? 4 : throttle<0 ? -2.3 : 0;
            double accel=(drive-groundSpeed)*(1.4+Math.max(0,Math.abs(groundSpeed)-4)*0.22);
            force.fma(P.mass*wet*accel*(grounded?0.35:1),forward);
            force.fma(-P.mass*wet*2.9*velocity.dot(right),right);
            // Metacentric restoring moment and yaw drag exist only in water.
            // Limit the entry impulse on very tall drops. Once afloat only the
            // steady restoring moment remains.
            double entrySpeed=Math.clamp(-velocity.y,0,20);
            tmp.set((trim-angles.x)*(17+entrySpeed*9),(turn-steer*0.286)*3.1,
                    (heel-Math.IEEEremainder(angles.z,Math.TAU))*17);
            tmp.x-=omega.dot(right)*6.4;
            tmp.z+=omega.dot(forward)*6.4;
            tmp.x/=P.inverse.m00();
            tmp.y/=P.inverse.m11();
            tmp.z/=P.inverse.m22();
            torque.fma(wet,rotation.transform(tmp));
        }
        center.fma(DT,velocity).fma(0.5*DT*DT/P.mass,force);
        velocity.fma(DT/P.mass,force);
        momentum.fma(DT,torque);
        inverse(momentum,omega);
        double spin=omega.length();
        if (spin>1e-12) rotation.premul(change.rotationAxis(spin*DT,omega.x/spin,omega.y/spin,omega.z/spin)).normalize();
        axes();
        bottom(floor);
    }
}
