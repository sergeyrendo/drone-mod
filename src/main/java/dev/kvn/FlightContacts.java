package dev.kvn;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Quaternionf;

import java.util.Arrays;

/** Reusable, tick-local snapshot. Only the game thread reads the level and the entity. */
final class FlightContacts {
    private static final double[] EMPTY = {};
    // contacts.rs: part count, block count, rotation pivot Y above the entity origin.
    private static final int HEADER = 3, PART = 11, BLOCK = 7, WEDGE = 16;
    private double[] data = EMPTY;
    private double[] geometry = EMPTY;
    private int cursor, surface, wedges;
    private final Shapes.DoubleLineConsumer writer = this::block;

    double[] geometry() {
        return geometry;
    }

    /** Return the pre-move hull for entity impacts if one is needed. The packed
     * block snapshot is valid until the next capture on this side of the game. */
    Airframe capture(Drone drone, Vec3 movement, Vec3 start, boolean entityHits) {
        geometry = EMPTY;
        double pivot = drone instanceof Swift swift ? swift.pivot()
                : drone instanceof Mavic mavic ? mavic.bodyOffset() + 4.9 / 40
                : drone instanceof Hornet wing ? wing.variant().pivot() : Drone.SCALE / 2;
        // Conservative spheres from native/airframe.rs: furthest tip from
        // the pivot, including fully extended blades, equipment and antenna.
        // The narrow phase below always uses the actual model geometry.
        double radius = drone instanceof Hornet h ? (h.variant().geran() ? 2.55 : 1.65) * h.variant().scale() : drone instanceof Mavic ? .85
                : drone instanceof Swift ? 1.0 : 1.35;
        double shift = drone instanceof Mavic mavic ? mavic.bodyOffset() / 2 : 0;
        Vec3 net = null;
        if (drone.netted()) {
            net = drone instanceof Mavic ? new Vec3(.55, .16 + shift, .56)
                    : drone instanceof Swift ? new Vec3(Swift.NET_X, Swift.NET_Y, Swift.NET_Z)
                    : drone instanceof Hornet wing ? wing.variant().extents() : new Vec3(.79, .38, .79);
            radius = net.length() + shift;
        }
        // Enclose arbitrary body rotation, one tick of travel, acceleration and the
        // ground-effect probe. Preserve partial shapes, including stairs and fences.
        // Client prediction starts at the last authoritative pose. The rendered
        // hull may still be interpolating towards it, even in a different block.
        Vec3 origin = start.add(0, pivot, 0);
        AABB area = new AABB(origin, origin).inflate(radius + 0.25)
                .expandTowards(movement).expandTowards(0, -0.75, 0);
        var level = drone.level();
        var blocks = new BlockCollisions<>(level, drone, area, false, (pos, shape) -> {
            surface = material(level.getBlockState(pos));
            return shape;
        });
        int ceiling = level.getMaxBuildHeight();
        var border = level.getWorldBorder();
        boolean atBorder = !border.isWithinBounds(area);
        if (!blocks.hasNext() && !atBorder && area.maxY < ceiling) {
            if (!entityHits || net != null) return null;
            // Hornet always evaluates its existing entity-impact path. For
            // FPV only build a detailed hull if a pickable entity is nearby.
            if (!(drone instanceof Hornet) && level.getEntities(drone,
                    new AABB(origin, origin).inflate(radius + movement.length() + .5),
                    e -> e.isAlive() && !e.isSpectator() && e.isPickable()).isEmpty()) return null;
            return new Airframe(drone, 1);
        }
        Airframe hull = net == null ? new Airframe(drone, 1, true) : null;
        int parts = 2;
        if (hull != null) {
            parts = 0;
            for (var box : hull.boxes()) if (box.part != OrientedBox.Part.SOCKET) parts++;
        }
        int blockStart = HEADER + PART * parts;
        cursor = blockStart;
        while (blocks.hasNext()) blocks.next().forAllBoxes(writer);
        if (area.maxY >= ceiling) {
            surface = 0;
            block(area.minX, ceiling, area.minZ, area.maxX, area.maxY + 1, area.maxZ);
        }
        if (atBorder) {
            // Border shapes can be infinite. Clip the outer faces before crossing JNI.
            surface = 0;
            border.getCollisionShape().forAllBoxes((x0, y0, z0, x1, y1, z1) ->
                    block(Math.max(x0, area.minX), Math.max(y0, area.minY), Math.max(z0, area.minZ),
                            Math.min(x1, area.maxX), Math.min(y1, area.maxY), Math.min(z1, area.maxZ)));
        }
        if (cursor == blockStart) return hull;
        data[0] = parts;
        data[1] = (cursor - blockStart) / BLOCK;
        data[2] = pivot;
        // Slanted wings and noses follow the blocks. Each part refers to its own by number.
        wedges = 0;
        if (hull != null) for (var box : hull.boxes()) {
            if (box instanceof Taper) cursor = append(cursor, box.planes());
        }
        cursor = HEADER;
        if (net != null) {
            // Same broad faces and narrow rim as the wrapped model.
            // The net absorbs the impact and shields the motors.
            Quaternionf q = drone.orientation(1);
            Vec3 offset = OrientedBox.rotate(q, new Vec3(0, -shift, 0));
            part(offset.x, offset.y, offset.z, q, net.multiply(.78, 1, .78), 0);
            part(offset.x, offset.y, offset.z, q, new Vec3(net.x, .012, net.z), 0);
        } else {
            var center = drone.position().add(0, pivot, 0);
            // Wings use the authoritative aircraft attitude as the reference
            // so the local wind deflection survives the simulation substeps.
            for (var box : hull.boxes()) {
                if (box.part == OrientedBox.Part.SOCKET) continue;
                int rotor = box.part == OrientedBox.Part.MOTOR || box.part == OrientedBox.Part.BLADE
                        ? 1 << box.index : 0;
                if (box instanceof Taper) rotor += WEDGE * ++wedges;
                part(box.center.x - center.x, box.center.y - center.y, box.center.z - center.z,
                        box.rotation, box.half, rotor);
            }
        }
        geometry = data;
        return hull;
    }

    private void part(double x, double y, double z, Quaternionf q, Vec3 half, int rotor) {
        data[cursor++] = x;
        data[cursor++] = y;
        data[cursor++] = z;
        data[cursor++] = q.x;
        data[cursor++] = q.y;
        data[cursor++] = q.z;
        data[cursor++] = q.w;
        data[cursor++] = half.x;
        data[cursor++] = half.y;
        data[cursor++] = half.z;
        data[cursor++] = rotor;
    }

    private int append(int at, double[] planes) {
        if (at + planes.length > data.length) data = Arrays.copyOf(data, Math.max(at + 16 * planes.length, data.length * 2));
        System.arraycopy(planes, 0, data, at, planes.length);
        return at + planes.length;
    }

    private void block(double x0, double y0, double z0, double x1, double y1, double z1) {
        if (!(x1 > x0 && y1 > y0 && z1 > z0)) return;
        if (cursor + BLOCK > data.length) data = Arrays.copyOf(data, Math.max(cursor + 16 * BLOCK, data.length * 2));
        data[cursor++] = x0;
        data[cursor++] = y0;
        data[cursor++] = z0;
        data[cursor++] = x1;
        data[cursor++] = y1;
        data[cursor++] = z1;
        data[cursor++] = surface;
    }

    private static int material(BlockState state) {
        if (state.is(BlockTags.ICE)) return 1;
        if (state.is(Blocks.SLIME_BLOCK)) return 2;
        if (state.is(Blocks.HONEY_BLOCK)) return 3;
        if (state.is(BlockTags.WOOL) || state.is(BlockTags.SAND) || state.is(Blocks.HAY_BLOCK)
                || state.is(Blocks.SNOW_BLOCK)) return 4;
        if (state.is(BlockTags.BEDS)) return 5;
        return 0;
    }
}
