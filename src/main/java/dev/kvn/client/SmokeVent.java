package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** A wisp travels from a nearby fire to a constriction and only then
 * becomes an ordinary drifting cloud. No particles spawn on the far side. */
final class SmokeVent extends TextureSheetParticle {
    private static final Direction[] SIDES={Direction.UP,Direction.NORTH,Direction.EAST,
            Direction.SOUTH,Direction.WEST,Direction.DOWN};
    private static final Vec3 BLOCKED=new Vec3(0,0,0);
    private static final Long2LongOpenHashMap lastEmission=new Long2LongOpenHashMap();
    private static final ArrayDeque<SmokeVent> live=new ArrayDeque<>();
    private static long tick=Long.MIN_VALUE;
    private static int searches;
    private final List<Vec3> way;
    private final BlastFlow flow;
    private final Vec3[] trail=new Vec3[5];
    private final Vec3 out;
    private final float strength,speed;
    private int next,free;

    static void clear() {
        tick=Long.MIN_VALUE;
        live.clear();
        lastEmission.clear();
    }

    private static boolean open(ClientLevel level,Vec3 a,Vec3 b) {
        if (!VoxyView.loaded(level,a.x,a.z) || !VoxyView.loaded(level,b.x,b.z)) return false;
        return level.clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,
                Minecraft.getInstance().player)).getType()==HitResult.Type.MISS;
    }

    private static final class Cell {
        final BlockPos pos;
        final Vec3 point;
        final boolean partial;
        Cell previous;
        int depth;

        Cell(ClientLevel level,BlockPos pos) {
            this.pos=pos;
            if (!VoxyView.loaded(level,pos.getX(),pos.getZ()) || level.isOutsideBuildHeight(pos)
                    || !level.getFluidState(pos).isEmpty()) {
                point=BLOCKED;
                partial=false;
                return;
            }
            var state=level.getBlockState(pos);
            var shape=state.getCollisionShape(level,pos);
            partial=!shape.isEmpty();
            Vec3 p=Vec3.atCenterOf(pos);
            if (!partial) { point=p; return; }
            if (!state.isCollisionShapeFullBlock(level,pos)) {
                // A slab, open trapdoor or stair may leave a usable channel.
                for (int i=-1;i<SIDES.length;i++) {
                    Vec3 sample=i<0 ? p : p.relative(SIDES[i],.28);
                    var box=AABB.ofSize(sample,.16,.16,.16).move(-pos.getX(),-pos.getY(),-pos.getZ());
                    if (!Shapes.joinIsNotEmpty(shape,Shapes.create(box),BooleanOp.AND)) {
                        point=sample;
                        return;
                    }
                }
            }
            point=BLOCKED;
        }
    }

    record Route(BlockPos throat,Direction side,List<Vec3> path,double cost) {}

    private static final class Search {
        final ClientLevel level;
        final Long2ObjectOpenHashMap<Cell> map=new Long2ObjectOpenHashMap<>();
        Search(ClientLevel level) { this.level=level; }

        Cell cell(BlockPos pos) {
            var c=map.get(pos.asLong());
            if (c==null) {
                c=new Cell(level,pos);
                map.put(pos.asLong(),c);
            }
            return c;
        }

        boolean framed(BlockPos at,Direction d) {
            Direction opposite=d.getOpposite();
            boolean a=cell(at.relative(d)).point==BLOCKED;
            boolean b=cell(at.relative(opposite)).point==BLOCKED;
            return a && (b || cell(at.relative(opposite,2)).point==BLOCKED)
                    || b && cell(at.relative(d,2)).point==BLOCKED;
        }

        boolean aperture(Cell c,Direction d) {
            if (c.partial) return true;
            var a=d.getAxis();
            return a!=Direction.Axis.Y && framed(c.pos,Direction.UP)
                    || a!=Direction.Axis.X && framed(c.pos,Direction.WEST)
                    || a!=Direction.Axis.Z && framed(c.pos,Direction.NORTH);
        }

        boolean pass(Cell a,Cell b) {
            return b.point!=BLOCKED && (!a.partial && !b.partial || open(level,a.point,b.point));
        }
    }

    // Six face neighbours only. Diagonally touching cavities have no air path.
    static List<Route> routes(ClientLevel level,Vec3 source) {
        var grid=new Search(level);
        var start=grid.cell(BlockPos.containing(source));
        if (start.point==BLOCKED || !open(level,source,start.point)) return List.of();
        var queue=new ArrayDeque<Cell>();
        var result=new ArrayList<Route>();
        start.previous=start;
        queue.add(start);
        while (!queue.isEmpty()) {
            Cell from=queue.removeFirst();
            if (from.depth>=7 || result.size()>=18) break;
            for (Direction d:SIDES) {
                var gap=grid.cell(from.pos.relative(d));
                if (gap.previous!=null || !grid.pass(from,gap)) continue;
                gap.previous=from;
                gap.depth=from.depth+1;
                queue.addLast(gap);
                if (!grid.aperture(gap,d)) continue;
                var exit=grid.cell(gap.pos.relative(d));
                if (!grid.pass(gap,exit)) continue;
                // Prefer a short rising path but allow smoke under pressure
                // to escape downwards through a broken floor too.
                var path=new ArrayList<Vec3>();
                path.add(exit.point);
                for (Cell c=gap;c!=start;c=c.previous) path.add(c.point);
                path.add(start.point);
                result.add(new Route(gap.pos,d,path.reversed(),gap.depth-.36*(gap.point.y-source.y)));
            }
        }
        result.sort(Comparator.comparingDouble(Route::cost));
        return result;
    }

    static void feed(ClientLevel level,Vec3 source,float strength,boolean burst) {
        var mc=Minecraft.getInstance();
        if (mc.level!=level || mc.player==null || strength<.08f ||
                source.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition())>56*56) return;
        long now=level.getGameTime();
        if (now!=tick) {
            tick=now;
            searches=0;
            if (lastEmission.size()>512 || now%32==0) lastEmission.values().removeIf((long t)->now-t>20);
        }
        var quality=mc.options.particles().get();
        if (searches>=Math.max(1,FireDetail.budget(quality,2)) || live.size()>=FireDetail.budget(quality,80)) return;
        searches++;
        int remaining=burst ? 4 : 2;
        for (var vent:routes(level,source)) {
            long key=vent.throat.asLong();
            if (now-lastEmission.getOrDefault(key,now-16)<(burst ? 3 : 5)) continue;
            lastEmission.put(key,now);
            var wisp=new SmokeVent(level,source,vent,strength,burst);
            live.add(wisp);
            mc.particleEngine.add(wisp);
            if (--remaining<=0) break;
        }
    }

    SmokeVent(ClientLevel level,Vec3 source,Route vent,float strength,boolean burst) {
        super(level,source.x,source.y,source.z);
        way=vent.path;
        flow=new BlastFlow(source,random.nextBoolean());
        out=Vec3.atLowerCornerOf(vent.side.getNormal());
        this.strength=Math.min(1,strength);
        speed=(burst ? .42f : .19f)+random.nextFloat()*.065f;
        lifetime=48+random.nextInt(25);
        roll=random.nextFloat()*Mth.TWO_PI;
        hasPhysics=false;
    }

    @Override public void tick() {
        age++;
        System.arraycopy(trail,0,trail,1,trail.length-1);
        trail[0]=flow.position;
        if (next<way.size()) {
            Vec3 target=way.get(next);
            Vec3 step=target.subtract(flow.position);
            // Doors, trapdoors and newly placed blocks take effect mid-route.
            if (!open(level,flow.position,target)) { remove(); return; }
            flow.previous=flow.position;
            if (step.lengthSqr()<=speed*speed) {
                flow.position=target;
                next++;
            } else flow.position=flow.position.add(step.normalize().scale(speed));
        } else {
            if (++free>=lifetime) { remove(); return; }
            var movement=out.scale(.17*Math.exp(-free*.16)).add(BlastFlow.wind())
                    .add(.018*Mth.sin(roll+free*.16f),.055+.048*Math.min(1,free/12.),.018*Mth.cos(roll+free*.16f));
            flow.smoke(level,movement,.18);
        }
        setPos(flow.position.x,flow.position.y,flow.position.z);
    }

    @Override public void remove() { live.remove(this); super.remove(); }
    @Override public ParticleRenderType getRenderType() { return SkyParticles.SMOKE; }
    @Override public AABB getRenderBoundingBox(float partial) { return getBoundingBox().inflate(2); }

    @Override public void render(VertexConsumer buffer,Camera camera,float partial) {
        if (!isAlive()) return;
        float t=age+partial;
        float spread=free==0 ? 0 : (free-1+partial)/lifetime;
        float radius=(.47f+.035f*Mth.sin(roll+t*.21f))+1.21f*Mth.sqrt(spread);
        float density=strength*Math.min(1,t*.24f)*(1.92f-1.14f*spread)*(1-spread);
        var p=flow.previous.lerp(flow.position,partial);
        int light=super.getLightColor(partial);
        int frame=(int)(roll*5)%5;
        SkyParticles.fireSmoke(buffer,camera,p,radius,roll+.024f*t,density,frame,0x302e2b,light);
        // Connect consecutive parcels on the narrow part of the path. Keep the
        // actual bends so the tail cannot take a shortcut through a corner.
        if (free<9) for (int i=1;i<trail.length;i++) {
            if (trail[i]==null) break;
            var prior=trail[i].lerp(trail[i-1],partial);
            SkyParticles.fireSmoke(buffer,camera,prior,.43f,roll+i*.15f,
                    density*(1-free/9f)*(1-i*.17f),(frame+i)%5,0x343230,light);
        }
    }
}
