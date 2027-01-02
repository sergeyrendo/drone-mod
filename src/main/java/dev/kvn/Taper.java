package dev.kvn;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A swept wing, fin or nose: its box cut down by flat faces that follow the slanted
 * edges of the model. The planes come from native/src/taper.rs, ends first. */
public final class Taper extends OrientedBox {
    static final int PLANES = 24;
    private final double[] planes;

    Taper(Part part, int index, Vec3 base, double[] data, int box, int planes) {
        super(part, index, base, data, box);
        this.planes = Arrays.copyOfRange(data, planes, planes + PLANES);
    }

    private Taper(Part part, int index, Vec3 center, Vec3 half, org.joml.Quaternionf rotation, double[] planes) {
        super(part, index, center, half, rotation);
        this.planes = planes;
    }

    /** The slanted sides stay where they are. Only the two ends along the length follow the new box. */
    @Override Taper cut(Vec3 center, Vec3 half, Part part) {
        Vec3 shift = rotate(new org.joml.Quaternionf(rotation).conjugate(), center.subtract(this.center));
        double[] moved = planes.clone();
        for (int i = 0; i < PLANES; i += 4) moved[i + 3] -= moved[i] * shift.x + moved[i + 1] * shift.y + moved[i + 2] * shift.z;
        moved[3] = moved[7] = axis() == 0 ? half.x : axis() == 1 ? half.y : half.z;
        return new Taper(part, index, center, half, rotation, moved);
    }

    /**
     * The part of a swept wing behind a plane across the fuselage, at this local Z. The root in front of the
     * plane becomes a plain box up to it, and the wedge starts where its leading edge crosses the plane.
     */
    List<OrientedBox> behind(double z) {
        double inner = side(20, 0, 2, -half.x), outer = side(20, 0, 2, half.x);
        if (axis() != 0 || Math.max(inner, outer) <= z) return List.of(this);
        // The end with the longer chord is the root. Its share of the length reaches past the plane.
        int root = inner > outer ? -1 : 1;
        double near = Math.max(inner, outer), far = Math.min(inner, outer);
        double width = far >= z ? 2 * half.x : 2 * half.x * (near - z) / (near - far);
        var rest = new ArrayList<OrientedBox>();
        double depth = z + half.z;
        if (depth > .02 && width > .02) rest.add(new OrientedBox(part, index,
                center.add(rotate(rotation, new Vec3(root * (half.x - width / 2), 0, (z - half.z) / 2))),
                new Vec3(width / 2, half.y, depth / 2), rotation));
        double left = 2 * half.x - width;
        if (left > .02) rest.add(cut(center.add(rotate(rotation, new Vec3(-root * (half.x - left / 2), 0, 0))),
                new Vec3(left / 2, half.y, half.z), part));
        return rest;
    }

    static boolean at(double[] data, int i) {
        return data[i] != 0 || data[i + 1] != 0 || data[i + 2] != 0;
    }

    int axis() { return planes[0] != 0 ? 0 : planes[1] != 0 ? 1 : 2; }

    /** Full length along the axis on which the section changes, in blocks. */
    public double length() { return planes[3] + planes[7]; }

    /** Local corners of the section at a fraction of the length: both sides of the
     * first remaining axis, each from low to high along the second one. */
    private double[][] section(double f) {
        int axis = axis(), u = axis == 0 ? 1 : 0, v = axis == 2 ? 1 : 2;
        double at = -planes[3] + length() * f;
        double[][] points = new double[4][3];
        for (int i = 0; i < 4; i++) {
            points[i][axis] = at;
            points[i][u] = side(8 + (i >> 1) * 4, axis, u, at);
            points[i][v] = side(16 + (i & 1) * 4, axis, v, at);
        }
        return points;
    }

    private double side(int plane, int axis, int across, double at) {
        return (planes[plane + 3] - planes[plane + axis] * at) / planes[plane + across];
    }

    public double[][] edges() {
        var near = section(0);
        var far = section(1);
        var edges = new double[12][];
        int[] ring = {0, 1, 3, 2};
        for (int i = 0; i < 4; i++) {
            int a = ring[i], b = ring[(i + 1) % 4];
            edges[3 * i] = edge(near[a], near[b]);
            edges[3 * i + 1] = edge(far[a], far[b]);
            edges[3 * i + 2] = edge(near[a], far[a]);
        }
        return edges;
    }

    private static double[] edge(double[] a, double[] b) {
        return new double[]{a[0], a[1], a[2], b[0], b[1], b[2]};
    }

    /** World bounds of equal lengths of the shape, which leave out most of the empty corners. */
    public List<AABB> slices(int count) {
        var slices = new ArrayList<AABB>(count);
        for (int i = 0; i < count; i++) {
            AABB slice = null;
            for (int end = i; end <= i + 1; end++) {
                for (var p : section((double)end / count)) {
                    Vec3 at = center.add(rotate(rotation, new Vec3(p[0], p[1], p[2])));
                    slice = slice == null ? new AABB(at, at) : slice.minmax(new AABB(at, at));
                }
            }
            slices.add(slice);
        }
        return slices;
    }

    @Override double[] planes() { return planes; }

    @Override double sweep(OrientedBox other, Vec3 d, Vec3 travel, double hx, double hy, double hz) {
        return NativeCore.taperContact(geometry, other == null ? null : other.geometry, planes, d.x, d.y, d.z,
                travel.x, travel.y, travel.z, hx, hy, hz);
    }
}
