package dev.kvn.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import dev.kvn.GroundBurst;
import dev.kvn.KvnMod;
import dev.kvn.SkyBurst;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Map;
import java.util.Queue;
import java.util.function.BiConsumer;

/** Repeatable smoke, fire and trail scenes with frame, geometry and tick times. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class EffectsBench {
    private static final boolean ENABLED=Boolean.getBoolean("kvn.effects.benchmark");
    private static final int X=112, Y=90, Z=224;
    private static final ByteBufferBuilder MEMORY=new ByteBufferBuilder(1<<20);
    private static int tick=-1;
    private static long last, deadline;
    private static String capture, scene;
    private static int frames, quads, builds;
    private static double frameTime, cold, warm;

    private static void server(BiConsumer<ServerLevel,ServerPlayer> action) {
        var server=Minecraft.getInstance().getSingleplayerServer();
        server.execute(()->action.accept(server.overworld(),server.getPlayerList().getPlayers().getFirst()));
    }

    private static Vec3 at(double x,double y,double z) { return new Vec3(X+x,Y+y,Z+z); }

    private static void blast(double x,double z,int seed) {
        SkyParticles.ground(new GroundBurst(at(x,0,z),SkyBurst.Kind.SOIL,1.55f));
        SkyParticles.aircraftBlast(at(x,.4,z),seed,SkyParticles.AIRFRAME_BLAST_SCALE,null);
    }

    private static void reset(Minecraft mc) {
        SkyParticles.clear();
        mc.particleEngine.setLevel(mc.level);
    }

    @SuppressWarnings("unchecked")
    private static Queue<Particle> smoke(Minecraft mc) {
        try {
            var field=net.minecraft.client.particle.ParticleEngine.class.getDeclaredField("particles");
            field.setAccessible(true);
            return ((Map<ParticleRenderType,Queue<Particle>>)field.get(mc.particleEngine)).get(SkyParticles.SMOKE);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static double build(Minecraft mc) {
        var queue=smoke(mc);
        if (queue==null) return 0;
        var out=new BufferBuilder(MEMORY,VertexFormat.Mode.QUADS,DefaultVertexFormat.PARTICLE);
        long start=System.nanoTime();
        for (var p:queue) p.render(out,mc.gameRenderer.getMainCamera(),.5f);
        double time=(System.nanoTime()-start)*1e-6;
        try (var mesh=out.build()) { if (mesh!=null) quads+=mesh.drawState().vertexCount()/4; }
        return time;
    }

    private static void measure(String name) { scene=name; frames=quads=builds=0; frameTime=cold=warm=0; last=0; }

    private static String load() {
        return String.format(java.util.Locale.ROOT," screens=%.1f thinned=%.2f",SmokeOrder.coverage(),SmokeLoad.level());
    }

    private static void report() {
        LogUtils.getLogger().info(String.format(java.util.Locale.ROOT,
                "EFFECTS %s frames=%d frame=%.1fms quads=%d first=%.2fms repeat=%.2fms",scene,frames,
                frameTime/Math.max(1,frames),quads/Math.max(1,2*builds),cold/Math.max(1,builds),warm/Math.max(1,builds))+load());
        scene=null;
    }

    private static void ticks(Minecraft mc,String name,java.util.function.Supplier<Particle> source,int count,int ticks) {
        double best=Double.MAX_VALUE;
        for (int run=0;run<5;run++) {
            var list=new ArrayList<Particle>();
            for (int i=0;i<count;i++) list.add(source.get());
            long start=System.nanoTime();
            for (int i=0;i<ticks;i++) for (var p:list) if (p.isAlive()) p.tick();
            best=Math.min(best,(System.nanoTime()-start)*1e-6/ticks);
        }
        LogUtils.getLogger().info(String.format(java.util.Locale.ROOT,"EFFECTS tick %s %.3fms for %d",name,best,count));
    }

    private static PantsirSmoke puff(Minecraft mc,double x,double y,double z) {
        var p=at(x,y,z);
        var rng=mc.level.random;
        return (PantsirSmoke)mc.particleEngine.createParticle(KvnMod.PANTSIR_SMOKE.get(),p.x,p.y,p.z,
                rng.nextGaussian()*.02,.018,rng.nextGaussian()*.02);
    }

    private static void walls(Minecraft mc) {
        for (int x=-8;x<=8;x++) for (int y=0;y<5;y++) for (int z=-14;z<=6;z++) {
            var p=at(x+.3,y+.7,z+.4);
            if (!GasSpace.current(mc.level,p)) throw new AssertionError("Stale wall at "+p+" on "+tick);
            GasSpace.limits(mc.level,p);
        }
    }

    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if (!ENABLED) return;
        var mc=Minecraft.getInstance();
        if (deadline==0) deadline=System.nanoTime()+240_000_000_000L;
        if (System.nanoTime()>deadline) throw new IllegalStateException("EffectsBench timed out at "+tick);
        if (tick<0 && mc.player!=null && mc.level!=null && mc.screen==null && mc.getOverlay()==null) tick=0;
        if (scene!=null) {
            GL11.glFinish();
            long now=System.nanoTime();
            if (last!=0) { frameTime+=(now-last)*1e-6; frames++; }
            last=now;
        }
        if (capture!=null) {
            Screenshot.grab(mc.gameDirectory,capture,mc.getMainRenderTarget(),m->{});
            capture=null;
            last=0;
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (!ENABLED || tick<0) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null) return;
        mc.options.hideGui=true;
        switch (++tick) {
            case 1 -> server((level,player)->{
                level.setDayTime(3000);
                level.setWeatherParameters(100000,0,false,false);
                for (int i=-26;i<=26;i++) for (int k=-26;k<=26;k++) {
                    level.setBlock(new BlockPos(X+i,Y-1,Z+k),Blocks.GRASS_BLOCK.defaultBlockState(),2);
                    level.setBlock(new BlockPos(X+i,Y-2,Z+k),Blocks.STONE.defaultBlockState(),2);
                    if (k==-9 && Math.abs(i)<12) for (int y=0;y<7;y++)
                        level.setBlock(new BlockPos(X+i,Y+y,Z+k),Blocks.STONE_BRICKS.defaultBlockState(),2);
                    if (k>3 && k<7 && Math.abs(i)<5 && (i&1)==0)
                        level.setBlock(new BlockPos(X+i,Y,Z+k),Blocks.STONE_SLAB.defaultBlockState(),2);
                }
                player.teleportTo(level,X+.5,Y+3,Z+22.5,180,4);
                player.setNoGravity(true);
                player.getAbilities().flying=true;
                player.onUpdateAbilities();
            });
            case 60 -> blast(0,0,1);
            case 64 -> capture="near-04.png";
            case 72 -> capture="near-12.png";
            case 90 -> capture="near-30.png";
            case 140 -> capture="near-80.png";
            case 141 -> reset(mc);
            case 150,155,160,165,170,175,180,185 -> {
                int i=(tick-150)/5;
                blast(-10+i*20/7.,(i&1)==0 ? -3 : 2,tick);
            }
            case 200 -> { capture="salvo-20.png"; measure("salvo-fresh"); }
            case 215 -> report();
            case 260 -> measure("salvo-old");
            case 310 -> { report(); capture="salvo-old.png"; }
            case 320 -> {
                reset(mc);
                server((level,player)->{
                    var fire=ru.player.firesystem.fire.WorldFire.get(level);
                    for (int x=-4;x<=4;x+=2) for (int z=0;z<=4;z+=2)
                        fire.igniteSurface(level,new BlockPos(X+x,Y,Z+10+z),900,(byte)0);
                });
            }
            case 400 -> measure("fire");
            case 450 -> { report(); capture="fire.png"; }
            case 452 -> server((level,player)->
                    player.teleportTo(level,X+.5,Y+12,Z+72.5,180,10));
            case 490 -> measure("fire-far");
            case 530 -> { report(); capture="fire-far.png"; }
            case 535 -> {
                server((level,player)->{
                    ru.player.firesystem.fire.WorldFire.get(level).clearNear(new BlockPos(X,Y,Z+10),20);
                    player.teleportTo(level,X+.5,Y+3,Z+22.5,180,4);
                });
            }
            case 560 -> {
                reset(mc);
                var trail=new PantsirSmoke.Trail(mc.level.getGameTime());
                trail.length=130;
                for (int i=0;i<300;i++) PantsirSmoke.trail(at(-20+i*.13,2+i*.02,-4+i*.03),
                        Vec3.ZERO.offsetRandom(mc.level.random,.026f),.72f,0xfff9e9,trail,i*.43);
            }
            case 600 -> measure("trail");
            case 640 -> { report(); capture="trail.png"; }
            case 645 -> {
                reset(mc);
                var textures=new Object() { int seed; };
                ticks(mc,"trail puffs",()->{
                    int i=textures.seed++%300;
                    var p=puff(mc,-20+i*.13,2+i*.02,-4+i*.03);
                    p.setLifetime(300);
                    return p;
                },300,200);
                BlastFlow[] lobes=new BlastFlow[160];
                double best=Double.MAX_VALUE;
                for (int run=0;run<5;run++) {
                    for (int i=0;i<lobes.length;i++) lobes[i]=new BlastFlow(at((i&7)*2-7,.6,-3),(i&1)==0);
                    long start=System.nanoTime();
                    for (int t=0;t<200;t++) for (int i=0;i<lobes.length;i++) {
                        double a=i*2.4;
                        lobes[i].smoke(mc.level,new Vec3(.03*Math.cos(a),.05,.03*Math.sin(a)-.01),.27);
                    }
                    best=Math.min(best,(System.nanoTime()-start)*1e-6/200);
                }
                LogUtils.getLogger().info(String.format(java.util.Locale.ROOT,"EFFECTS tick plume lobes %.3fms for 160",best));
            }
            // Stored walls must follow a hole, a new wall and a half block at once.
            case 646 -> {
                walls(mc);
                server((level,player)->{
                    level.setBlockAndUpdate(new BlockPos(X,Y+1,Z-9),Blocks.AIR.defaultBlockState());
                    level.setBlockAndUpdate(new BlockPos(X+3,Y+2,Z-4),Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(new BlockPos(X-4,Y+1,Z-6),Blocks.STONE_SLAB.defaultBlockState());
                });
            }
            case 648,656 -> walls(mc);
            case 658 -> {
                if (!mc.level.getBlockState(new BlockPos(X,Y+1,Z-9)).isAir()) throw new AssertionError("Wall was not opened");
                LogUtils.getLogger().info("EFFECTS walls match a fresh scan");
                mc.stop();
            }
        }
        if (scene!=null) {
            cold+=build(mc);
            warm+=build(mc);
            builds++;
        }
    }
}
