package dev.kvn;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Unit-mass rigid body inside a taut net. Velocities are in blocks and radians per tick. */
final class NetBody {
    private static final Vec3[] NORMALS = {
            new Vec3(0,1,0), new Vec3(0,-1,0), new Vec3(1,0,0),
            new Vec3(-1,0,0), new Vec3(0,0,1), new Vec3(0,0,-1)
    };
    private record Contact(Vec3 arm, Vec3 normal) {}
    private final List<Contact> contacts = new ArrayList<>();
    private final List<Vec3> samples = new ArrayList<>();
    private final List<AABB> terrain;
    Rest rest;

    record Rest(Vec3 position, AABB area, List<AABB> terrain) {
        boolean unchanged(Drone drone) {
            return position.equals(drone.position()) && terrain.equals(obstacles(drone, area));
        }
    }

    private static List<AABB> obstacles(Drone drone, AABB area) {
        var boxes = new ArrayList<AABB>();
        for (var shape : drone.level().getBlockCollisions(drone, area)) boxes.addAll(shape.toAabbs());
        var border = drone.level().getWorldBorder();
        if (!border.isWithinBounds(area)) boxes.addAll(border.getCollisionShape().toAabbs());
        return boxes;
    }
    private final double[] depth = new double[6];
    private final Vec3 inverseInertia;
    private final Quaternionf inverse = new Quaternionf();
    private Vec3 center;
    private static final double CONTACT_MARGIN = .002;
    final Quaternionf rotation;
    Vec3 velocity, spin, position;
    boolean grounded, horizontal, vertical;
    double impact;

    NetBody(Drone drone, Vec3 motion, Vec3 angular) {
        rotation = drone.orientation(1);
        double offset = drone instanceof Mavic m ? m.bodyOffset() / 2 : 0;
        double pivot = drone instanceof Mavic ? 4.9 / 40 + 2 * offset
                : drone instanceof Swift swift ? swift.pivot()
                : drone instanceof Hornet ? Hornet.PIVOT : Drone.SCALE / 2;
        Vec3 half = drone instanceof Mavic ? new Vec3(.55, .16 + offset, .56)
                : drone instanceof Swift ? new Vec3(Swift.NET_X, Swift.NET_Y, Swift.NET_Z)
                : drone instanceof Hornet ? new Vec3(1.53, .41, 1.47) : new Vec3(.79, .38, .79);
        Vec3 shift = new Vec3(0, -offset, 0);
        center = drone.position().add(0, pivot, 0).add(OrientedBox.rotate(rotation, shift));
        double x = half.x, y = half.y, z = half.z;
        inverseInertia = new Vec3(3/(y*y+z*z), 3/(x*x+z*z), 3/(x*x+y*y));
        // Broad faces and a narrow rim. A square side wall would balance on its edge.
        int grid = drone instanceof Hornet ? 3 : 2;
        for (int i = -grid; i <= grid; i++) for (int j = -grid; j <= grid; j++) {
            double u = x*i/grid, v = z*j/grid;
            samples.add(new Vec3(.78*u, y, .78*v));
            samples.add(new Vec3(.78*u, -y, .78*v));
            if (Math.max(Math.abs(i), Math.abs(j)) == grid) samples.add(new Vec3(u, 0, v));
        }
        velocity = motion.multiply(.88, .955, .88);
        spin = angular.scale(.965);
        AABB area = new AABB(center, center).inflate(half.length() + velocity.length() + .2);
        terrain = obstacles(drone, area);
        int steps = Math.max(8, (int)Math.ceil((velocity.length() + spin.length()*half.length()) / .08));
        for (int i = 0; i < steps; i++) advance(1.0 / steps);
        position = center.subtract(OrientedBox.rotate(rotation, shift)).add(0, -pivot, 0);
        if (grounded && velocity.lengthSqr() + spin.lengthSqr() < .0001 && supported()) {
            velocity = spin = Vec3.ZERO;
            rest = new Rest(position, area, terrain);
        }
    }

    // Only put a slow body to sleep if the floor supports it around its mass centre.
    private boolean supported() {
        int quadrants = 0;
        for (Contact contact : contacts) {
            Vec3 r = contact.arm;
            if (contact.normal.y > 0 && Math.abs(r.x) > .01 && Math.abs(r.z) > .01)
                quadrants |= 1 << ((r.x > 0 ? 1 : 0) + (r.z > 0 ? 2 : 0));
        }
        return quadrants == 15;
    }

    private void advance(double dt) {
        velocity = velocity.add(0, -.065 * dt, 0);
        center = center.add(velocity.scale(dt));
        if (spin.lengthSqr() > 1e-12) {
            var turn = new Quaternionf().rotationAxis((float)(spin.length()*dt), spin.normalize().toVector3f());
            rotation.premul(turn).normalize();
        }
        grounded = false;
        if (terrain.isEmpty()) return;
        contacts.clear();
        java.util.Arrays.fill(depth, 0);
        for (Vec3 local : samples) {
            Vec3 arm = OrientedBox.rotate(rotation, local);
            Vec3 p = center.add(arm);
            for (AABB b : terrain) {
                // Keep almost coplanar supports in the same manifold despite integration drift.
                if (p.y >= b.maxY && p.y <= b.maxY + CONTACT_MARGIN &&
                        p.x >= b.minX && p.x < b.maxX && p.z >= b.minZ && p.z < b.maxZ) {
                    contacts.add(new Contact(arm, NORMALS[0]));
                    grounded = true;
                    continue;
                }
                if (!b.contains(p)) continue;
                int side = 0;
                double d = b.maxY - p.y;
                if (p.y - b.minY < d) { side = 1; d = p.y - b.minY; }
                if (b.maxX - p.x < d) { side = 2; d = b.maxX - p.x; }
                if (p.x - b.minX < d) { side = 3; d = p.x - b.minX; }
                if (b.maxZ - p.z < d) { side = 4; d = b.maxZ - p.z; }
                if (p.z - b.minZ < d) { side = 5; d = p.z - b.minZ; }
                depth[side] = Math.max(depth[side], d);
                contacts.add(new Contact(arm, NORMALS[side]));
            }
        }
        if (contacts.isEmpty()) return;
        grounded |= depth[0] > 0;
        vertical |= grounded || depth[1] > 0;
        horizontal |= depth[2] + depth[3] + depth[4] + depth[5] > 0;
        for (int i = 0; i < depth.length; i++) {
            if (depth[i] > 0) center = center.add(NORMALS[i].scale(depth[i]));
        }
        rotation.conjugate(inverse);
        for (int pass = 0; pass < 5; pass++) {
            for (Contact c : contacts) resolve(c.arm, c.normal);
        }
    }

    private void resolve(Vec3 arm, Vec3 normal) {
        double approach = -velocity.add(spin.cross(arm)).dot(normal);
        if (approach <= 1e-7) return;
        impact = Math.max(impact, approach);
        double push = impulse(arm, normal, approach * (approach > .16 ? 1.23 : 1), Double.MAX_VALUE);
        Vec3 slip = velocity.add(spin.cross(arm));
        slip = slip.subtract(normal.scale(slip.dot(normal)));
        if (slip.lengthSqr() > 1e-12) impulse(arm, slip.normalize().reverse(), slip.length(), .62 * push);
    }

    private double impulse(Vec3 arm, Vec3 direction, double speed, double limit) {
        // Transform the torque into body space to apply the diagonal inverse inertia tensor.
        Vec3 torque = arm.cross(direction);
        Vec3 local = OrientedBox.rotate(inverse, torque).multiply(inverseInertia);
        Vec3 response = OrientedBox.rotate(rotation, local);
        double magnitude = Math.min(limit, speed / (1 + torque.dot(response)));
        velocity = velocity.add(direction.scale(magnitude));
        spin = spin.add(response.scale(magnitude));
        return magnitude;
    }
}
