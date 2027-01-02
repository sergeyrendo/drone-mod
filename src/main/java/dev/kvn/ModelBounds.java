package dev.kvn;

import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import java.util.Optional;

import static dev.kvn.OrientedBox.Part.SOCKET;

/** A broad envelope for section lookups and an exact set of parts for rays and movement. */
public final class ModelBounds extends AABB {
    final List<OrientedBox> boxes;
    private final Vec3 offset;
    // TaCZ shifts the target five ticks back along its path before clipping a bullet.
    // Drone.hurt then looks for the same bullet on the actual hull. Keep the rays of an
    // aircraft on that hull, or no shot can ever hit one that is moving.
    private final boolean aircraft;

    ModelBounds(List<OrientedBox> boxes) { this(boxes,false); }

    ModelBounds(List<OrientedBox> boxes,boolean aircraft) {
        this(boxes,envelope(boxes),Vec3.ZERO,aircraft);
    }

    private static AABB envelope(List<OrientedBox> boxes) {
        AABB total=boxes.getFirst().bounds;
        for (int i=1;i<boxes.size();i++) total=total.minmax(boxes.get(i).bounds);
        return total;
    }

    private ModelBounds(List<OrientedBox> boxes,AABB bounds,Vec3 offset,boolean aircraft) {
        super(bounds.minX,bounds.minY,bounds.minZ,bounds.maxX,bounds.maxY,bounds.maxZ);
        this.boxes=boxes;
        this.offset=offset;
        this.aircraft=aircraft;
    }

    @Override public AABB inflate(double x,double y,double z) {
        return new ModelBounds(boxes,super.inflate(x,y,z),offset,aircraft);
    }
    @Override public AABB expandTowards(double x,double y,double z) {
        return new ModelBounds(boxes,super.expandTowards(x,y,z),offset,aircraft);
    }
    @Override public AABB move(double x,double y,double z) {
        return new ModelBounds(boxes,super.move(x,y,z),offset.add(x,y,z),aircraft);
    }
    @Override public boolean contains(double x,double y,double z) {
        if (!super.contains(x,y,z)) return false;
        Vec3 p=new Vec3(x,y,z).subtract(offset);
        for (var box:boxes) if (box.part!=SOCKET && box.bounds.contains(p) && box.contains(p)) return true;
        return false;
    }
    @Override public boolean intersects(AABB query) {
        if (!super.intersects(query)) return false;
        if (query instanceof ModelBounds other) {
            return overlaps(other.boxes,other.offset.subtract(offset));
        }
        var area=offset==Vec3.ZERO ? query : query.move(offset.reverse());
        for (var box:boxes) if (box.part!=SOCKET && box.intersects(area)) return true;
        return false;
    }
    private boolean overlaps(List<OrientedBox> parts,Vec3 shift) {
        for (var other:parts) {
            if (other.part==SOCKET) continue;
            var at=other.bounds.move(shift);
            for (var box:boxes) {
                if (box.part==SOCKET || !box.bounds.intersects(at)) continue;
                Vec3 gap=box.center.subtract(other.center).subtract(shift);
                if (other.sweep(box,gap,Vec3.ZERO,0,0,0)==0
                        && (!(box instanceof Taper) || box.sweep(other,gap.reverse(),Vec3.ZERO,0,0,0)==0)) return true;
            }
        }
        return false;
    }

    /** Check the solid parts, not e.g. the gap between launcher feet. */
    boolean fits(Entity owner) {
        var level=owner.level();
        if (minY<level.getMinBuildHeight() || maxY>level.getMaxBuildHeight()
                || !level.getWorldBorder().isWithinBounds(this)) return false;
        var area=new AABB(minX,minY,minZ,maxX,maxY,maxZ).deflate(1e-6);
        for (var shape:level.getBlockCollisions(owner,area))
            for (var block:shape.toAabbs()) if (intersects(block.deflate(1e-6))) return false;
        for (var entity:level.getEntities(owner,area,e -> !e.isSpectator() && e.canBeCollidedWith())) {
            if (entity instanceof SkyRanger sky) {
                if (overlaps(sky.armor().boxes(),offset.reverse())) return false;
            } else if (intersects(entity.getBoundingBox())) return false;
        }
        return true;
    }
    record Contact(Vec3 point, OrientedBox.Part part) {}

    Contact firstContact(Vec3 from,Vec3 to) {
        var offset=aircraft ? Vec3.ZERO : this.offset;
        Vec3 start=from.subtract(offset),end=to.subtract(offset),best=null;
        OrientedBox.Part part=null;
        var path=new AABB(start,end).inflate(1e-6);
        for (var box:boxes) {
            if (box.part==SOCKET || !box.bounds.intersects(path)) continue;
            Vec3 point=box.pick(start,end);
            if (point!=null && (best==null || point.distanceToSqr(start)<best.distanceToSqr(start))) {
                best=point;
                part=box.part;
            }
        }
        return best==null ? null : new Contact(best.add(offset),part);
    }

    @Override public Optional<Vec3> clip(Vec3 from,Vec3 to) {
        var contact=firstContact(from,to);
        return contact==null ? Optional.empty() : Optional.of(contact.point());
    }
    public VoxelShape shape() { return new Collision(this,boxes,offset); }

    // Preserve vanilla's axis ordering, step handling and sliding while testing
    // each attempted player movement against the actual oriented surfaces.
    static final class Collision extends ArrayVoxelShape {
        private final List<OrientedBox> boxes;
        private final Vec3 offset;

        Collision(AABB target,List<OrientedBox> boxes,Vec3 offset) {
            this(target,stepLevels(target),boxes,offset);
        }

        // Entity.collectCandidateStepUpHeights only tries the shape's Y coordinates.
        // Give it one model pixel per trial so a player can follow a sloped plate,
        // vent or rim. The sweep below still checks the actual geometry at each trial.
        private static double[] stepLevels(AABB target) {
            int count=Mth.clamp(Mth.ceil(target.getYsize()*16),1,256);
            double[] levels=new double[count+1];
            for (int i=0;i<count;i++) levels[i]=target.minY+i/16.0;
            levels[count]=target.maxY;
            return levels;
        }

        private Collision(AABB target,double[] levels,List<OrientedBox> boxes,Vec3 offset) {
            super(BitSetDiscreteVoxelShape.withFilledBounds(1,levels.length-1,1,0,0,0,1,levels.length-1,1),
                    new double[]{target.minX,target.maxX}, levels, new double[]{target.minZ,target.maxZ});
            this.boxes=boxes;
            this.offset=offset;
        }

        @Override public double collide(Direction.Axis axis, AABB mover, double delta) {
            Vec3 travel = Vec3.ZERO.with(axis,delta);
            AABB path = mover.move(offset.reverse()).expandTowards(travel).inflate(1e-6);
            Vec3 reverse = travel.reverse();
            double fraction = 1;
            for (var box : boxes) {
                if (box.part==OrientedBox.Part.SOCKET || !box.bounds.intersects(path)) continue;
                fraction = Math.min(fraction,box.contact(mover,offset,reverse));
                if (fraction == 0) break;
            }
            return delta*fraction;
        }
    }
}
