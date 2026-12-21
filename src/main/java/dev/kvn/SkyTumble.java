package dev.kvn;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.Arrays;

/**
 * Free chassis motion while one belt has lost support. The entity origin is
 * between the soles, so all integration is about the centre of mass instead.
 * Horizontal speeds use the yaw frame (right, forward), in blocks per tick.
 */
final class SkyTumble {
    private static final double HEIGHT=1.65, GRAVITY=0.135;
    // Moments per unit mass. Most of the vehicle's mass is in the lower hull.
    private static final double ROLL_INERTIA=2.05, PITCH_INERTIA=5.9;
    private double across, along, spin, pitchRate;
    private int quiet;
    private boolean recovered;

    SkyTumble(SkySuspension s,Vec3 forward,Vec3 motion) {
        along=motion.dot(forward);
        across=motion.z*forward.x-motion.x*forward.z;
        spin=s.rollRate();
        pitchRate=s.pitchRate();
        Arrays.fill(s.compression,0);
    }

    void save(CompoundTag tag,SkySuspension s) {
        var data=new CompoundTag();
        data.putDouble("Right",across);
        data.putDouble("Forward",along);
        data.putDouble("Fall",s.vertical);
        data.putDouble("RollRate",spin);
        data.putDouble("PitchRate",pitchRate);
        data.putBoolean("Resting",quiet>=6);
        tag.put("Tumble",data);
    }

    SkyTumble(CompoundTag tag,SkySuspension s) {
        var data=tag.getCompound("Tumble");
        across=data.getDouble("Right");
        along=data.getDouble("Forward");
        s.vertical=data.getDouble("Fall");
        spin=data.getDouble("RollRate");
        pitchRate=data.getDouble("PitchRate");
        if (data.getBoolean("Resting")) {
            quiet=6;
            s.grounded=true;
        }
    }

    boolean recovered() { return recovered; }

    // The deepest contacts on opposite ends of the patch are sufficient to
    // support a rigid body. No triangle or block lists survive between ticks.
    private static final class Contact {
        double x,z,height;
        void set(double x,double z,double height) {
            this.x=x;
            this.z=z;
            this.height=height;
        }
    }
    private final Contact[] patch={new Contact(),new Contact(),new Contact(),new Contact()};
    private double lift;

    private void support(double depth,double x,double z,double height) {
        if (depth>lift+0.012) {
            for (var c:patch) c.set(x,z,height);
        } else if (depth>=lift-0.012) {
            if (x<patch[0].x) patch[0].set(x,z,height);
            if (x>patch[1].x) patch[1].set(x,z,height);
            if (z<patch[2].z) patch[2].set(x,z,height);
            if (z>patch[3].z) patch[3].set(x,z,height);
        }
        lift=Math.max(lift,depth);
    }

    // Cast the actual belts, armour, gun and scanner down onto the block
    // shapes. A face still intersecting at the *start* of the sweep is a
    // wall, not a foothold on which to teleport the vehicle upwards.
    private boolean contacts(SkyRanger sky,SkyArmor pose,Vec3 center,Vec3 forward,double sweep) {
        lift=Double.NEGATIVE_INFINITY;
        if (!sky.level().getWorldBorder().isWithinBounds(pose.bounds())) return false;
        var up=new Vec3(0,sweep,0);
        var down=new Vec3(0,-sweep-0.003,0);
        for (var shape:sky.level().getBlockCollisions(sky,pose.bounds().inflate(0.004))) {
            for (var block:shape.toAabbs()) {
                if (sky.foliage(block)) continue;
                for (var b:pose.boxes()) {
                    var a=b.bounds;
                    if (a.minY>block.maxY+0.003 || a.maxY<block.minY || a.minX>=block.maxX
                            || a.maxX<=block.minX || a.minZ>=block.maxZ || a.maxZ<=block.minZ) continue;
                    double t=b.contact(block,up,down);
                    if (t>=1) continue;
                    if (t<=1e-6) {
                        if (b.intersects(block)) return false;
                        continue;
                    }
                    double depth=sweep+t*down.y;
                    if (depth<lift-0.012) continue;
                    double x=(Math.max(a.minX,block.minX)+Math.min(a.maxX,block.maxX))*0.5-center.x;
                    double z=(Math.max(a.minZ,block.minZ)+Math.min(a.maxZ,block.maxZ))*0.5-center.z;
                    support(depth,z*forward.x-x*forward.z,x*forward.x+z*forward.z,block.maxY-center.y-depth);
                }
            }
        }
        return true;
    }

    // Resolve the vertical contact velocity at the lever arm, then the two
    // tangents. The friction budget is proportional to the normal impulse.
    private void impact(SkySuspension s,double cp,double sp) {
        for (int pass=0;pass<5;pass++) for (var c:patch) {
            double arm=c.x*cp;
            double normal=s.vertical+spin*arm+pitchRate*c.z;
            if (normal>=0) continue;
            double j=-normal*(normal < -0.55 ? 1.045 : 1)
                    /(1+arm*arm/ROLL_INERTIA+c.z*c.z/PITCH_INERTIA);
            s.vertical+=j;
            spin+=j*arm/ROLL_INERTIA;
            pitchRate+=j*c.z/PITCH_INERTIA;
            double sideArm=c.z*sp-c.height*cp;
            double side=Mth.clamp(-(across+spin*sideArm)/(1+sideArm*sideArm/ROLL_INERTIA),-0.75*j,0.75*j);
            across+=side;
            spin+=side*sideArm/ROLL_INERTIA;
            double longArm=-c.x*sp;
            double slip=along-spin*c.x*sp-pitchRate*c.height;
            double friction=Mth.clamp(-slip/(1+longArm*longArm/ROLL_INERTIA+c.height*c.height/PITCH_INERTIA),
                    -0.55*j,0.55*j);
            along+=friction;
            spin+=friction*longArm/ROLL_INERTIA;
            pitchRate-=friction*c.height/PITCH_INERTIA;
        }
        spin=Mth.clamp(spin*0.989,-0.38,0.38);
        pitchRate=Mth.clamp(pitchRate*0.984,-0.24,0.24);
    }

    Vec3 step(SkyRanger sky,SkySuspension s,Vec3 push) {
        var origin=sky.position();
        var forward=Vec3.directionFromRotation(0,sky.getYRot());
        var right=new Vec3(-forward.z,0,forward.x);
        Vec3 center=origin.add(sky.armor().hullUp().scale(HEIGHT));
        if (quiet>=6 && push.lengthSqr()<1e-8) {
            // Keep a resting side perfectly still. Recheck the supporting
            // blocks periodically so digging the ground away wakes the tank.
            if (sky.tickCount%10!=0) return origin;
            s.sampleWater(sky.level(),center.add(0,-HEIGHT,0),forward,0);
            if (s.immersion()==0 && contacts(sky,sky.armor(),center,forward,0.04)
                    && Double.isFinite(lift) && lift<0.002) return origin;
            quiet=0;
        }
        along+=push.dot(forward);
        across+=push.dot(right);
        // Buoyancy follows the displaced hull, even if the track origin has
        // swung out of the water. A water entry dissipates angular momentum.
        s.sampleWater(sky.level(),center.add(0,-HEIGHT,0),forward,along);
        double wet=s.immersion();
        if (wet>0) {
            spin+=(Math.IEEEremainder(-s.roll,Math.TAU)*0.045-spin*0.36)*wet;
            pitchRate+=(-s.pitch*0.045-pitchRate*0.36)*wet;
            along*=1-0.1*wet;
            across*=1-0.14*wet;
        }
        int steps=Mth.clamp((int)Math.ceil(Math.abs(s.vertical)*2+Math.abs(spin)*10+Math.abs(pitchRate)*12),3,10);
        double dt=1.0/steps;
        for (int i=0;i<steps;i++) {
            double buoyancy=wet>0 ? Mth.clamp((s.waterHeight()+HEIGHT-center.y)*0.105,-0.08,0.095)-s.vertical*0.36 : 0;
            s.vertical=Math.max(-3.05,s.vertical+dt*(wet*buoyancy-GRAVITY*(1-wet)));
            if (center.y+s.vertical*dt<s.entryLimit()+HEIGHT) s.vertical=Math.max(-0.12,s.vertical);
            double fall=s.vertical*dt;
            double pitch=Mth.clamp(s.pitch+pitchRate*dt,-1.25,1.25);
            double roll=s.roll+spin*dt;
            var next=center.add(right.scale(across*dt)).add(forward.scale(along*dt)).add(0,fall,0);
            double sweep=0.12+Math.max(0,-fall)+5*(Math.abs(pitch-s.pitch)+Math.abs(roll-s.roll));
            var rotation=new Quaternionf().rotationYXZ((180-sky.getYRot())*Mth.DEG_TO_RAD,(float)pitch,(float)roll);
            var foot=next.subtract(OrientedBox.rotate(rotation,new Vec3(0,HEIGHT,0)));
            if (!contacts(sky,new SkyArmor(sky,1,foot,rotation),next,forward,sweep)) {
                // A post or vertical wall arrests the sideways roll, while
                // gravity can still carry the chassis down alongside it.
                across=along=spin=pitchRate=0;
                pitch=s.pitch;
                roll=s.roll;
                next=center.add(0,fall,0);
                foot=origin.add(0,fall,0);
                rotation.rotationYXZ((180-sky.getYRot())*Mth.DEG_TO_RAD,(float)pitch,(float)roll);
                if (!contacts(sky,new SkyArmor(sky,1,foot,rotation),next,forward,0.12+Math.max(0,-fall))) {
                    s.vertical=0;
                    break;
                }
            }
            s.roll=roll;
            s.pitch=pitch;
            s.grounded=Double.isFinite(lift);
            if (s.grounded) {
                double correction=Math.max(0,lift+0.0001);
                next=next.add(0,correction,0);
                foot=foot.add(0,correction,0);
                impact(s,Math.cos(pitch),Math.sin(pitch));
            }
            origin=foot;
            center=next;
        }
        boolean balanced=s.grounded && patch[0].x< -0.35 && patch[1].x>0.35;
        if ((balanced || wet>0.4) && Math.abs(Math.IEEEremainder(s.roll,Math.TAU))<0.29
                && Math.abs(s.pitch)<0.84 && Math.abs(spin)<0.065) {
            s.roll=Math.IEEEremainder(s.roll,Math.TAU);
            s.resetRates();
            recovered=true;
        }
        double energy=across*across+along*along+s.vertical*s.vertical
                +ROLL_INERTIA*spin*spin+PITCH_INERTIA*pitchRate*pitchRate;
        if (s.grounded && wet==0 && Math.abs(Math.IEEEremainder(s.roll,Math.TAU))>0.68 && energy<0.0045) {
            if (++quiet>=6) {
                spin=pitchRate=s.vertical=across=along=0;
            }
        } else quiet=0;
        return origin;
    }
}
