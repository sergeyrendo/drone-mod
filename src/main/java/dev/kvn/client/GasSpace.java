package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

/** Local limits of a parcel of gas. Moving centres slide along the surface.
 * Their cross sections must stop at the same wall even when seen edge-on. */
public final class GasSpace {
    private static final int REACH=10;
    // Walls rarely change while a cloud drifts past them. Block updates drop
    // the affected rays at once. The short life covers doors of other mods,
    // pistons and chunk borders, which can change without a block update.
    private static final int LIFE=20, BURST=24;
    private record Room(AABB box,List<AABB> parts,long expires) {}
    private static final Long2ObjectOpenHashMap<Room> cache=new Long2ObjectOpenHashMap<>();
    private static ClientLevel owner;
    private static long tick=Long.MIN_VALUE;
    private static int changes, revision;
    private static final Direction[] faces=Direction.values();
    private static final AABB FREE=new AABB(-4e7,-4e7,-4e7,4e7,4e7,4e7);
    private static final AABB SEALED=new AABB(0,0,0,0,0,0);

    static void clear() { cache.clear(); owner=null; tick=Long.MIN_VALUE; revision++; }

    private static void advance(ClientLevel world) {
        long now=world.getGameTime();
        if (owner!=world || now<tick) cache.clear();
        else if (now==tick) return;
        else if (now/LIFE!=tick/LIFE) cache.values().removeIf(room->room.expires<=now);
        owner=world;
        tick=now;
        changes=0;
    }

    /** A wall can only be reached along its own axis, or along the axis of
     * a neighbour that it narrows. Explosions clear the whole cache instead. */
    public static void changed(BlockPos pos) {
        revision++;
        if (cache.isEmpty()) return;
        if (++changes>BURST) {
            cache.clear();
            return;
        }
        for (int near=-1;near<faces.length;near++) {
            int x=pos.getX(),y=pos.getY(),z=pos.getZ();
            if (near>=0) {
                x+=faces[near].getStepX();
                y+=faces[near].getStepY();
                z+=faces[near].getStepZ();
            }
            for (var side:faces) for (int i=0;i<=REACH;i++)
                cache.remove(BlockPos.asLong(x+i*side.getStepX(),y+i*side.getStepY(),z+i*side.getStepZ()));
        }
    }

    static AABB limits(ClientLevel world,Vec3 centre) {
        advance(world);
        BlockPos block=BlockPos.containing(centre);
        var room=cache.get(block.asLong());
        if (room==null || room.expires<=tick) {
            if (!VoxyView.loaded(world,centre.x,centre.z)) return FREE;
            room=scan(world,block);
            cache.put(block.asLong(),room);
        }
        if (room.parts==null) return room.box;
        // Inside a slab or door cell the available side depends on the exact
        // position. Only this part is repeated for every point in the block.
        double x0=room.box.minX,y0=room.box.minY,z0=room.box.minZ,x1=room.box.maxX,y1=room.box.maxY,z1=room.box.maxZ;
        for (var part:room.parts) {
            if (part.contains(centre)) return SEALED;
            if (centre.x<part.minX) x1=Math.min(x1,part.minX);
            else if (centre.x>=part.maxX) x0=Math.max(x0,part.maxX);
            else if (centre.y<part.minY) y1=Math.min(y1,part.minY);
            else if (centre.y>=part.maxY) y0=Math.max(y0,part.maxY);
            else if (centre.z<part.minZ) z1=Math.min(z1,part.minZ);
            else z0=Math.max(z0,part.maxZ);
        }
        return new AABB(x0,y0,z0,x1,y1,z1);
    }

    private static Room scan(ClientLevel world,BlockPos block) {
        // Spread the renewals of a large cloud over several ticks.
        long expires=tick+LIFE-(block.hashCode()&7);
        var cursor=block.mutable();
        if (solid(world,cursor)) return new Room(SEALED,null,expires);
        var own=world.getBlockState(block).getCollisionShape(world,block);
        double x0=FREE.minX,y0=FREE.minY,z0=FREE.minZ,x1=FREE.maxX,y1=FREE.maxY,z1=FREE.maxZ;
        for (var side:faces) {
            cursor.set(block);
            for (int i=1;i<=REACH;i++) {
                cursor.move(side);
                if (!VoxyView.loaded(world,cursor.getX(),cursor.getZ())) break;
                var shape=world.getBlockState(cursor).getCollisionShape(world,cursor);
                var axis=side.getAxis();
                boolean barrier=spans(shape,axis);
                if (!barrier && !neck(world,cursor,axis)) continue;
                double low=barrier ? shape.min(axis) : 0, high=barrier ? shape.max(axis) : 1;
                switch (side) {
                    case EAST -> x1=Math.min(x1,cursor.getX()+low);
                    case WEST -> x0=Math.max(x0,cursor.getX()+high);
                    case UP -> y1=Math.min(y1,cursor.getY()+low);
                    case DOWN -> y0=Math.max(y0,cursor.getY()+high);
                    case SOUTH -> z1=Math.min(z1,cursor.getZ()+low);
                    case NORTH -> z0=Math.max(z0,cursor.getZ()+high);
                }
                break;
            }
        }
        var parts=own.isEmpty() ? null : own.toAabbs().stream().map(part->part.move(block)).toList();
        return new Room(new AABB(x0,y0,z0,x1,y1,z1),parts,expires);
    }

    /** Compare the stored answer with a fresh scan. Used by the client checks. */
    static boolean current(ClientLevel world,Vec3 centre) {
        var stored=limits(world,centre);
        cache.remove(BlockPos.containing(centre).asLong());
        return stored.equals(limits(world,centre));
    }

    /** Empty space around one puff. While it stays inside and no block has
     * changed, its movement needs no collision sweep and gives the same path. */
    static final class Clearance {
        private static final int RETRY=5;
        private AABB free;
        private int seen;
        private long retry=Long.MIN_VALUE, expires;

        boolean open(ClientLevel world,AABB box,Vec3 movement) {
            var swept=box.expandTowards(movement);
            long now=world.getGameTime();
            if (seen!=revision || now>=expires) { free=null; seen=revision; }
            if (free!=null && free.minX<=swept.minX && free.minY<=swept.minY && free.minZ<=swept.minZ
                    && free.maxX>=swept.maxX && free.maxY>=swept.maxY && free.maxZ>=swept.maxZ) return true;
            free=null;
            if (now<retry) return false;
            var room=swept.inflate(.7);
            if (!VoxyView.loaded(world,room.minX,room.minZ) || !VoxyView.loaded(world,room.maxX,room.maxZ)
                    || !world.noBlockCollision(null,room)) {
                // Close to the ground or a wall the exact sweep is needed anyway.
                retry=now+RETRY;
                return false;
            }
            free=room;
            expires=now+LIFE;
            return true;
        }
    }

    private static boolean spans(VoxelShape shape,Direction.Axis axis) {
        if (shape.isEmpty()) return false;
        return (axis==Direction.Axis.X || shape.min(Direction.Axis.X)<=0 && shape.max(Direction.Axis.X)>=1)
                && (axis==Direction.Axis.Y || shape.min(Direction.Axis.Y)<=0 && shape.max(Direction.Axis.Y)>=1)
                && (axis==Direction.Axis.Z || shape.min(Direction.Axis.Z)<=0 && shape.max(Direction.Axis.Z)>=1);
    }

    private static boolean solid(ClientLevel world,BlockPos pos) {
        var state=world.getBlockState(pos);
        return !state.isAir() && state.isCollisionShapeFullBlock(world,pos);
    }

    // Keep the centre of the plume on the same side of a narrow opening
    // as its clipped outer layers. Only check faces crossed on this tick.
    public static Vec3 constrain(ClientLevel world,Vec3 from,Vec3 to) {
        int x=Mth.floor(from.x), y=Mth.floor(from.y), z=Mth.floor(from.z);
        int tx=Mth.floor(to.x), ty=Mth.floor(to.y), tz=Mth.floor(to.z);
        if (x==tx && y==ty && z==tz || !VoxyView.loaded(world,to.x,to.z)) return to;
        double px=to.x,py=to.y,pz=to.z;
        if (y!=ty && blocked(world,new BlockPos(x,ty,z),Direction.Axis.Y)) py=from.y;
        if (x!=tx && blocked(world,new BlockPos(tx,Mth.floor(py),z),Direction.Axis.X)) px=from.x;
        if (z!=tz && blocked(world,BlockPos.containing(px,py,pz),Direction.Axis.Z)) pz=from.z;
        return new Vec3(px,py,pz);
    }

    private static boolean blocked(ClientLevel world,BlockPos pos,Direction.Axis axis) {
        return spans(world.getBlockState(pos).getCollisionShape(world,pos),axis) || neck(world,pos,axis);
    }

    private static boolean neck(ClientLevel world,BlockPos pos,Direction.Axis axis) {
        return axis!=Direction.Axis.Y && solid(world,pos.below()) && solid(world,pos.above())
                || axis!=Direction.Axis.X && solid(world,pos.west()) && solid(world,pos.east())
                || axis!=Direction.Axis.Z && solid(world,pos.north()) && solid(world,pos.south());
    }

    // Sutherland-Hodgman clipping. Cut the textured polygon at each face,
    // preserving UVs instead of flattening the whole puff onto the wall.
    private static final int STRIDE=5;
    private float[] input=new float[12*STRIDE],output=new float[12*STRIDE];
    private static final GasSpace shared=new GasSpace();
    private final float[] lo=new float[3],hi=new float[3];
    private int count;

    static GasSpace clipper(ClientLevel level,Vec3 eye,float x,float y,float z,float radius) {
        if (x*x+y*y+z*z>144*144) return null;
        var box=limits(level,eye.add(x,y,z));
        if (box==SEALED) return shared.empty();
        shared.lo[0]=(float)(box.minX-eye.x); shared.hi[0]=(float)(box.maxX-eye.x);
        shared.lo[1]=(float)(box.minY-eye.y); shared.hi[1]=(float)(box.maxY-eye.y);
        shared.lo[2]=(float)(box.minZ-eye.z); shared.hi[2]=(float)(box.maxZ-eye.z);
        if (x-radius>=shared.lo[0] && x+radius<=shared.hi[0] &&
                y-radius>=shared.lo[1] && y+radius<=shared.hi[1] &&
                z-radius>=shared.lo[2] && z+radius<=shared.hi[2]) return null;
        return shared;
    }

    private GasSpace empty() { lo[0]=1; hi[0]=-1; return this; }
    boolean sealed() { return lo[0]>hi[0]; }

    void corner(int index,float x,float y,float z,float u,float v) {
        int p=index*STRIDE;
        input[p]=x; input[p+1]=y; input[p+2]=z;
        input[p+3]=u; input[p+4]=v;
    }

    private void cut(int axis,float plane,boolean upper) {
        int n=0,prior=(count-1)*STRIDE;
        for (int j=0;j<count;j++) {
            int at=j*STRIDE;
            float a=input[prior+axis]-plane,b=input[at+axis]-plane;
            if ((a<0 && b>0) || (a>0 && b<0)) {
                float t=a/(a-b);
                for (int k=0;k<STRIDE;k++) output[n++]=Mth.lerp(t,input[prior+k],input[at+k]);
            }
            if (upper ? b<=0 : b>=0) {
                System.arraycopy(input,at,output,n,STRIDE);
                n+=STRIDE;
            }
            prior=at;
        }
        count=n/STRIDE;
        var swap=output; output=input; input=swap;
    }

    void emit(VertexConsumer out,TextureAtlasSprite sprite,int color,int light) {
        count=4;
        for (int axis=0;axis<3 && count>=3;axis++) {
            if (lo[axis]>-1e6f) cut(axis,lo[axis],false);
            if (count>=3 && hi[axis]<1e6f) cut(axis,hi[axis],true);
        }
        for (int i=1;i+1<count;i+=2) {
            vertex(out,sprite,0,color,light);
            vertex(out,sprite,i,color,light);
            vertex(out,sprite,i+1,color,light);
            vertex(out,sprite,Math.min(count-1,i+2),color,light);
        }
    }

    private void vertex(VertexConsumer out,TextureAtlasSprite texture,int i,int color,int light) {
        int p=i*STRIDE;
        float u=input[p+3],v=input[p+4];
        // Preserve the original radial fade through a cut. The lightmap
        // only uses the low byte of each short in the PARTICLE format.
        int local=(1+Math.round(254*u))<<8 | (1+Math.round(254*v))<<24;
        out.addVertex(input[p],input[p+1],input[p+2]).setUv(texture.getU(u),texture.getV(v))
                .setColor(color).setLight((light&0x00ff00ff)|local);
    }
}
