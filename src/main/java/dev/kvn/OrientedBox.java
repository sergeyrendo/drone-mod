package dev.kvn;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Minecraft broad phase and coordinate conversion for the Rust collision tests. */
public class OrientedBox {
    public enum Part { BODY, ARM, MOTOR, BLADE, LEG, CAMERA, POD, RACK, SOCKET, TRACK, TURRET, BARREL, HATCH, CONTACT }
    public final Part part;
    public final int index;
    public final Vec3 center, half;
    public final Quaternionf rotation;
    public final AABB bounds;
    // Local half extents, three world-space basis vectors, world half extents.
    final double[] geometry;

    OrientedBox(Part part, int index, Vec3 center, Vec3 half, Quaternionf rotation) {
        this.part = part;
        this.index = index;
        this.center = center;
        this.half = half;
        this.rotation = rotation;
        Vector3f x = rotation.transform(new Vector3f(1, 0, 0));
        Vector3f y = rotation.transform(new Vector3f(0, 1, 0));
        Vector3f z = rotation.transform(new Vector3f(0, 0, 1));
        geometry = new double[]{half.x, half.y, half.z, x.x, x.y, x.z,
                y.x, y.y, y.z, z.x, z.y, z.z, 0, 0, 0};
        NativeCore.bounds(geometry);
        bounds = new AABB(center, center).inflate(geometry[12], geometry[13], geometry[14]);
    }

    // Batched airframe output stores center offset, quaternion, then packed geometry.
    OrientedBox(Part part, int index, Vec3 base, double[] data, int i) {
        this.part = part;
        this.index = index;
        center = base.add(data[i], data[i + 1], data[i + 2]);
        rotation = new Quaternionf((float)data[i + 3], (float)data[i + 4], (float)data[i + 5], (float)data[i + 6]);
        geometry = java.util.Arrays.copyOfRange(data, i + 7, i + 22);
        half = new Vec3(geometry[0], geometry[1], geometry[2]);
        bounds = new AABB(center, center).inflate(geometry[12], geometry[13], geometry[14]);
    }

    static Vec3 rotate(Quaternionf q, Vec3 v) {
        Vector3f r = q.transform(v.toVector3f());
        return new Vec3(r.x, r.y, r.z);
    }

    double[] planes() { return null; }

    /** The same part with its ends moved inwards. */
    OrientedBox cut(Vec3 center, Vec3 half, Part part) { return new OrientedBox(part, index, center, half, rotation); }

    public Vec3 pick(Vec3 start, Vec3 end) {
        Vec3 a = start.subtract(center), b = end.subtract(center);
        double t = NativeCore.pick(geometry, planes(), a.x, a.y, a.z, b.x, b.y, b.z);
        return t < 0 ? null : start.lerp(end, t);
    }

    boolean contains(Vec3 point) {
        Vec3 p = point.subtract(center);
        return NativeCore.contains(geometry, planes(), p.x, p.y, p.z);
    }

    boolean intersects(AABB obstacle) {
        return bounds.intersects(obstacle) && contact(obstacle, Vec3.ZERO, Vec3.ZERO) == 0;
    }

    double contact(AABB obstacle, Vec3 offset, Vec3 travel) {
        if (!bounds.move(offset).expandTowards(travel).inflate(1e-6).intersects(obstacle)) return 1;
        Vec3 d = obstacle.getCenter().subtract(center).subtract(offset);
        return sweep(null, d, travel, obstacle.getXsize() * 0.5, obstacle.getYsize() * 0.5, obstacle.getZsize() * 0.5);
    }

    double contact(OrientedBox other, Vec3 travel) {
        if (!bounds.expandTowards(travel).inflate(1e-6).intersects(other.bounds)) return 1;
        Vec3 d = other.center.subtract(center);
        return sweep(other, d, travel, 0, 0, 0);
    }

    /** The narrow phase alone: against the other part, or a block of the given half size at this offset. */
    double sweep(OrientedBox other, Vec3 d, Vec3 travel, double hx, double hy, double hz) {
        return NativeCore.contact(geometry, other == null ? null : other.geometry, planes(), d.x, d.y, d.z,
                travel.x, travel.y, travel.z, hx, hy, hz);
    }

    /** Fraction of the travel until two parts of any shape touch. Each test cuts off
     * the empty corners of one part, so the later contact of the two is the real one. */
    static double first(OrientedBox moving, OrientedBox other, Vec3 travel) {
        double t = moving.contact(other, travel);
        return t < 1 && other instanceof Taper ? Math.max(t, other.contact(moving, travel.reverse())) : t;
    }
}
