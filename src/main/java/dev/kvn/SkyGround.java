package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Arrays;

import static dev.kvn.SkyChassis.P;
import static dev.kvn.SkyProfile.*;

/** Capture real block shapes once per server tick, then query the sweep in memory. */
final class SkyGround {
    private record Surface(AABB box, double grip, boolean exposed) {}
    private final ArrayList<Surface> blocks=new ArrayList<>();
    private final Vector3d normal=new Vector3d(), arm=new Vector3d();
    private final Vector3d[] patch={new Vector3d(),new Vector3d(),new Vector3d(),new Vector3d()};
    private double lift;
    private boolean nearBorder;
    private final double[] grip=new double[18], floor=new double[18];
    private final double[] along=new double[9];

    SkyGround() {
        for (int i=0;i<9;i++) along[i]=SkySuspension.forward(i);
    }

    private long supportShape;

    boolean capture(SkyRanger sky,SkyChassis b) {
        blocks.clear();
        double margin=Math.min(6,0.35+0.32*b.omega.length());
        var area=sky.armor().bounds().inflate(margin).expandTowards(b.velocity.x*0.05,b.velocity.y*0.05,b.velocity.z*0.05);
        nearBorder=!sky.level().getWorldBorder().isWithinBounds(area);
        // Include the tangent plane below both return wheels, even on level ground.
        area=area.minmax(new AABB(b.origin.x-4.7,b.origin.y-1,b.origin.z-4.7,
                b.origin.x+4.7,b.origin.y+2.5,b.origin.z+4.7));
        long hash=1;
        var level=sky.level();
        for (var shape:level.getBlockCollisions(sky,area)) for (var box:shape.toAabbs()) {
            var pos=BlockPos.containing(box.getCenter());
            var state=level.getBlockState(pos);
            if (state.is(BlockTags.LEAVES)) continue;
            var above=BlockPos.containing(box.getCenter().x,box.maxY+1e-5,box.getCenter().z);
            boolean top=Math.abs(box.maxY-above.getY())>1e-5 || !level.getBlockState(above).isCollisionShapeFullBlock(level,above);
            double mu=state.is(BlockTags.ICE) ? P.ice :
                    state.is(BlockTags.SAND) || state.is(Blocks.GRAVEL) || state.is(Blocks.MUD)
                            || state.is(Blocks.SNOW_BLOCK) ? P.loose : P.grip;
            blocks.add(new Surface(box,mu,top));
            hash=31*hash+box.hashCode();
        }
        boolean unchanged=hash==supportShape;
        supportShape=hash;
        return unchanged;
    }

    private boolean lip(AABB box,double fx,double fz,double ceiling,Vector3d o) {
        if (box.maxY>ceiling+1.001) return false;
        var c=box.getCenter();
        double d=(c.x-o.x)*fx+(c.z-o.z)*fz;
        if (Math.abs(d)<1.65) return false;
        double x=c.x-Math.copySign(.94,d)*fx, z=c.z-Math.copySign(.94,d)*fz;
        for (var surface:blocks) {
            var a=surface.box;
            if (surface.exposed && a.maxY>=box.maxY-1.001 && a.maxY<=Math.min(ceiling,box.maxY-0.125)
                    && a.maxX>x-.04 && a.minX<x+.04 && a.maxZ>z-.04 && a.minZ<z+.04) return true;
        }
        return false;
    }

    void step(SkyChassis b,SkySuspension s,int throttle,int steer) {
        Arrays.fill(floor,Double.NEGATIVE_INFINITY);
        var o=b.origin;
        if (b.up.y>0.18) {
            double h=Math.hypot(b.forward.x,b.forward.z);
            double fx=b.forward.x/h,fz=b.forward.z/h;
            for (int i=0;i<18;i++) {
                int j=i%9;
                boolean end=j==0 || j==8;
                double x=i<9 ? GAUGE : -GAUGE;
                double px=o.x+b.right.x*x+b.forward.x*along[j];
                double pz=o.z+b.right.z*x+b.forward.z*along[j];
                double y=o.y+b.right.y*x+b.forward.y*along[j];
                double ceiling=s.stepCeiling(Math.max(y,o.y)+SkySuspension.EDGE);
                grip[i]=P.grip;
                for (var surface:blocks) {
                    var a=surface.box;
                    if (!surface.exposed || a.maxY<=floor[i] || a.maxY<y-0.65+Math.min(0,b.velocity.y*DT) || a.maxY>ceiling+(end?1:0)
                            || a.minX>px+1.12 || a.maxX<px-1.12 || a.minZ>pz+1.12 || a.maxZ<pz-1.12) continue;
                    double gap=SkySuspension.gap((a.minX+a.maxX)*.5-px,(a.minZ+a.maxZ)*.5-pz,
                            a.getXsize()*.5,a.getZsize()*.5,fx,fz);
                    if (gap>SkySuspension.EDGE || a.maxY>ceiling && !lip(a,fx,fz,ceiling,o)) continue;
                    double level=SkySuspension.edgeHeight(a.maxY,gap);
                    if (level>floor[i]) {
                        floor[i]=level;
                        grip[i]=surface.grip;
                    }
                }
            }
        }
        b.advance(floor,grip,throttle,steer,s.immersion(),s.waterHeight(),s.trim(),s.heel());
    }

    private void support(double depth,double x,double z,double y) {
        if (depth>lift+0.012) {
            for (var c:patch) c.set(x,y,z);
        } else if (depth>=lift-0.012) {
            if (x<patch[0].x) patch[0].set(x,y,z);
            if (x>patch[1].x) patch[1].set(x,y,z);
            if (z<patch[2].z) patch[2].set(x,y,z);
            if (z>patch[3].z) patch[3].set(x,y,z);
        }
        lift=Math.max(lift,depth);
    }

    private static Vec3 vec(Vector3d v) { return new Vec3(v.x,v.y,v.z); }

    private boolean riser(SkySuspension s,SkyChassis b,AABB box) {
        var o=b.origin;
        double x=Math.clamp(o.x,box.minX,box.maxX)-o.x, z=Math.clamp(o.z,box.minZ,box.maxZ)-o.z;
        double rise=-(x*b.up.x+z*b.up.z)/b.up.y;
        double ceiling=s.stepCeiling(o.y+Math.max(0,rise)+SkySuspension.EDGE);
        if (box.maxY<=ceiling) return true;
        double h=Math.hypot(b.forward.x,b.forward.z);
        return lip(box,b.forward.x/h,b.forward.z/h,ceiling,o);
    }

    // Sweep the same compound parts as the visible hitboxes. A glancing
    // impact removes only the blocked component. Keep a small separation so
    // that the next block seam cannot catch a hull sliding along a wall.
    private double clip(SkyArmor before,SkyChassis b,SkySuspension s,Vec3 offset,Vec3 step) {
        if (step.lengthSqr()<1e-18) return 1;
        double limit=1;
        var path=before.bounds().move(offset).expandTowards(step);
        for (var surface:blocks) {
            var box=surface.box;
            if (!path.intersects(box) || riser(s,b,box)) continue;
            for (var part:before.boxes()) {
                double t=part.contact(box,offset,step);
                if (t<limit) limit=t;
                if (t==0) return 0;
            }
        }
        return limit>=1 ? 1 : Math.max(0,limit-0.0001/step.length());
    }

    private void slide(SkyRanger sky,SkyChassis b,SkySuspension s,SkyArmor before,Vector3d start,
                       org.joml.Quaterniond previous,Vec3 delta) {
        double t=clip(before,b,s,Vec3.ZERO,delta);
        Vec3 offset=delta.scale(t);
        if (t<1) {
            // Resolve the larger horizontal component first. Test the full
            // compound after each component, including corners and thin posts.
            boolean xFirst=Math.abs(delta.x)>Math.abs(delta.z);
            for (int i=0;i<3;i++) {
                boolean x=i<2 && (i==0)==xFirst;
                Vec3 axis=i==2 ? new Vec3(0,delta.y,0)
                        : x ? new Vec3(delta.x,0,0) : new Vec3(0,0,delta.z);
                var remaining=axis.scale(1-t);
                double accepted=clip(before,b,s,offset,remaining);
                offset=offset.add(remaining.scale(accepted));
                if (accepted<1) {
                    if (i==2) b.velocity.y=0;
                    else if (x) b.velocity.x=0;
                    else b.velocity.z=0;
                }
            }
            b.center.set(start).add(offset.x,offset.y,offset.z);
            b.axes();
        }
        if (Math.abs(previous.dot(b.rotation))>=1-1e-14) return;
        var turned=new SkyArmor(sky,1,vec(b.origin),new Quaternionf(b.rotation));
        for (var surface:blocks) {
            var box=surface.box;
            if (!turned.bounds().intersects(box) || riser(s,b,box)) continue;
            if (turned.entering(box,before,false)!=null) {
                b.rotation.set(previous);
                b.momentum.zero();
                b.axes();
                return;
            }
        }
    }

    void resolve(SkyRanger sky,SkyChassis b,SkySuspension s,Vector3d start,org.joml.Quaterniond previous) {
        boolean upright=b.onTreads();
        lift=Double.NEGATIVE_INFINITY;
        var center=b.center;
        double sweep=0.42+Math.max(0,-b.velocity.y*DT)+6*b.omega.length()*DT;
        var up=new Vec3(0,sweep,0);
        var down=new Vec3(0,-sweep-0.003,0);
        SkyArmor pose=null, before=null;
        boolean stop=false;
        var delta=vec(center).subtract(vec(start));
        if (nearBorder) {
            pose=new SkyArmor(sky,1,vec(b.origin),new Quaternionf(b.rotation));
            stop=!sky.level().getWorldBorder().isWithinBounds(pose.bounds());
        }
        for (var surface:blocks) {
            var box=surface.box;
            if (upright && riser(s,b,box)) continue;
            if (pose==null) pose=new SkyArmor(sky,1,vec(b.origin),new Quaternionf(b.rotation));
            if (!pose.bounds().inflate(.005).expandTowards(delta.reverse()).intersects(box)) continue;
            if (!upright) {
                for (var part:pose.boxes()) {
                    var a=part.bounds;
                    if (a.minY>box.maxY+.003 || a.maxY+sweep<box.minY || a.minX>=box.maxX
                            || a.maxX<=box.minX || a.minZ>=box.maxZ || a.maxZ<=box.minZ) continue;
                    double t=part.contact(box,up,down);
                    if (t>=1) continue;
                    if (t<=1e-6) {
                        if (part.intersects(box) && box.maxY>center.y) stop=true;
                        continue;
                    }
                    double depth=sweep+t*down.y;
                    if (depth<lift-.012) continue;
                    double x=(Math.max(a.minX,box.minX)+Math.min(a.maxX,box.maxX))*.5-center.x;
                    double z=(Math.max(a.minZ,box.minZ)+Math.min(a.maxZ,box.maxZ))*.5-center.z;
                    support(depth,x,z,box.maxY-center.y-depth);
                }
            } else {
                if (before==null) before=new SkyArmor(sky,1,vec(previous.transform(P.com,arm).negate().add(start)),
                        new Quaternionf(previous));
                var part=pose.entering(box,before,false);
                if (part==null) {
                    if (delta.lengthSqr()<=.01) continue;
                    // A narrow post may be crossed entirely between two poses.
                    for (var old:before.boxes()) {
                        if (old.contact(box,Vec3.ZERO,delta)<1) {
                            part=old;
                            break;
                        }
                    }
                    if (part==null) continue;
                }
                if (part.part==OrientedBox.Part.BARREL) sky.barrelImpact(box);
                if (!stop) {
                    slide(sky,b,s,before,start,previous,delta);
                    return;
                }
                break;
            }
        }
        if (stop) {
            // Border and overturned hull contacts still allow a vertical drop.
            center.x=start.x;
            center.z=start.z;
            b.rotation.set(previous);
            b.velocity.x=b.velocity.z=0;
            b.momentum.zero();
            b.axes();
        }
        if (Double.isFinite(lift)) {
            center.y+=Math.max(0,lift+0.0001);
            normal.set(0,1,0);
            double fall=b.velocity.y;
            for (int j=0;j<5;j++) for (var r:patch) b.impact(r,normal);
            if (!upright) b.rollingResistance(Math.max(0,b.velocity.y-fall)*P.mass);
            b.grounded=true;
            b.axes();
        }
    }
}
