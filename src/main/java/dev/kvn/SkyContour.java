package dev.kvn;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** A convex model profile inside the oriented broad phase. */
public final class SkyContour extends OrientedBox {
    // Shared by all poses of a given model part. Keep the original edge data for debug rendering.
    static final class Profile {
        private int id;
        private double[][] planes, edges;
        private transient volatile Packed packed;

        int id() { return id; }

        Packed packed() {
            if (packed == null) packed = new Packed(flatten(planes, 4), flatten(edges, 6));
            return packed;
        }

        private static double[] flatten(double[][] rows, int width) {
            double[] data = new double[Math.multiplyExact(rows.length, width)];
            for (int i = 0; i < rows.length; i++) {
                if (rows[i].length != width) throw new IllegalArgumentException("Invalid contour data");
                System.arraycopy(rows[i], 0, data, i * width, width);
            }
            return data;
        }
    }

    private record Packed(double[] planes, double[] edges) {}
    private final Profile profile;

    SkyContour(Part part, Profile profile, Vec3 center, Vec3 half, Quaternionf rotation) {
        super(part, profile.id, center, half, rotation);
        this.profile = profile;
    }

    public double[][] edges() { return profile.edges; }

    @Override double[] planes() { return profile.packed().planes; }

    @Override boolean intersects(AABB block) {
        if (!super.intersects(block)) return false;
        Vec3 d = block.getCenter().subtract(center);
        return NativeCore.edgeOverlap(geometry, profile.packed().edges, d.x, d.y, d.z,
                block.getXsize() * 0.5, block.getYsize() * 0.5, block.getZsize() * 0.5);
    }
}
