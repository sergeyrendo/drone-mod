package dev.kvn;

import com.google.gson.Gson;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Quaternionf;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static dev.kvn.OrientedBox.Part.*;

/** A snapshot of the collision geometry in Skyranger-35-Olive-V5.3. The server and
 * renderer share bind coordinates, joint angles and the suspension stroke. */
public final class SkyArmor {
    /** Tracked vehicles belonging to a single client or server entity lookup. */
    public interface TrackedVehicles {
        List<SkyRanger> kvn$vehicles();
    }

    private record Clip(float[] pivot, float[][] frames) {}
    private record Data(float[][] angles, double[][] boxes, Clip[] hatches, double[] scanner,
                        SkyContour.Profile[] contours) {}
    private record Local(int id, OrientedBox.Part part, Vec3 center, Vec3 half, float pitch,SkyContour.Profile profile) {}
    public record Hit(OrientedBox box, Vec3 point) {}
    public record Hatch(float slide, float degrees) {}
    public record Access(int lid, int seat, Vec3 point) {}

    public static int duration(int role) { return DATA.hatches[role-1].frames.length-1; }

    public static Hatch hatch(int role, float time) {
        float[] sample = new float[3];
        NativeCore.sample(HATCH_KEYS[role - 1], time, sample);
        return new Hatch(sample[0], sample[1]);
    }

    private static final Data DATA = load();
    private static final float[][] HATCH_KEYS = hatchKeys();
    private static final float[][] COVER_KEYS = coverKeys();
    private static final List<Local> MODEL = model();
    private static final Vec3 TURRET_PIVOT = new Vec3(0,35.38,18.32);
    private static final Vec3 BARREL_PIVOT = new Vec3(0,45.1,-1.28);
    private static final Vec3 COVER_PIVOT = new Vec3(0,53.93,11.27);
    static final Vec3 SCANNER = new Vec3(DATA.scanner[0],DATA.scanner[1],DATA.scanner[2]);

    private static Data load() {
        // Classpath data, independent of client resource packs and available on dedicated servers.
        var stream = SkyArmor.class.getResourceAsStream("/data/kvn/skyranger_35.json");
        if (stream == null) throw new IllegalStateException("Missing SkyRanger hitboxes");
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return new Gson().fromJson(reader, Data.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Local> model() {
        var model = new ArrayList<Local>();
        model.add(new Local(28,BODY,SkyHull.CENTER,SkyHull.HALF,0,null));
        for (var b : DATA.boxes) {
            int id = (int)b[0];
            var part = switch (id) {
                case 13,22 -> TRACK;
                case 24,35,39 -> HATCH;
                case 42 -> CAMERA;
                case 43,44,46,47,49 -> BARREL;
                case 33 -> TURRET;
                default -> BODY;
            };
            Vec3 center = new Vec3(b[1],b[2],b[3]);
            Vec3 half = new Vec3(b[4],b[5],b[6]).scale(1/32.0);
            var profile = java.util.Arrays.stream(DATA.contours).filter(c->c.id()==id).findFirst().orElse(null);
            model.add(new Local(id, part, center, half, (float)Math.toRadians(b[7]),profile));
        }
        return List.copyOf(model);
    }

    // Convert the model's tables to the same (time, X, Y, Z) curves used by AnimationTrack.
    private static float[][] hatchKeys() {
        float[][] keys = new float[DATA.hatches.length][];
        for (int i = 0; i < keys.length; i++) {
            var frames = DATA.hatches[i].frames;
            keys[i] = new float[4 * frames.length];
            for (int t = 0; t < frames.length; t++) {
                keys[i][4*t] = t;
                keys[i][4*t+1] = frames[t][0];
                keys[i][4*t+2] = frames[t][1];
            }
        }
        return keys;
    }

    private static float[][] coverKeys() {
        var angles = DATA.angles;
        int leaves = angles[0].length - 1;
        float[][] keys = new float[(leaves + 2) / 3][4 * angles.length];
        for (int i = 0; i < angles.length; i++) {
            for (int leaf = 0; leaf < leaves; leaf++) {
                float[] curve = keys[leaf / 3];
                curve[4*i] = angles[i][0];
                curve[4*i+1+leaf%3] = angles[i][leaf+1];
            }
        }
        return keys;
    }

    public static float coverAngle(float barrel, int leaf) {
        float[] sample = new float[3];
        NativeCore.sample(COVER_KEYS[leaf / 3], barrel, sample);
        return sample[leaf % 3];
    }

    private record Frame(Vec3 origin, Vec3 pivot, Quaternionf rotation) {
        Vec3 world(Vec3 p) {
            return origin.add(OrientedBox.rotate(rotation,p.subtract(pivot).scale(1/16.0)));
        }
        Frame joint(Vec3 p, Quaternionf local) {
            return new Frame(world(p),p,new Quaternionf(rotation).mul(local));
        }
    }

    private final List<OrientedBox> boxes = new ArrayList<>(MODEL.size());
    private final List<Seat> seats = new ArrayList<>(3);
    private final AABB bounds;

    public SkyArmor(SkyRanger sky, float partial) {
        this(sky,partial,sky.getPosition(partial),sky.orientation(partial));
    }

    SkyArmor(SkyRanger sky, float partial, Vec3 position, Quaternionf orientation) {
        this(sky,partial,position,orientation,sky.traverse(partial),sky.elevation(partial),
                (side,z) -> sky.beltLift(side,z,partial),
                sky.hatchTime(1,partial),sky.hatchTime(2,partial),sky.hatchTime(3,partial),sky.radarAngle(partial),sky.recoil(partial));
    }

    SkyArmor(SkyRanger sky,float traverse,float elevation) {
        this(sky,1,sky.position(),sky.orientation(1),traverse,elevation,
                (side,z) -> sky.beltLift(side,z,1),
                sky.hatchTime(1,1),sky.hatchTime(2,1),sky.hatchTime(3,1),sky.radarAngle(1),sky.recoil(1));
    }

    interface Belt { float lift(int side, float z); }

    SkyArmor(Vec3 position, Quaternionf orientation, float traverse, float elevation, Belt belt) {
        this(position,orientation,traverse,elevation,belt,0,0,0,0);
    }

    SkyArmor(Vec3 position, Quaternionf orientation, float traverse, float elevation, Belt belt,
             float driver, float gunner, float commander, float radar) {
        this(position,orientation,traverse,elevation,belt,driver,gunner,commander,radar,0);
    }

    // Fast compression followed by a damped return before the next round.
    static float stroke(float age) {
        if (age<=0 || age>=2) return 0;
        float t=age<0.55f ? age/0.55f : (2-age)/1.45f;
        return 3.2f*t*t*(3-2*t);
    }

    public static Vec3 recoilOffset(float elevation, float stroke) {
        return new Vec3(0,0,stroke).xRot(-elevation*Mth.DEG_TO_RAD);
    }

    SkyArmor(Vec3 position, Quaternionf orientation, float traverse, float elevation, Belt belt,
             float driver, float gunner, float commander, float radar, float stroke) {
        this(null,1,position,orientation,traverse,elevation,belt,driver,gunner,commander,radar,stroke);
    }

    private SkyArmor(SkyRanger vehicle,float partial,Vec3 position, Quaternionf orientation,
                     float traverse, float elevation, Belt belt, float driver, float gunner,
                     float commander, float radar, float stroke) {
        if (vehicle instanceof Pantsir truck) {
            bounds=PantsirArmor.build(boxes,position,orientation,traverse,elevation,radar,stroke,
                    truck.doorAngle(1,partial),truck.doorAngle(2,partial),truck.doorAngle(3,partial),
                    truck.doorAngle(4,partial),truck,partial);
            return;
        }
        var body = new Frame(position, Vec3.ZERO, orientation);
        var tower = body.joint(TURRET_PIVOT,new Quaternionf().rotationY(traverse*Mth.DEG_TO_RAD));
        var scanner = tower.joint(SCANNER,new Quaternionf().rotationY(radar*Mth.DEG_TO_RAD));
        float angle = elevation-4;
        var barrel = tower.joint(BARREL_PIVOT,new Quaternionf().rotationX(angle*Mth.DEG_TO_RAD));
        if (stroke>0) barrel=new Frame(tower.world(BARREL_PIVOT.add(recoilOffset(elevation,stroke))),
                BARREL_PIVOT,barrel.rotation);
        var cover = tower.joint(COVER_PIVOT,new Quaternionf().rotationX(coverAngle(angle,0)*Mth.DEG_TO_RAD));
        AABB total = null;
        for (Local local : MODEL) {
            int id = local.id;
            Frame frame = switch (local.part) {
                case TURRET -> tower;
                case CAMERA -> scanner;
                case HATCH -> id == 24 ? body : tower;
                case BARREL -> id == 44 ? cover : barrel;
                default -> body;
            };
            Vec3 p = local.center;
            float tilt = local.pitch;
            if (local.part == HATCH) {
                int role = hatchRole(id);
                float time = role == 1 ? driver : role == 2 ? gunner : commander;
                var key = hatch(role,time);
                var axis = DATA.hatches[role-1].pivot;
                var pivot = new Vec3(axis[0],axis[1],axis[2]);
                var turn = role == 1 ? new Quaternionf().rotationY(key.degrees*Mth.DEG_TO_RAD)
                        : new Quaternionf().rotationX(key.degrees*Mth.DEG_TO_RAD);
                if (time >= duration(role)) seats.add(new Seat(role,frame));
                frame = new Frame(frame.world(pivot.add(0,0,key.slide)),pivot,
                        new Quaternionf(frame.rotation).mul(turn));
            }
            var rotation = tilt == 0 ? frame.rotation : new Quaternionf(frame.rotation).rotateX(tilt);
            var box = id==28 ? new SkyHull(frame.world(p),rotation)
                    : local.part==TRACK ? new SkyTrack(id,frame.world(p),local.half,rotation,belt,p.y)
                    : local.profile==null ? new OrientedBox(local.part,id,frame.world(p),local.half,rotation)
                    : new SkyContour(local.part,local.profile,frame.world(p),local.half,rotation);
            boxes.add(box);
            total = total == null ? box.bounds : total.minmax(box.bounds);
        }
        bounds = total;
    }

    private static int hatchRole(int id) {
        return switch (id) { case 24 -> 1; case 39 -> 2; case 35 -> 3; default -> 0; };
    }

    // Only a ray entering from above through the open rim can reach a seat.
    private record Seat(int role, Frame frame) {
        private Vec3 local(Vec3 p) {
            return frame.pivot.add(new Vec3(frame.rotation.transformInverse(p.subtract(frame.origin).toVector3f())).scale(16));
        }

        Vec3 pick(Vec3 from, Vec3 to, Vec3 surface, double reach) {
            Vec3 a = local(from), b = local(to);
            boolean driver = role == 1;
            double x = driver ? 8.55 : role == 2 ? -11.72 : 11.72;
            double z = driver ? -20.4 : 20.33;
            double roof = driver ? 34.6 : 53.8;
            if (a.y < roof || b.y >= roof || local(surface).y > roof+1.2) return null;
            Vec3 rim = a.lerp(b,(a.y-roof)/(a.y-b.y));
            if (rim.distanceToSqr(a)>reach*reach*256) return null;
            if (Math.abs(rim.x-x) > 5.95 || Math.abs(rim.z-z) > (driver ? 5.1 : 5.95)) return null;
            double bottom = driver ? 11.9 : 26.55;
            double rear = driver ? -15.9 : 25;
            double front = driver ? -25.5 : 16.9;
            var pad = new AABB(x-4.25,bottom,front,x+4.25,bottom+3.15,rear);
            var back = new AABB(x-4.15,bottom,rear-2.55,x+4.15,bottom+15.1,rear);
            return back.clip(a,b).or(() -> pad.clip(a,b)).map(frame::world).orElse(null);
        }
    }

    public Access access(Vec3 from, Vec3 to, double reach) {
        Hit hit = pick(from,to);
        if (hit == null) return null;
        if (hit.box.index>=PantsirArmor.BASE) {
            if (from.distanceToSqr(hit.point)>reach*reach) return null;
            return PantsirArmor.access(hit);
        }
        int lid = hatchRole(hit.box.index);
        if (hit.box.part == BODY || hit.box.part == TURRET) {
            for (var seat : seats) {
                Vec3 p = seat.pick(from,to,hit.point,reach);
                if (p != null) return new Access(0,seat.role,p);
            }
        }
        return from.distanceToSqr(hit.point)<=reach*reach ? new Access(lid,0,hit.point) : null;
    }

    public List<OrientedBox> boxes() { return boxes; }
    AABB bounds() { return bounds; }
    Vec3 hullUp() { return OrientedBox.rotate(boxes.get(0).rotation,new Vec3(0,1,0)); }

    public Hit pick(Vec3 start, Vec3 end) {
        Hit closest = null;
        double distance = Double.POSITIVE_INFINITY;
        AABB segment = new AABB(start,end).inflate(1e-6);
        for (var box : boxes) {
            if (!segment.intersects(box.bounds)) continue;
            Vec3 p = box.pick(start,end);
            if (p != null && start.distanceToSqr(p) < distance) {
                closest = new Hit(box,p);
                distance = start.distanceToSqr(p);
            }
        }
        // The driver's roof opening is empty in the mesh. A click can reach
        // the cushion before hitting the floor, even at the limit of reach.
        for (var seat : seats) {
            if (seat.role!=SkyRanger.DRIVER) continue;
            Vec3 pad=seat.pick(start,end,closest==null ? end : closest.point,Double.POSITIVE_INFINITY);
            if (pad!=null && start.distanceToSqr(pad)<distance) return new Hit(boxes.get(0),pad);
        }
        return closest;
    }

    boolean overlaps(AABB obstacle) {
        for (var box : boxes) if (box.intersects(obstacle)) return true;
        return false;
    }

    boolean enters(AABB obstacle,SkyArmor before) {
        return entering(obstacle,before,false)!=null;
    }

    private static boolean onTower(OrientedBox b) {
        return b.part==BARREL || b.part==TURRET || b.part==CAMERA
                || b.part==HATCH && b.index!=24 && b.index<PantsirArmor.BASE;
    }

    AABB towerBounds() {
        AABB total=null;
        for (var b:boxes) if (onTower(b)) total=total==null?b.bounds:total.minmax(b.bounds);
        return total;
    }

    OrientedBox entering(AABB obstacle,SkyArmor before,boolean towerOnly) {
        for (int i=0;i<boxes.size();i++) {
            var box=boxes.get(i);
            if (towerOnly && !onTower(box)) continue;
            var old=before.boxes.get(i);
            if (box.intersects(obstacle)) {
                // Suspension or a turning attachment may already touch a block.
                // Allow separating or tangential motion along that surface.
                if (!old.intersects(obstacle)
                        || old.contact(obstacle,Vec3.ZERO,box.center.subtract(old.center))<1) return box;
            } else if (!towerOnly && box.part==BARREL && old.bounds.minmax(box.bounds).intersects(obstacle)) {
                // A thin post can fall entirely between the barrel's two poses
                // during a single tick of sideways motion.
                Vec3 step=box.center.subtract(old.center);
                if (step.lengthSqr()>0.01 && !old.intersects(obstacle)
                        && old.contact(obstacle,Vec3.ZERO,step)<1) return box;
            }
        }
        return null;
    }

    boolean hits(OrientedBox moving, Vec3 travel) {
        var path = moving.bounds.expandTowards(travel);
        for (var box : boxes) {
            if (box.bounds.intersects(path) && box.contact(moving,travel.reverse()) < 1) return true;
        }
        return false;
    }

    // Only the lower hull and belts transmit drive force. Compare both mesh
    // sweeps because the native narrow phase uses an OBB for its second body.
    double driveContact(SkyArmor other,Vec3 travel) {
        return driveContact(other,travel,null);
    }

    double driveContact(SkyArmor other,Vec3 travel,org.joml.Vector3d contact) {
        return driveContact(other,travel,contact,null);
    }

    double driveContact(SkyArmor other,Vec3 travel,org.joml.Vector3d contact,org.joml.Vector3d normal) {
        double limit=1;
        AABB patch=null;
        OrientedBox first=null,second=null;
        Vec3 reverse=travel.reverse();
        for (var a:boxes) {
            if (a.part!=BODY && a.part!=TRACK) continue;
            var path=a.bounds.expandTowards(travel);
            for (var b:other.boxes) {
                if ((b.part!=BODY && b.part!=TRACK) || !path.intersects(b.bounds)) continue;
                double time=a.contact(b,travel);
                if (time>limit || time>=1) continue;
                time=Math.max(time,b.contact(a,reverse));
                if (time>limit || time>=1) continue;
                if (contact!=null) {
                    if (first==null || time<limit-1e-6) {
                        first=a;
                        second=b;
                    }
                    var overlap=a.bounds.move(travel.scale(time)).intersect(b.bounds);
                    patch=patch==null || time<limit-1e-6 ? overlap : patch.minmax(overlap);
                }
                limit=time;
            }
        }
        if (patch!=null) {
            var p=patch.getCenter();
            contact.set(p.x,p.y,p.z);
            if (normal!=null) {
                var n=PantsirContacts.surfaceNormal(first,second,travel,limit);
                normal.set(n.x,n.y,n.z);
            }
        }
        return limit;
    }

    // Vanilla and projectile mods copy, inflate and translate their candidate
    // bounds before clipping. Inflation must not fill gaps between components.
    public static final class Target extends AABB {
        private final SkyArmor armor;
        private final Vec3 offset;

        Target(SkyArmor armor) { this(armor,armor.bounds,Vec3.ZERO); }

        private Target(SkyArmor armor, AABB box, Vec3 offset) {
            super(box.minX,box.minY,box.minZ,box.maxX,box.maxY,box.maxZ);
            this.armor = armor;
            this.offset = offset;
        }

        @Override public AABB inflate(double x,double y,double z) {
            return new Target(armor,super.inflate(x,y,z),offset);
        }

        @Override public AABB expandTowards(double x,double y,double z) {
            return new Target(armor,super.expandTowards(x,y,z),offset);
        }

        @Override public AABB move(double x,double y,double z) {
            return new Target(armor,super.move(x,y,z),offset.add(x,y,z));
        }

        // EntitySection tests this before EntityGetter turns a candidate into a
        // VoxelShape. Server movement validation and noCollision also use the
        // mere presence of that shape, without calling Collision.collide().
        @Override public boolean intersects(AABB query) {
            if (!super.intersects(query)) return false;
            return armor.overlaps(offset==Vec3.ZERO ? query : query.move(offset.reverse()));
        }

        @Override public boolean contains(double x,double y,double z) {
            if (!super.contains(x,y,z)) return false;
            Vec3 point = new Vec3(x,y,z).subtract(offset);
            for (var box : armor.boxes) {
                if (box.bounds.contains(point) && box.contains(point)) return true;
            }
            return false;
        }

        @Override public Optional<Vec3> clip(Vec3 from,Vec3 to) {
            Hit hit = armor.pick(from.subtract(offset),to.subtract(offset));
            return hit == null ? Optional.empty() : Optional.of(hit.point.add(offset));
        }

        public VoxelShape shape() { return new Collision(this); }
    }

    // Preserve vanilla's axis ordering, step handling and sliding while testing
    // each attempted player movement against the actual oriented surfaces.
    private static final class Collision extends ArrayVoxelShape {
        private final Target target;

        Collision(Target target) {
            this(target,stepLevels(target));
        }

        // Entity.collectCandidateStepUpHeights only tries the shape's Y coordinates.
        // Give it one model pixel per trial so a player can follow a sloped plate,
        // vent or rim. The sweep below still checks the actual geometry at each trial.
        private static double[] stepLevels(Target target) {
            int count=Mth.ceil(target.getYsize()*16);
            double[] levels=new double[count+1];
            for (int i=0;i<count;i++) levels[i]=target.minY+i/16.0;
            levels[count]=target.maxY;
            return levels;
        }

        private Collision(Target target,double[] levels) {
            super(BitSetDiscreteVoxelShape.withFilledBounds(1,levels.length-1,1,0,0,0,1,levels.length-1,1),
                    new double[]{target.minX,target.maxX}, levels, new double[]{target.minZ,target.maxZ});
            this.target = target;
        }

        @Override public double collide(Direction.Axis axis, AABB mover, double delta) {
            Vec3 travel = Vec3.ZERO.with(axis,delta);
            AABB path = mover.move(target.offset.reverse()).expandTowards(travel).inflate(1e-6);
            Vec3 reverse = travel.reverse();
            double fraction = 1;
            for (var box : target.armor.boxes) {
                if (!box.bounds.intersects(path)) continue;
                fraction = Math.min(fraction,box.contact(mover,target.offset,reverse));
                if (fraction == 0) break;
            }
            return delta*fraction;
        }
    }
}
