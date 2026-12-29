package dev.kvn.client;

import net.minecraft.world.level.Level;
import dev.kvn.Drone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** Shared cable simulation without renderer dependencies. */
public class FiberLine {
    static final double STEP = 0.5;
    // Centre of the eight vertices on the rear ferrule in block/drone.obj,
    // in the same 32-unit coordinates as the rotor pivots.
    static final float PORT_Y=10.65f, PORT_Z=-40.755f;
    static final int LIMIT = NativeClient.FIBER_NODES;
    final double[] nodes = new double[LIMIT * 6], floors = new double[LIMIT];
    final boolean[] landed = new boolean[LIMIT];
    final Vec3 outlet;
    // The short tension solver follows the spool. Released fibre still has weight.
    final List<Released> laid = new ArrayList<>();
    final BitSet falling = new BitSet();
    // Indices stay stable as live nodes migrate into the released prefix.
    final BitSet supported = new BitSet();
    final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    int supportPhase;
    int count = 2;
    int split = -1;
    Vec3 payout;

    public FiberLine(Vec3 outlet) {
        this.outlet = payout = outlet;
        pin(0, outlet);
    }

    void pin(int index, Vec3 p) {
        int i = index * 6;
        nodes[i] = nodes[i + 3] = p.x;
        nodes[i + 1] = nodes[i + 4] = p.y;
        nodes[i + 2] = nodes[i + 5] = p.z;
    }

    Vec3 point(int index, float partial) {
        int i = index * 6;
        return new Vec3(Mth.lerp(partial, nodes[i + 3], nodes[i]),
                Mth.lerp(partial, nodes[i + 4], nodes[i + 1]), Mth.lerp(partial, nodes[i + 5], nodes[i + 2]));
    }

    static final class Released {
        Vec3 p;
        double previousY;
        boolean landed;

        Released(Vec3 p, double previousY, boolean landed) {
            this.p = p;
            this.previousY = previousY;
            this.landed = landed;
        }

        Vec3 at(float partial) {
            return p.y == previousY ? p : new Vec3(p.x, Mth.lerp(partial, previousY, p.y), p.z);
        }
    }

    double surface(Level level, double x, double y, double z) {
        // Wait for real collision data instead of dropping through a placeholder chunk.
        if (!level.getChunkSource().hasChunk(Mth.floor(x)>>4,Mth.floor(z)>>4)) return Double.NaN;
        pos.set(x, y, z);
        double floor = level.getMinBuildHeight();
        for (int dy = 0; dy <= 1; dy++, pos.move(Direction.DOWN)) {
            var shape = level.getBlockState(pos).getCollisionShape(level, pos);
            if (shape.isEmpty()) continue;
            double height = shape.max(Direction.Axis.Y, z - pos.getZ(), x - pos.getX());
            floor = Math.max(floor, pos.getY() + height + 0.012);
        }
        return floor;
    }

    // Continue the Verlet step from native/src/fiber.rs without pulling on settled runs.
    static double fall(double y, double previousY, double floor) {
        if (floor >= y) return floor;
        double velocity = Mth.clamp((y - previousY) * .955, -.45, .45);
        return Math.max(floor, y + velocity - .024);
    }

    // A paid-out section has fixed horizontal samples. If its support
    // disappears, allow slack but keep the neighbouring samples connected.
    double support(Level level, int i, double x, double y, double z) {
        double floor=surface(level,x,y,z);
        if (Double.isNaN(floor)) return y;
        int active=i-laid.size();
        supported.set(i,floor>=y-1e-5);
        if (floor>=y-1e-5) {
            if (active<0) laid.get(i).landed=true;
            else landed[active]=true;
            return floor;
        }
        if (!(active<0 ? laid.get(i).landed : landed[active])) return floor;
        int start = supported.previousSetBit(i-1);
        int end = supported.nextSetBit(i+1);
        if (split>=0) {
            if (i<=split && end>split) end=-1;
            if (i>split && start<=split) start=-1;
        }
        if (start >= 0 && end > i) {
            // One continuous arc between contacts, with a horizontal tangent
            // at the bottom of a level span. Keep actual terrain as a hard stop.
            double t = (double)(i-start)/(end-start);
            double chord = Mth.lerp(t,height(start),height(end));
            double sag = STEP * .55 * (end-start) * t * (1-t);
            return Math.max(floor,Math.min(y,chord-sag));
        }
        double left=i>0 && i!=split+1 ? height(i-1) : Double.NEGATIVE_INFINITY;
        double right=i+1<size() && i!=split ? height(i+1) : Double.NEGATIVE_INFINITY;
        return Math.max(floor,Math.min(y,Math.max(left,right)-STEP*.55));
    }

    double height(int i) {
        return i<laid.size() ? laid.get(i).p.y : nodes[(i-laid.size())*6+1];
    }

    void settle(Level level) {
        // Recheck resting runs once a second for removed supports or reloaded chunks.
        // Once the drone is gone, the plug can also fall if the modem is removed.
        int first = count == 0 ? 0 : 1;
        for (int start = supportPhase * 32; start < laid.size(); start += 20 * 32) {
            falling.set(Math.max(first, start), Math.min(start + 32, laid.size()));
        }
        supportPhase = (supportPhase + 1) % 20;
        for (int i = falling.nextSetBit(first); i >= 0; i = falling.nextSetBit(i + 1)) {
            Released node = laid.get(i);
            Vec3 p = node.p;
            double floor = support(level, i, p.x, p.y, p.z);
            double y = fall(p.y, node.previousY, floor);
            node.previousY = p.y;
            if (y != p.y) {
                node.p = new Vec3(p.x, y, p.z);
                if (node.landed) falling.set(Math.max(first,i-1),Math.min(laid.size(),i+2));
            }
            else if (y == floor) falling.clear(i);
        }
    }

    public void update(Level level, Vec3 tail) {
        // Interpolate a long tracking gap sparsely, retaining the modem and a full
        // resolution tip. Never replace the plug with an anchor in mid-air.
        Vec3 direction = tail.subtract(payout).normalize();
        double gap = payout.distanceTo(tail) - STEP * (LIMIT - 2);
        double spacing = Math.max(STEP, gap / LIMIT);
        while (payout.distanceToSqr(tail) > STEP * STEP) {
            if (count == LIMIT) {
                if (!laid.isEmpty()) falling.set(laid.size());
                laid.add(new Released(point(0, 1), nodes[4], landed[0]));
                count--;
                System.arraycopy(nodes, 6, nodes, 0, 6 * count);
                System.arraycopy(landed,1,landed,0,count);
            }
            double length = gap > STEP ? spacing : STEP;
            payout = payout.add(direction.scale(length));
            gap -= length;
            pin(count - 1, payout);
            landed[count-1]=false;
            count++;
        }
        pin(count - 1, tail);
        if (!laid.isEmpty()) {
            settle(level);
            // The native solver pins both ends. Its moving boundary must fall too.
            double y = nodes[1];
            nodes[1] = fall(y, nodes[4], support(level,laid.size(),nodes[0],y,nodes[2]));
            nodes[3] = nodes[0];
            nodes[4] = y;
            nodes[5] = nodes[2];
        }
        for (int i = 1; i < count - 1; i++) {
            int j = i * 6;
            floors[i] = support(level, laid.size()+i, nodes[j], nodes[j + 1], nodes[j + 2]);
        }
        NativeClient.fiber(nodes, floors, count, STEP);
        bodies(level);
    }

    static Vec3 local(Vec3 pivot, Quaternionf rotation, float x, float y, float z) {
        Vector3f v = rotation.transform(new Vector3f(x, y - 16, z)).mul(Drone.SCALE / 32);
        return pivot.add(v.x, v.y, v.z);
    }

    public static Vec3 port(Vec3 pivot,Quaternionf rotation) {
        return local(pivot,rotation,0,PORT_Y,PORT_Z);
    }

    int size() { return laid.size() + count; }
    private final java.util.Map<Integer,Vec3> offsets = new java.util.HashMap<>();
    private final java.util.Map<Integer,Vec3> oldOffsets = new java.util.HashMap<>();

    void bodies(Level world) {
        if (world.players().isEmpty() && offsets.isEmpty() && oldOffsets.isEmpty()) return;
        oldOffsets.clear();
        oldOffsets.putAll(offsets);
        offsets.replaceAll((i,v)->v.scale(.78));
        offsets.values().removeIf(v->v.lengthSqr()<1e-6);
        for (var player:world.players()) {
            if (!player.isAlive() || player.isSpectator()) continue;
            var body=player.getBoundingBox().inflate(.08,0,.08);
            for (int i=supported.nextClearBit(1);i<size()-1;i=supported.nextClearBit(i+1)) {
                Vec3 p=raw(i,1);
                if (!body.contains(p) || p.y<player.getY()+.08) continue;
                Vec3 prior=oldOffsets.getOrDefault(i,Vec3.ZERO);
                Vec3 axis=raw(i+1,1).subtract(raw(i-1,1));
                Vec3 normal=new Vec3(-axis.z,0,axis.x).normalize();
                if (normal.lengthSqr()<.5) normal=new Vec3(1,0,0);
                double side=p.subtract(player.position()).dot(normal);
                double sign=Math.copySign(1,prior.lengthSqr()>.001 ? prior.dot(normal) : side);
                double shift=sign*(player.getBbWidth()*.5+.09)-side;
                Vec3 move=normal.scale(Mth.clamp(shift,-.72,.72));
                for (int j=Math.max(1,i-2);j<=Math.min(size()-2,i+2);j++) {
                    if (supported.get(j)) continue;
                    var delta=move.scale(1-.32*Math.abs(i-j));
                    if (delta.lengthSqr()>offsets.getOrDefault(j,Vec3.ZERO).lengthSqr())
                        offsets.put(j,oldOffsets.getOrDefault(j,Vec3.ZERO).lerp(delta,.64));
                }
            }
        }
    }

    public Vec3 hit(Vec3 eye, Vec3 direction, double reach) {
        Vec3 best=null, a=sample(0,1);
        for (int i=1;i<size();i++) {
            Vec3 b=sample(i,1);
            if (Math.min(a.x,b.x)>eye.x+reach || Math.max(a.x,b.x)<eye.x-reach
                    || Math.min(a.z,b.z)>eye.z+reach || Math.max(a.z,b.z)<eye.z-reach) {
                a=b;
                continue;
            }
            Vec3 segment=b.subtract(a), offset=eye.subtract(a);
            double dot=segment.dot(direction);
            double t=Mth.clamp((offset.dot(segment)-offset.dot(direction)*dot)
                    /Math.max(1e-9,segment.lengthSqr()-dot*dot),0,1);
            Vec3 point=a.lerp(b,t);
            double distance=point.subtract(eye).dot(direction);
            if (distance>=0 && distance<=reach && point.distanceToSqr(eye.add(direction.scale(distance)))<.22*.22) {
                reach=distance;
                best=point;
            }
            a=b;
        }
        return best;
    }

    Vec3 sample(int index,float partial) {
        Vec3 p=raw(index,partial);
        if (offsets.isEmpty() && oldOffsets.isEmpty()) return p;
        return p.add(oldOffsets.getOrDefault(index,Vec3.ZERO).lerp(offsets.getOrDefault(index,Vec3.ZERO),partial));
    }

    Vec3 raw(int index, float partial) {
        return index < laid.size() ? laid.get(index).at(partial) : point(index - laid.size(), partial);
    }

}
