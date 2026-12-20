package dev.kvn;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static dev.kvn.OrientedBox.Part.*;

/** All measurements below use the original Blockbench coordinates. */
public final class Airframe {
    public record Rotor(float x, float y, float z, int sign, float rest) {}
    public static final List<Rotor> MAVIC_ROTORS = List.of(
            new Rotor(-14.02f, 6.51f, 12.793f, 1, 32),
            new Rotor(14.02f, 6.51f, 12.793f, -1, -32),
            new Rotor(-12.88f, 3.95f, -14.15f, -1, -47),
            new Rotor(12.88f, 3.95f, -14.15f, 1, 47));
    private static final List<Rotor> KVN_ROTORS = List.of(
            new Rotor(-29.4f,29.8f,-28.05f,1,-176.2f),
            new Rotor(-29.4f,29.8f,28.05f,-1,141.2f),
            new Rotor(29.4f,29.8f,-28.05f,-1,133.2f),
            new Rotor(29.4f,29.8f,28.05f,1,94.8f));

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
        return (drone instanceof Mavic ? MAVIC_ROTORS : KVN_ROTORS).get(index);
    }
    private final List<OrientedBox> boxes = new ArrayList<>();
    private final Vec3 pivot;
    private final Quaternionf attitude;
    private final double unit, originY;
    private AABB bounds;

    public Airframe(Drone drone, float partial) {
        boolean client = drone.level().isClientSide;
        Vec3 base = client ? drone.getPosition(partial) : drone.position();
        float spin = drone.rotorAngle(partial);
        if (drone instanceof Hornet) {
            unit = 1.0 / 16;
            originY = 6.02;
            pivot = base.add(0, Hornet.PIVOT, 0);
            attitude = drone.orientation(partial);
            hornet(drone, spin);
        } else if (drone instanceof Mavic m) {
            unit = 1.0 / 40;
            originY = 4.9;
            pivot = base.add(0, originY * unit + m.bodyOffset(), 0);
            attitude = MavicCamera.body(m, client ? m.getViewYRot(partial) : m.getYRot(), partial);
            mavic(m, spin);
        } else {
            unit = Drone.SCALE / 32.0;
            originY = 16;
            pivot = base.add(0, originY * unit, 0);
            attitude = drone.orientation(partial);
            kvn(drone, spin);
        }
    }

    // Same 180-degree Y rotation as hornet.mjs. Split the taper so the tail and
    // wing tips don't acquire a fuselage-sized collision volume.
    private void hornet(Drone drone, float spin) {
        box(BODY,0,0,6,1, 3.95,3.75,18);
        box(BODY,1,0,6,13, 3.35,3.1,6);
        box(POD,0,0,6.12,18, 2.45,2.25,4.6);
        box(CAMERA,0,0,6.43,21.42, 1.8,1.52,2.36);
        box(BODY,2,0,6,-11.5, 2.8,2.6,7);
        box(BODY,3,0,6,-17, 1.65,1.55,4.3);
        box(RACK,0,0,8.66,0.46, 6.34,1.55,8.41);
        for (int i=0; i<2; i++) {
            int side = i == 0 ? -1 : 1;
            box(ARM,i,side*11.25,7.35,0.48, 19.5,1.02,4.04);
            box(ARM,i,side*22.4,7.35,0.48, 2.95,0.69,3.14);
        }
        box(ARM,2,0,5.75,-17.38, 15.96,0.53,2.95);
        oriented(BODY,4,0,9,-18, 0.72,5.05,2.8, new Quaternionf().rotationX(-0.4f));
        box(MOTOR,0,0,6.02,-19.95, 1.46,1.38,1.68);
        if (!drone.brokenRotor(0)) oriented(BLADE,0,0,6.02,-20.45,
                7.24,0.57,0.2,new Quaternionf().rotationZ(spin + 0.3927f));
    }

    private void mavic(Mavic drone, float spin) {
        box(BODY, 0, 0,5,-1, 7.6,6,16);
        box(CAMERA, 0, 0,3.9,9, 4,4,4);
        for (int i = 0; i < MAVIC_ROTORS.size(); i++) {
            Rotor rotor = MAVIC_ROTORS.get(i);
            int side = rotor.x > 0 ? 1 : -1;
            arm(3.2 * side, rotor.z > 0 ? 6 : -6, rotor, 1.85, 2.45);
            box(LEG,0,rotor.x, (rotor.y-1)/2,rotor.z, 1.7,rotor.y-1,1.9);
            rotor(drone,i,spin,2,10.8,1.95,0.84);
        }
        if (drone.layout() < 0) return;
        // The promo mesh is shifted up 6.93 model units relative to the standard frame.
        box(RACK,0,0,7.54-6.93,0,3.7,1.9,1.3);
        for (int i=0; i<Drum.SIZE; i++) {
            double x = Drum.x(i), y = Drum.y(i)-6.93;
            box(SOCKET,i,x,y,0.43,2.38,2.38,0.92);
            int type = Drum.slotType(drone.layout(),i);
            if (type != 0) box(POD,i,x,y,0.43,2.1,2.1,type == 2 ? 7 : type == 3 ? 4.6 : 6.3);
        }
        for (int i=0; i<12; i++) {
            double a = i * Math.PI / 6;
            oriented(RACK,i,3.93*Math.sin(a),3.12-6.93+3.93*Math.cos(a),0, 2.2,0.62,1.25,
                    new Quaternionf().rotateZ((float)-a));
        }
    }

    private void kvn(Drone drone, float spin) {
        box(BODY,0,0,21,0,17,4,51);
        box(BODY,1,0,28,-4,17.4,12,24);
        box(BODY,2,0,10.6,-12,18.3,18.4,42);
        box(POD,0,0,11.3,28,12.6,12.6,38);
        box(POD,1,6.6,15.1,50,1,1,16);
        for (int side : new int[]{-1,1}) {
            box(ARM,0,29.4*side,21.8,0,3,1.5,57);
            box(ARM,1,0,21.8,28.05*side,59,1.5,3);
        }
        for (int i = 0; i < KVN_ROTORS.size(); i++) {
            Rotor rotor = KVN_ROTORS.get(i);
            double sx = Math.signum(rotor.x), sz = Math.signum(rotor.z);
            arm(4*sx,4*sz,rotor,4.2,2);
            box(LEG,0,19*sx,10.5,16*sz,4.8,21,2.4);
            rotor(drone,i,spin,3,16.3,3.7,1.2);
        }
    }

    private void arm(double x, double z, Rotor rotor, double width, double height) {
        double dx = rotor.x-x, dz = rotor.z-z;
        boolean small = rotor.y < 10;
        oriented(ARM,0,(x+rotor.x)/2, small ? (z > 0 ? 5.25 : 2.9) : 21.7,
                (z+rotor.z)/2,width,height,Math.hypot(dx,dz),new Quaternionf().rotationY((float)Math.atan2(dx,dz)));
    }

    private void rotor(Drone drone, int index, float spin, int blades, double length, double width, double thickness) {
        Rotor r = rotor(drone, index);
        double height = blades == 2 ? 2.5 : 8;
        box(MOTOR,index,r.x,r.y-height/2,r.z,height*0.9,height+0.7,height*0.9);
        if (drone.brokenRotor(index)) return;
        for (int i=0;i<blades;i++) {
            float angle = r.rest*Mth.DEG_TO_RAD + r.sign*spin + i*Mth.TWO_PI/blades;
            oriented(BLADE,index,r.x+Math.sin(angle)*length/2,r.y,r.z+Math.cos(angle)*length/2,
                    width,thickness,length,new Quaternionf().rotationY(angle));
        }
    }

    private void box(OrientedBox.Part part, int index, double x,double y,double z, double w,double h,double d) {
        oriented(part,index,x,y,z,w,h,d,null);
    }

    private void oriented(OrientedBox.Part part, int index, double x,double y,double z,
                          double w,double h,double d, Quaternionf local) {
        Vec3 c = pivot.add(OrientedBox.rotate(attitude,new Vec3(x,y-originY,z).scale(unit)));
        var box = new OrientedBox(part,index,c,new Vec3(w,h,d).scale(unit/2),
                local == null ? attitude : new Quaternionf(attitude).mul(local));
        boxes.add(box);
        bounds = bounds == null ? box.bounds : bounds.minmax(box.bounds);
    }

    public List<OrientedBox> boxes() { return boxes; }
    public AABB bounds() { return bounds; }

    public static Hit pick(Player player, float partial) {
        Vec3 start = player.getEyePosition(partial);
        Vec3 end = player.pick(player.getBlockReach(), partial, false).getLocation();
        Hit nearest = null;
        for (Drone drone : player.level().getEntitiesOfClass(Drone.class,new AABB(start,end).inflate(1.5))) {
            var hull = new Airframe(drone, partial);
            var hand = player.getMainHandItem();
            Hit hit = null;
            if (drone instanceof Mavic m && m.layout() >= 0 && (hand.isEmpty() || Drum.type(hand) != 0)) {
                hit = hull.socket(drone,start,end);
            }
            if (hit == null) hit = hull.pick(drone, start, end);
            if (hit != null && (nearest == null || start.distanceToSqr(hit.point) < start.distanceToSqr(nearest.point))) nearest = hit;
        }
        return nearest;
    }

    // At a steep viewing angle the frame and adjacent loaded meshes overlap the tiny
    // ports. Only while servicing, prefer the port closest to the sight line. The
    // ray has already been stopped at the first world block.
    private Hit socket(Drone drone, Vec3 start, Vec3 end) {
        Vec3 direction = end.subtract(start).normalize();
        Hit best = null;
        double closest = Double.POSITIVE_INFINITY;
        for (var box : boxes) {
            if (box.part != SOCKET) continue;
            var point = box.pick(start,end);
            if (point == null) continue;
            double distance = box.center.subtract(start).cross(direction).lengthSqr();
            if (distance < closest) {
                best = new Hit(drone,box,point);
                closest = distance;
            }
        }
        return best;
    }

    public Hit pick(Drone drone, Vec3 start, Vec3 end) {
        Hit result = null;
        for (var box : boxes) {
            if (box.part == SOCKET) continue; // interaction volume, not solid material
            Vec3 point = box.pick(start, end);
            if (point != null && (result == null || start.distanceToSqr(point) < start.distanceToSqr(result.point))) {
                result = new Hit(drone,box,point);
            }
        }
        return result;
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
        Vec3 travel = clip(obstacles,Vec3.ZERO,new Vec3(0,delta.y,0));
        travel = clip(obstacles,travel,new Vec3(delta.x,0,0));
        return clip(obstacles,travel,new Vec3(0,0,delta.z));
    }

    private Vec3 clip(List<AABB> obstacles, Vec3 offset, Vec3 step) {
        if (step.lengthSqr() == 0) return offset;
        double fraction = 1;
        for (var block : obstacles) for (var box : boxes) {
            if (box.part == SOCKET) continue;
            fraction = Math.min(fraction,box.contact(block,offset,step));
            if (fraction == 0) return offset;
        }
        return offset.add(step.scale(fraction));
    }

    boolean hitsEntity(Drone drone, Vec3 travel) {
        if (travel.lengthSqr() < 1e-12) return false;
        for (var other : drone.level().getEntities(drone,bounds.expandTowards(travel),
                e -> e.isAlive() && !e.isSpectator() && e.isPickable()
                        && !(drone instanceof Hornet hornet && hornet.leaving(e)))) {
            for (var box : boxes) {
                if (box.part == SOCKET) continue;
                if (other instanceof SkyRanger sky ? sky.armor().hits(box,travel)
                        : box.contact(other.getBoundingBox(),Vec3.ZERO,travel) < 1) return true;
            }
        }
        return false;
    }
}
