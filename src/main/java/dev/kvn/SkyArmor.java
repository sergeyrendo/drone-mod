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

/** A snapshot of the hidden HB meshes in Skyranger-35-Olive-V5.3. The server and
 * renderer share bind coordinates, joint angles and the suspension stroke. */
public final class SkyArmor {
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
        this(position,orientation,sky.traverse(partial),sky.elevation(partial),
                (side,z) -> sky.beltLift(side,z,partial),
                sky.hatchTime(1,partial),sky.hatchTime(2,partial),sky.hatchTime(3,partial),sky.radarAngle(partial));
    }

    SkyArmor(SkyRanger sky,float traverse,float elevation) {
        this(sky.position(),sky.orientation(1),traverse,elevation,
                (side,z) -> sky.beltLift(side,z,1),
                sky.hatchTime(1,1),sky.hatchTime(2,1),sky.hatchTime(3,1),sky.radarAngle(1));
    }

    interface Belt { float lift(int side, float z); }

    SkyArmor(Vec3 position, Quaternionf orientation, float traverse, float elevation, Belt belt) {
        this(position,orientation,traverse,elevation,belt,0,0,0,0);
    }

    SkyArmor(Vec3 position, Quaternionf orientation, float traverse, float elevation, Belt belt,
             float driver, float gunner, float commander, float radar) {
        var body = new Frame(position, Vec3.ZERO, orientation);
        var tower = body.joint(TURRET_PIVOT,new Quaternionf().rotationY(traverse*Mth.DEG_TO_RAD));
        var scanner = tower.joint(SCANNER,new Quaternionf().rotationY(radar*Mth.DEG_TO_RAD));
        float angle = elevation-4;
        var barrel = tower.joint(BARREL_PIVOT,new Quaternionf().rotationX(angle*Mth.DEG_TO_RAD));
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
            if (local.part == TRACK) {
                int side = id == 13 ? 0 : 1;
                // One long box follows the seven wheels. The two ramps join
                // its ends to the fixed drive and return wheels.
                float front = belt.lift(side,-37.2f), rear = belt.lift(side,37.2f);
                if (p.z == 0) {
                    double mean = 0;
                    for (int i=-3; i<=3; i++) mean += belt.lift(side,i*12.4f)/7;
                    p = p.add(0,mean,0);
                    tilt = (float)Math.atan2(front-rear,74.4);
                } else {
                    float lift = p.z < 0 ? front : rear;
                    p = p.add(0,lift*0.5,0);
                    tilt = (float)(-Math.signum(p.z)*Math.atan2(6.82-lift,18.92));
                }
            }
            var rotation = tilt == 0 ? frame.rotation : new Quaternionf(frame.rotation).rotateX(tilt);
            var box = local.profile==null ? new OrientedBox(local.part,id,frame.world(p),local.half,rotation)
                    : new SkyContour(local.part,local.profile,frame.world(p),local.half,rotation);
            boxes.add(box);
            total = total == null ? box.bounds : total.minmax(box.bounds);
        }
        bounds = total;
    }

    private static int hatchRole(int id) {
        return switch (id) { case 24 -> 1; case 39 -> 2; case 35 -> 3; default -> 0; };
    }

    // The compact exterior OBB spans the roof cutout. Only a ray entering
    // from above through the open rim can continue to the cushion or backrest.
    private record Seat(int role, Frame frame) {
        private Vec3 local(Vec3 p) {
            return frame.pivot.add(new Vec3(frame.rotation.transformInverse(p.subtract(frame.origin).toVector3f())).scale(16));
        }

        Vec3 pick(Vec3 from, Vec3 to, Vec3 surface) {
            Vec3 a = local(from), b = local(to);
            boolean driver = role == 1;
            double x = driver ? 8.55 : role == 2 ? -11.72 : 11.72;
            double z = driver ? -20.4 : 20.33;
            double roof = driver ? 34.6 : 53.8;
            if (a.y < roof || b.y >= roof || local(surface).y > roof+1.2) return null;
            Vec3 rim = a.lerp(b,(a.y-roof)/(a.y-b.y));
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
        if (hit == null || from.distanceToSqr(hit.point) > reach*reach) return null;
        int lid = hatchRole(hit.box.index);
        if (lid != 0) return new Access(lid,0,hit.point);
        if (hit.box.part == BODY || hit.box.part == TURRET) {
            for (var seat : seats) {
                Vec3 p = seat.pick(from,to,hit.point);
                if (p != null) return new Access(0,seat.role,p);
            }
        }
        return new Access(0,0,hit.point);
    }

    public List<OrientedBox> boxes() { return boxes; }
    AABB bounds() { return bounds; }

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
        return b.part==BARREL || b.part==TURRET || b.part==CAMERA || b.part==HATCH && b.index!=24;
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
            super(BitSetDiscreteVoxelShape.withFilledBounds(1,1,1,0,0,0,1,1,1),
                    new double[]{target.minX,target.maxX}, new double[]{target.minY,target.maxY},
                    new double[]{target.minZ,target.maxZ});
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
