package dev.kvn;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** A tight convex profile inside a cheap oriented broad phase. The same
 * half-spaces clip rays, players, aircraft and solid blocks. */
public final class SkyContour extends OrientedBox {
    record Profile(int id,double[][] planes,double[][] edges) {}
    private final Profile profile;

    SkyContour(Part part,Profile profile,Vec3 center,Vec3 half,Quaternionf rotation) {
        super(part,profile.id,center,half,rotation);
        this.profile = profile;
    }

    public double[][] edges() { return profile.edges; }

    private static double dot(double[] plane,Vec3 p) {
        return plane[0]*p.x+plane[1]*p.y+plane[2]*p.z;
    }

    @Override boolean contains(Vec3 p) {
        Vec3 v = local(p);
        for (var plane : profile.planes) if (dot(plane,v)>plane[3]+1e-7) return false;
        return true;
    }

    @Override public Vec3 pick(Vec3 start,Vec3 end) {
        var a = local(start);
        var delta = local(end).subtract(a);
        double enter = 0, leave = 1;
        for (var plane : profile.planes) {
            double gap = plane[3]-dot(plane,a), speed = dot(plane,delta);
            if (Math.abs(speed)<1e-10) {
                if (gap<0) return null;
            } else if (speed<0) enter = Math.max(enter,gap/speed);
            else leave = Math.min(leave,gap/speed);
            if (enter>leave) return null;
        }
        return start.lerp(end,enter);
    }

    @Override double contact(AABB box,Vec3 offset,Vec3 travel) {
        double start = super.contact(box,offset,travel);
        return start>=1 ? 1 : clip(start,box,null,offset,travel);
    }

    @Override double contact(OrientedBox other,Vec3 travel) {
        double start = super.contact(other,travel);
        return start>=1 ? 1 : clip(start,other.bounds,other,Vec3.ZERO,travel);
    }

    private double clip(double enter,AABB box,OrientedBox other,Vec3 offset,Vec3 travel) {
        Vec3 relative = box.getCenter().subtract(center).subtract(offset);
        double leave = 1, closest = Double.POSITIVE_INFINITY;
        boolean closing = false;
        for (var p : profile.planes) {
            Vec3 n = rotate(rotation,new Vec3(p[0],p[1],p[2]));
            double extent = other!=null ? other.radius(n) : 0.5*(Math.abs(n.x)*box.getXsize()
                    + Math.abs(n.y)*box.getYsize()+Math.abs(n.z)*box.getZsize());
            double gap = relative.dot(n)-extent-p[3], speed = travel.dot(n);
            if (-gap<closest) {
                closest = -gap;
                closing = speed>1e-9;
            }
            if (Math.abs(speed)<1e-10) {
                if (gap>=-1e-7) return 1;
            } else if (speed>0) enter = Math.max(enter,gap/speed);
            else leave = Math.min(leave,gap/speed);
            if (enter>=leave) return 1;
        }
        return enter==0 && travel.lengthSqr()>0 && !closing ? 1 : enter;
    }
}
