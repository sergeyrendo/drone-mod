package dev.kvn;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A box in model space transformed to the world. The enclosing AABB is only a broad phase. */
public final class OrientedBox {
    public enum Part { BODY, ARM, MOTOR, BLADE, LEG, CAMERA, POD, RACK, SOCKET }
    private static final Vec3[] WORLD = {new Vec3(1,0,0), new Vec3(0,1,0), new Vec3(0,0,1)};
    public final Part part;
    public final int index;
    public final Vec3 center, half;
    public final Quaternionf rotation;
    public final AABB bounds;
    private final Vec3 x, y, z;

    OrientedBox(Part part, int index, Vec3 center, Vec3 half, Quaternionf rotation) {
        this.part = part;
        this.index = index;
        this.center = center;
        this.half = half;
        this.rotation = rotation;
        x = rotate(rotation, WORLD[0]);
        y = rotate(rotation, WORLD[1]);
        z = rotate(rotation, WORLD[2]);
        bounds = new AABB(center, center).inflate(radius(WORLD[0]), radius(WORLD[1]), radius(WORLD[2]));
    }

    static Vec3 rotate(Quaternionf q, Vec3 v) {
        Vector3f r = q.transform(v.toVector3f());
        return new Vec3(r.x, r.y, r.z);
    }

    private Vec3 local(Vec3 point) {
        Vec3 v = point.subtract(center);
        return new Vec3(x.dot(v), y.dot(v), z.dot(v));
    }

    public Vec3 pick(Vec3 start, Vec3 end) {
        Vec3 a = local(start), b = local(end);
        AABB box = new AABB(half.reverse(), half);
        if (box.contains(a)) return start;
        return box.clip(a, b).map(p -> center.add(rotate(rotation, p))).orElse(null);
    }

    private double radius(Vec3 axis) {
        return half.x * Math.abs(x.dot(axis)) + half.y * Math.abs(y.dot(axis)) + half.z * Math.abs(z.dot(axis));
    }

    // Swept separating-axis test. Intersect the time intervals of the six face normals
    // and nine edge cross products. A stationary touching face allows tangential motion.
    double contact(AABB obstacle, Vec3 offset, Vec3 travel) {
        if (!bounds.move(offset).expandTowards(travel).inflate(1e-6).intersects(obstacle)) return 1;
        Vec3 gap = obstacle.getCenter().subtract(center).subtract(offset);
        double enter = Double.NEGATIVE_INFINITY, leave = Double.POSITIVE_INFINITY;
        double nearest = Double.POSITIVE_INFINITY;
        boolean closing = false;
        for (int i = 0; i < 15; i++) {
            Vec3 axis;
            if (i < 3) axis = WORLD[i];
            else if (i < 6) axis = i == 3 ? x : i == 4 ? y : z;
            else {
                Vec3 cross = (i < 9 ? x : i < 12 ? y : z).cross(WORLD[i%3]);
                if (cross.lengthSqr() < 1e-12) continue;
                axis = cross.normalize();
            }
            double limit = radius(axis) + 0.5 * (obstacle.getXsize() * Math.abs(axis.x)
                    + obstacle.getYsize() * Math.abs(axis.y) + obstacle.getZsize() * Math.abs(axis.z));
            double d = gap.dot(axis), speed = travel.dot(axis);
            double overlap = limit - Math.abs(d);
            if (overlap < nearest) {
                nearest = overlap;
                closing = speed * d > 1e-10;
            }
            if (Math.abs(speed) < 1e-9) {
                if (overlap <= 1e-7) return 1;
                continue;
            }
            double a = (d - limit) / speed, b = (d + limit) / speed;
            enter = Math.max(enter, Math.min(a,b));
            leave = Math.min(leave, Math.max(a,b));
            if (enter > leave || enter >= 1 || leave <= 0) return 1;
        }
        // A rotating tip may already touch a face. Let it move away from the face.
        return enter < 0 ? (closing ? 0 : 1) : enter;
    }
}
