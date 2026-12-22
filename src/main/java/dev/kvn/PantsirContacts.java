package dev.kvn;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static dev.kvn.PantsirChassis.P;
import static dev.kvn.PantsirChassis.UP;
import static dev.kvn.PantsirProfile.*;

/** Continuous translation test with the rotating parts' projected radii at
 * both ends of the substep. The shortest separating axis supplies the impulse
 * normal, including wall, roof and oblique edge hits. */
final class PantsirContacts {
    private static final Vec3[] WORLD={UP,new Vec3(1,0,0),new Vec3(0,0,1)};
    private static final class Hit {
        final Vec3 point,normal;
        final double depth;
        double impulse,target,compliance;
        Vec3 arm;
        Hit(Vec3 point,Vec3 normal,double depth) {
            this.point=point;
            this.normal=normal;
            this.depth=depth;
        }
    }
    private final ArrayList<Hit> hits=new ArrayList<>();
    private double enter,exit,depth;
    private Vec3 normal,from,to,extent;
    private OrientedBox old,part;

    private static Vec3 axis(OrientedBox box,int i) {
        var g=box.geometry;
        int k=3+3*i;
        return new Vec3(g[k],g[k+1],g[k+2]);
    }

    private static double radius(OrientedBox box,Vec3 n) {
        double r=0;
        var g=box.geometry;
        for (int i=0,k=3;i<3;i++,k+=3) r+=g[i]*Math.abs(n.x*g[k]+n.y*g[k+1]+n.z*g[k+2]);
        return r;
    }

    // At first contact use the separating axis of the touching parts.
    // A centre-to-centre impulse also brakes motion parallel to a long side.
    static Vec3 surfaceNormal(OrientedBox a,OrientedBox b,Vec3 travel,double t) {
        var delta=a.center.add(travel.scale(t)).subtract(b.center);
        Vec3 normal=Vec3.ZERO;
        double best=Double.NEGATIVE_INFINITY;
        for (int i=0;i<15;i++) {
            Vec3 direction=i<3 ? axis(a,i) : i<6 ? axis(b,i-3)
                    : axis(a,(i-6)/3).cross(axis(b,(i-6)%3));
            if (direction.lengthSqr()<1e-9) continue;
            Vec3 n=direction.normalize();
            double d=delta.dot(n);
            double gap=Math.abs(d)-radius(a,n)-radius(b,n);
            if (gap>best+1e-7) {
                best=gap;
                normal=d<0 ? n.reverse() : n;
            }
        }
        return normal;
    }

    private boolean clip(Vec3 axis) {
        double l=axis.length();
        if (l<1e-6) return true;
        var n=axis.scale(1/l);
        double width=Math.abs(n.x)*extent.x+Math.abs(n.y)*extent.y+Math.abs(n.z)*extent.z;
        double a=from.dot(n),b=to.dot(n);
        double r0=radius(old,n)+width,r1=radius(part,n)+width;
        for (int s=-1;s<=1;s+=2) {
            double initial=s*a-r0, fin=s*b-r1;
            if (initial>0 && fin>0) return false;
            if (initial>0) {
                double entry=initial/(initial-fin);
                if (entry>enter) {
                    enter=entry;
                    normal=n.scale(s);
                    depth=-fin;
                }
            } else if (fin>0) exit=Math.min(exit,initial/(initial-fin));
            else if (enter==0 && -fin<depth) {
                depth=-fin;
                normal=n.scale(s);
            }
        }
        return enter<=exit;
    }

    private void contact(AABB block) {
        var c=block.getCenter();
        from=old.center.subtract(c);
        to=part.center.subtract(c);
        extent=new Vec3(block.getXsize(),block.getYsize(),block.getZsize()).scale(0.5);
        enter=0;
        exit=1;
        depth=Double.POSITIVE_INFINITY;
        for (var n:WORLD) if (!clip(n)) return;
        for (int i=0;i<3;i++) {
            var u=axis(part,i);
            if (!clip(u)) return;
            for (var n:WORLD) if (!clip(u.cross(n))) return;
        }
        if (!Double.isFinite(depth) || exit<1 && enter==0) return;
        // Choose the supporting edge nearest the obstacle, not the centre
        // of the world AABB. A corner hit therefore creates angular momentum.
        Vec3 p=part.center;
        for (int i=0;i<3;i++) {
            var u=axis(part,i);
            double half=part.geometry[i], cos=normal.dot(u);
            double d=Math.abs(cos)>0.012 ? -Math.copySign(half,cos) : Math.clamp(-to.dot(u),-half,half);
            p=p.add(u.scale(d));
        }
        var point=new Vec3(Math.clamp(p.x,block.minX,block.maxX),Math.clamp(p.y,block.minY,block.maxY),
                Math.clamp(p.z,block.minZ,block.maxZ));
        hits.add(new Hit(point,normal,depth));
    }

    void resolve(PantsirChassis b,List<PantsirChassis.Surface> road,
                 List<OrientedBox> before,List<OrientedBox> after) {
        resolve(b,road,before,after,null);
    }

    void resolve(PantsirChassis b,List<PantsirChassis.Surface> road,
                 List<OrientedBox> before,List<OrientedBox> after,Pantsir truck) {
        hits.clear();
        for (var t:b.tyres) {
            if (t.depth>P.bump && b.speedAt(t.patch.subtract(b.center)).y< -1)
                hits.add(new Hit(t.patch,UP,(t.depth-P.bump)*b.up.y));
        }
        boolean upright=b.up.y>0.65;
        for (int i=0;i<after.size();i++) {
            old=before.get(i);
            part=after.get(i);
            var area=old.bounds.minmax(part.bounds);
            for (var surface:road) {
                var block=surface.box();
                if (!area.intersects(block)) continue;
                // The circular tread handles steps below the hub; the
                // sidewall still catches a ledge during a sideways slide.
                if (upright && part.part==OrientedBox.Part.TRACK && block.maxY<part.center.y) {
                    var v=b.speedAt(part.center.subtract(b.center));
                    if (Math.abs(v.dot(b.right))<2 || block.maxY<part.center.y-RADIUS+0.24) continue;
                }
                int count=hits.size();
                contact(block);
                if (part.part==OrientedBox.Part.HATCH && hits.size()>count && truck!=null && truck.slam(part))
                    hits.removeLast();
            }
        }
        if (hits.isEmpty()) return;
        var shift=Vec3.ZERO;
        for (var h:hits) {
            if (h.normal.y>0.35) b.grounded=true;
            double gap=h.depth-shift.dot(h.normal);
            if (gap>0) shift=shift.add(h.normal.scale(gap));
        }
        b.center=b.center.add(shift);
        // Accumulated normal impulses let an early contact give load
        // back to a later one. In particular, a flat landing cannot kick
        // the body sideways just because one tyre was enumerated first.
        for (var h:hits) {
            h.arm=h.point.subtract(b.center);
            double closing=b.speedAt(h.arm).dot(h.normal);
            h.target=closing< -1 ? -closing*P.restitution : 0;
            h.compliance=b.compliance(h.arm,h.normal);
        }
        for (int pass=0;pass<8;pass++) for (var h:hits) {
            double dv=h.target-b.speedAt(h.arm).dot(h.normal);
            double delta=Math.max(-h.impulse,dv/h.compliance);
            if (Math.abs(delta)<1e-6) continue;
            b.impulse(h.arm,h.normal.scale(delta));
            h.impulse+=delta;
        }
        for (var h:hits) b.friction(h.arm,h.normal,h.impulse);
        b.axes();
    }
}
