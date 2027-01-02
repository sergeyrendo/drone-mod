package dev.kvn;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static dev.kvn.OrientedBox.Part.*;

/** Render and collision snapshots share the native Blockbench part definitions. */
public final class Airframe {
    public record Rotor(float x, float y, float z, int sign, float rest) {}
    private static final int KVN = 0, MAVIC = 1, SWIFT = 3;
    private static final int STRIDE = 24 + Taper.PLANES, MAX_PARTS = 45;
    private static final OrientedBox.Part[] PARTS = {BODY, ARM, MOTOR, BLADE, LEG, CAMERA, POD, RACK, SOCKET};
    // Keep the entire snapshot for batched ray and movement queries.
    private final double[] parts = new double[MAX_PARTS * STRIDE];
    public static final List<Rotor> MAVIC_ROTORS = rotors(MAVIC);
    private static final float DAMAGED_RADIUS = NativeCore.damagedRadius();
    private static final List<Rotor> KVN_ROTORS = rotors(KVN);
    private static final List<Rotor> SWIFT_ROTORS = rotors(SWIFT);
    private static final float[] SOCKETS = new float[Drum.SIZE * 2];

    static {
        for (int i = 0; i < Drum.SIZE; i++) {
            SOCKETS[2 * i] = Drum.x(i);
            SOCKETS[2 * i + 1] = Drum.y(i);
        }
    }

    private static List<Rotor> rotors(int model) {
        float[] data = new float[4 * 5];
        NativeCore.rotors(model, data);
        List<Rotor> rotors = new ArrayList<>(4);
        for (int i = 0; i < data.length; i += 5) {
            rotors.add(new Rotor(data[i], data[i + 1], data[i + 2], (int)data[i + 3], data[i + 4]));
        }
        return List.copyOf(rotors);
    }

    public record Hit(Drone drone, OrientedBox box, Vec3 point) {}

    // Keep the normal entity dimensions for world queries. Vanilla inflates the target
    // and TaCZ expands and moves it before clipping the shot. In either case only the
    // actual moving parts at the time of impact should stop the ray.
    static final class Target extends AABB {
        private final Drone drone;

        Target(Drone drone, AABB bounds) {
            super(bounds.minX, bounds.minY, bounds.minZ, bounds.maxX, bounds.maxY, bounds.maxZ);
            this.drone = drone;
        }

        @Override public AABB expandTowards(double x, double y, double z) {
            return new Target(drone, super.expandTowards(x, y, z));
        }

        @Override public AABB move(double x, double y, double z) {
            return new Target(drone, super.move(x, y, z));
        }

        @Override public AABB inflate(double x, double y, double z) {
            return new Target(drone, super.inflate(x, y, z));
        }

        @Override public Optional<Vec3> clip(Vec3 start, Vec3 end) {
            Hit hit = new Airframe(drone, 1).pick(drone, start, end);
            return hit == null ? Optional.empty() : Optional.of(hit.point());
        }
    }

    public static Rotor rotor(Drone drone, int index) {
        return (drone instanceof Mavic ? MAVIC_ROTORS : drone instanceof Swift ? SWIFT_ROTORS : KVN_ROTORS).get(index);
    }

    public static float bladeScale(Mavic drone, int index) {
        if (!drone.brokenRotor(index)) return 1;
        return Integer.bitCount(drone.brokenRotors()) == 1 ? DAMAGED_RADIUS : 0;
    }
    private final List<OrientedBox> boxes;
    private final AABB bounds;

    public Airframe(Drone drone, float partial) {
        this(drone, partial, false);
    }

    Airframe(Drone drone, float partial, boolean simulation) {
        boolean client = drone.level().isClientSide;
        Vec3 base = client ? drone.getPosition(partial) : drone.position();
        int model = drone.flightModel();
        int layout = -1;
        float[] mounts = SOCKETS;
        Quaternionf attitude;
        if (drone instanceof Hornet wing) {
            model = wing.variant().geometry();
            if (wing.hasBooster()) layout = wing.flightTicks() < 0 ? 1 : 2;
            var pose = simulation ? wing.physicsPose() : wing.modelPose(partial);
            base = base.add(pose.offset());
            attitude = pose.rotation();
        } else if (drone instanceof Mavic m) {
            base = base.add(0, m.bodyOffset(), 0);
            layout = m.layout();
            attitude = m.orientation(partial);
        } else {
            attitude = drone.orientation(partial);
            if (drone instanceof Swift swift) {
                base = base.add(0, swift.pivot(), 0);
                layout = swift.battery().isEmpty() ? 0 : 1;
                mounts = swift.mount();
            }
        }

        int broken = 0;
        boolean singleRotor = drone instanceof Hornet;
        for (int i = 0; i < (singleRotor ? 1 : 4); i++) {
            if (drone.brokenRotor(i)) broken |= 1 << i;
        }
        // Fixed wings have a shared propeller phase. Use the three spare channels
        // for differential travel, pivot height and pivot depth. Both Gerans
        // have the same hinge height, so that channel carries common travel.
        var hinge = drone instanceof Hornet wing ? wing.variant().aileron() : null;
        int count = NativeCore.airframe(model, layout, broken, drone.rotorAngle(0, partial),
                drone instanceof Hornet wing ? wing.aileronAngle(partial) : drone.rotorAngle(1, partial),
                drone instanceof Hornet wing && wing.variant().geran() ? wing.elevonAngle(partial) :
                        hinge != null ? (float)(hinge.y()*16) : singleRotor ? 0 : drone.rotorAngle(2, partial),
                hinge != null ? (float)(hinge.z()*16) : singleRotor ? 0 : drone.rotorAngle(3, partial), Drone.SCALE,
                attitude.x, attitude.y, attitude.z, attitude.w, mounts, parts);
        boxes = new ArrayList<>(count);
        AABB total = null;
        int torn = drone instanceof Hornet wing ? wing.torn() : 0;
        for (int i = 0, n = 0; n < count; n++) {
            var box = part(base, parts, n * STRIDE);
            if (torn != 0) {
                var wing = ((Hornet)drone).variant();
                double root = wing.wingRoot();
                box = trim(box, base.add(0, wing.pivot(), 0), attitude, (torn & 2) != 0 ? root : 99, (torn & 1) != 0 ? root : 99,
                        wing.wingBack(), 99);
                if (box == null) continue;
                // Close the gap in the batch that the native rays and sweeps read.
                System.arraycopy(parts, n * STRIDE, parts, i, STRIDE);
                System.arraycopy(box.geometry, 0, parts, i + 9, box.geometry.length);
                if (box.planes() != null) System.arraycopy(box.planes(), 0, parts, i + 24, Taper.PLANES);
            }
            parts[i + 2] = box.center.x;
            parts[i + 3] = box.center.y;
            parts[i + 4] = box.center.z;
            i += STRIDE;
            boxes.add(box);
            total = total == null ? box.bounds : total.minmax(box.bounds);
        }
        bounds = total;
    }

    private static OrientedBox part(Vec3 base, double[] data, int i) {
        var part = PARTS[(int)data[i]];
        int index = (int)data[i + 1];
        return Taper.at(data, i + 24) ? new Taper(part, index, base, data, i + 2, i + 24)
                : new OrientedBox(part, index, base, data, i + 2);
    }

    /**
     * What is left of a part after the airframe broke across a wing or the nose, or null.
     * Right and left are distances from the centreline. Parts behind the back plane keep their full width.
     */
    static OrientedBox trim(OrientedBox box, Vec3 pivot, Quaternionf q, double right, double left, double back, double nose) {
        var inverse = new Quaternionf(q).conjugate();
        Vec3 local = OrientedBox.rotate(inverse, box.center.subtract(pivot));
        if (local.z < back) right = left = 99;
        // A part that stands across the model's axes stays or goes as a whole. So does a taper
        // across its length, because the rest would no longer be a wedge.
        var x = OrientedBox.rotate(inverse, OrientedBox.rotate(box.rotation, new Vec3(1, 0, 0)));
        var z = OrientedBox.rotate(inverse, OrientedBox.rotate(box.rotation, new Vec3(0, 0, 1)));
        boolean alongX = Math.abs(x.x) > .999 && !(box instanceof Taper taper && taper.axis() != 0);
        boolean alongZ = Math.abs(z.z) > .999 && !(box instanceof Taper taper && taper.axis() != 2);
        double spanX = alongX ? box.half.x : 0, spanZ = alongZ ? box.half.z : 0;
        double minX = Math.max(local.x - spanX, -right), maxX = Math.min(local.x + spanX, left);
        double minZ = local.z - spanZ, maxZ = Math.min(local.z + spanZ, nose);
        double width = maxX - minX, length = maxZ - minZ;
        if (width < Math.min(.02, 2*spanX) - 1e-9 || length < Math.min(.02, 2*spanZ) - 1e-9) return null;
        if (width > 2*spanX - 1e-6 && length > 2*spanZ - 1e-6) return box;
        var center = pivot.add(OrientedBox.rotate(q, new Vec3((minX + maxX) / 2, local.y, (minZ + maxZ) / 2)));
        return box.cut(center, new Vec3(alongX ? width / 2 : box.half.x, box.half.y, alongZ ? length / 2 : box.half.z), box.part);
    }

    public List<OrientedBox> boxes() { return boxes; }
    public AABB bounds() { return bounds; }

    static void mounted(List<OrientedBox> result,WingVariant wing,Vec3 pivot,Quaternionf q) {
        parked(result,wing,pivot,q,1,0);
    }

    /** An aircraft without its launcher, booster or control deflection. */
    static List<OrientedBox> hull(WingVariant wing,Vec3 pivot,Quaternionf q,boolean propeller) {
        var result=new ArrayList<OrientedBox>();
        parked(result,wing,pivot,q,-1,propeller ? 0 : 1);
        return result;
    }

    // A round passes the camera, the skin of the nose or the wing root before it stops in the charge.
    private static final double PENETRATION=.65;

    static boolean reachesWarhead(List<OrientedBox> parts,OrientedBox.Part part,Vec3 contact,Vec3 direction) {
        if (part==POD || part==CAMERA) return true;
        if (direction.lengthSqr()<1e-12) return false;
        Vec3 end=contact.add(direction.normalize().scale(PENETRATION));
        for (var box:parts) if (box.part==POD && (box.contains(contact) || box.pick(contact,end)!=null)) return true;
        return false;
    }

    private static void parked(List<OrientedBox> result,WingVariant wing,Vec3 pivot,Quaternionf q,int layout,int broken) {
        double[] data=new double[STRIDE*MAX_PARTS];
        int n=NativeCore.airframe(wing.geometry(),layout,broken,0,0,0,0,Drone.SCALE,q.x,q.y,q.z,q.w,SOCKETS,data);
        Vec3 base=pivot.subtract(0,wing.pivot(),0);
        for (int i=0;i<n*STRIDE;i+=STRIDE)
            result.add(part(base,data,i));
    }

    public static Hit pick(Player player, float partial) {
        Vec3 start = player.getEyePosition(partial);
        Vec3 end = player.pick(player.blockInteractionRange(), partial, false).getLocation();
        Hit nearest = null;
        for (Drone drone : player.level().getEntitiesOfClass(Drone.class,new AABB(start,end).inflate(1.5))) {
            var hull = new Airframe(drone, partial);
            var hand = player.getMainHandItem();
            Hit hit = null;
            if (drone instanceof Mavic m && m.layout() >= 0 && (hand.isEmpty() || Drum.type(hand) != 0)) {
                hit = hull.pick(drone, start, end, true);
            }
            if (hit == null) hit = hull.pick(drone, start, end);
            if (hit == null && drone instanceof Swift swift && hand.getItem() instanceof Swift.Pod)
                hit = swift.pickMount(start, end);
            if (hit != null && (nearest == null || start.distanceToSqr(hit.point) < start.distanceToSqr(nearest.point))) nearest = hit;
        }
        return nearest;
    }

    private Hit pick(Drone drone, Vec3 start, Vec3 end, boolean sockets) {
        double[] fraction = new double[1];
        int index = NativeCore.pickAirframe(parts, boxes.size(), sockets,
                start.x, start.y, start.z, end.x, end.y, end.z, fraction);
        return index < 0 ? null : new Hit(drone, boxes.get(index), start.lerp(end, fraction[0]));
    }

    public Hit pick(Drone drone, Vec3 start, Vec3 end) {
        return pick(drone, start, end, false);
    }

    // Clip movement one world axis at a time like vanilla, using the individual parts for contact.
    Vec3 move(Drone drone, Vec3 delta) {
        if (delta.lengthSqr() == 0) return delta;
        var obstacles = new ArrayList<AABB>();
        AABB area = bounds.expandTowards(delta).inflate(1e-5);
        for (var shape : drone.level().getBlockCollisions(drone,area)) obstacles.addAll(shape.toAabbs());
        var border = drone.level().getWorldBorder();
        if (!border.isWithinBounds(area)) obstacles.addAll(border.getCollisionShape().toAabbs());
        if (obstacles.isEmpty()) return delta;
        double[] blocks = new double[Math.multiplyExact(6, obstacles.size())];
        int cursor = 0;
        for (var block : obstacles) {
            blocks[cursor++] = block.minX;
            blocks[cursor++] = block.minY;
            blocks[cursor++] = block.minZ;
            blocks[cursor++] = block.maxX;
            blocks[cursor++] = block.maxY;
            blocks[cursor++] = block.maxZ;
        }
        double[] travel = { delta.x, delta.y, delta.z };
        NativeCore.moveAirframe(parts, boxes.size(), blocks, travel);
        return new Vec3(travel[0], travel[1], travel[2]);
    }

    boolean hitsEntity(Drone drone, Vec3 travel) {
        return contactFraction(drone,travel,false)<1;
    }

    double contactFraction(Drone drone, Vec3 travel,boolean solidOnly) {
        if (travel.lengthSqr() < 1e-12) return 1;
        double first=1;
        for (var other : drone.level().getEntities(drone,bounds.expandTowards(travel).inflate(1e-6),
                e -> e.isAlive() && !e.isSpectator() && e.isPickable()
                        && (!solidOnly || e.canBeCollidedWith() || e instanceof net.minecraft.world.entity.LivingEntity)
                        && !(drone instanceof Hornet hornet && hornet.leaving(e)))) {
            var target=other.getBoundingBox();
            var parts=target instanceof ModelBounds model ? model.boxes :
                    other instanceof SkyRanger sky ? sky.armor().boxes() : null;
            // The native sweep permits separation per part. Comparing whole-model
            // centres here would miss a wing moving into a leg behind that centre.
            for (var box : boxes) {
                if (box.part == SOCKET) continue;
                if (parts==null) first=Math.min(first,box.contact(target,Vec3.ZERO,travel));
                else {
                    var swept=box.bounds.expandTowards(travel).inflate(1e-6);
                    for (var part:parts) if (part.part!=SOCKET && swept.intersects(part.bounds))
                        first=Math.min(first,OrientedBox.first(part,box,travel.reverse()));
                }
                if (first==0) return 0;
            }
        }
        return first;
    }
}
