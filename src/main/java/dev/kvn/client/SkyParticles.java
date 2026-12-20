package dev.kvn.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.KvnMod;
import dev.kvn.SkyBallistics;
import dev.kvn.SkyBurst;
import dev.kvn.SkyRanger;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import java.util.function.Supplier;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.kvn.KvnMod.*;
import static dev.kvn.SkyBurst.Kind.*;

@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class SkyParticles {
    private static final Map<Long,Sprite> tracers = new HashMap<>();
    private static long lastTick;
    private static int detailBudget;
    // Depth-test against the world, but keep the halo, core and smoke from
    // cutting holes in one another when multiple rounds overlap in projection.
    private static final ParticleRenderType LIGHT = new Sheet(true), GAS = new Sheet(false);

    private static boolean customBlend;

    @SubscribeEvent public static void afterParticles(RenderLevelStageEvent event) {
        if (customBlend && event.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            RenderSystem.defaultBlendFunc();
            customBlend = false;
        }
    }

    private record Sheet(boolean additive) implements ParticleRenderType {
        @Override public BufferBuilder begin(Tesselator tessellator, TextureManager textures) {
            var builder = PARTICLE_SHEET_TRANSLUCENT.begin(tessellator, textures);
            RenderSystem.depthMask(false);
            customBlend = additive;
            if (additive) RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE,GlStateManager.SourceFactor.ZERO,GlStateManager.DestFactor.ONE);
            return builder;
        }
    }

    @SubscribeEvent public static void register(RegisterParticleProvidersEvent event) {
        for (var entry : List.of(SKY_MUZZLE,SKY_GLOW,SKY_TRACER,SKY_PUFF,SKY_HIT,
                SKY_FRAGMENTS,SKY_CHIP,SKY_SPLINTER,SKY_DIRT,SKY_SHARD)) {
            event.registerSpriteSet(entry.get(),frames -> (type,level,x,y,z,dx,dy,dz) ->
                    new Sprite(level,x,y,z,dx,dy,dz,type,frames));
        }
    }

    static void clear() {
        tracers.clear();
        lastTick=0;
        detailBudget=0;
    }

    private static Sprite emit(Supplier<SimpleParticleType> type,Vec3 p,Vec3 v,
                               float size,int life,int color,float opacity) {
        var particle = Minecraft.getInstance().particleEngine.createParticle(type.get(),p.x,p.y,p.z,v.x,v.y,v.z);
        if (particle instanceof Sprite s) {
            s.configure(size,life,color,opacity);
            return s;
        }
        return null;
    }

    public static void play(SkyBurst burst) {
        var mc = Minecraft.getInstance();
        if (mc.level==null) return;
        var old = tracers.remove(burst.round());
        if (old!=null) old.remove();
        var setting = mc.options.particles().get();
        int step = setting==ParticleStatus.MINIMAL ? 4 : setting==ParticleStatus.DECREASED ? 2 : 1;
        Vec3 p = burst.point(), n = burst.vector().normalize();
        double distance=mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(p);
        SkyAudio.play(mc,burst,Math.sqrt(distance));
        if (distance>72*72) step=4;
        else if (distance>32*32) step=Math.max(2,step);
        // Share a per-tick detail allowance across vehicles. Never drop
        // flight paths, muzzle flashes or impact cues to make room for debris.
        long tick=mc.level.getGameTime();
        if (tick!=lastTick) {
            lastTick=tick;
            detailBudget=32;
        }
        var rand = mc.level.random;
        if (burst.kind()==SHOT) {
            if (mc.level.getEntity(burst.vehicleId()) instanceof SkyRanger vehicle) {
                SkyCases.eject(vehicle,burst.round());
            }
            boolean optic = mc.options.getCameraType().isFirstPerson() && mc.player!=null
                    && mc.player.getVehicle() instanceof SkyRanger sky && sky.getId()==burst.vehicleId()
                    && sky.seat(mc.player)==SkyRanger.GUNNER;
            var tracer = emit(SKY_TRACER,p,Vec3.ZERO,0.105f,Mth.ceil(SkyBallistics.LIFETIME),0xffffff,1);
            if (tracer!=null) {
                tracer.round = burst;
                tracer.advance();
                tracers.put(burst.round(),tracer);
            }
            // A short hot core followed by expanding gas. The sight looks
            // straight down the barrel, so attenuate the flare in that view.
            Vec3 front = p.add(n.scale(0.26));
            if (distance>128*128) return;
            emit(SKY_MUZZLE,front,n.scale(0.12),0.48f+rand.nextFloat()*0.11f,1,0xffedcf,optic ? 0.14f : 1);
            if (optic || detailBudget<=0) return;
            if (step==1) emit(SKY_FRAGMENTS,p.add(n.scale(0.52)),n.scale(0.19),0.54f,2,0xfff5cc,0.7f);
            int count=step==1 ? 2 : 1;
            for (int i=0;i<count && detailBudget>0;i++) {
                detailBudget--;
                var drift = Vec3.ZERO.offsetRandom(rand,0.21f).add(n.scale(0.28+0.31*rand.nextDouble()));
                var smoke=emit(SKY_PUFF,p.add(n.scale(0.16+i*0.62)),drift,1.31f+rand.nextFloat()*0.55f,
                        16+rand.nextInt(6),0xd4cdc5,step==1 ? 0.355f : 0.41f);
                if (smoke!=null) smoke.muzzleGas=true;
                if (step==1) emit(SKY_TRACER,front,Vec3.ZERO.offsetRandom(rand,0.28f).add(n.scale(0.41)),
                        0.043f+rand.nextFloat()*0.04f,2+rand.nextInt(2),0xffefc8,1);
            }
            return;
        }

        boolean air = burst.kind()==AIRBURST, metal = burst.kind()==METAL;
        boolean hot = air || metal || burst.kind()==STONE;
        Vec3 at = p.add(n.scale(0.065));
        // Every confirmed impact has one visible detonation. Reuse the SnAssets
        // bang/fire animation from grenades without spawning grenade fragments.
        Vec3 blast=at.add(n.scale(air ? 0 : 0.13));
        mc.particleEngine.createParticle(FLASH.get(),blast.x,blast.y,blast.z,air ? 1.55 : 0.98,0,0);
        if (distance<128*128 && detailBudget>0) {
            detailBudget--;
            emit(SKY_PUFF,blast,n.scale(0.06).add(0,0.085,0),air ? 1.9f : 1.15f,19,0x554e47,0.67f);
            int flames=step==4 ? 0 : air ? 4/step : 1;
            for (int i=0;i<flames;i++) {
                var v = air ? Vec3.ZERO.offsetRandom(rand,0.4f) : n.scale(0.09).add(0,0.055,0);
                var fire=mc.particleEngine.createParticle(FLAME.get(),blast.x,blast.y,blast.z,v.x,v.y,v.z);
                if (!air && fire!=null) {
                    fire.scale(0.54f);
                    fire.setLifetime(6);
                }
            }
        }
        if (hot) {
            if (air || metal) emit(SKY_GLOW,at,Vec3.ZERO,air ? 3.9f : 1.45f,3,0xffbb5d,0.72f);
            emit(SKY_HIT,at,n.scale(0.06),air ? 1.55f : 0.74f,4,0xffffff,1);
            if (step<4) emit(SKY_FRAGMENTS,at,n.scale(0.15),air ? 2.3f : 1.06f,6,0xffdf9a,1);
        }
        var chips = switch (burst.kind()) {
            case WOOD -> SKY_SPLINTER;
            case GLASS -> SKY_SHARD;
            case SOIL, SOFT -> SKY_DIRT;
            default -> SKY_CHIP;
        };
        int tint = switch (burst.kind()) {
            case WOOD -> 0xc9975d;
            case SOIL -> 0x94765b;
            case GLASS -> 0xbce1e9;
            case AIRBURST -> 0x494442;
            default -> 0xb4b1a9;
        };
        int count = air ? 10 : metal ? 7 : burst.kind()==SOFT ? 2 : 5;
        if (detailBudget<=0 || distance>128*128) return;
        for (int i=0;i<count && detailBudget>0;i+=step) {
            detailBudget--;
            Vec3 spray = Vec3.ZERO.offsetRandom(rand,air ? 1.2f : 0.88f);
            if (!air) spray = spray.add(n.scale(0.17+rand.nextDouble()*0.4-spray.dot(n)));
            if (hot && step<4) emit(SKY_TRACER,at,spray,0.07f+rand.nextFloat()*0.08f,4+rand.nextInt(5),0xffd797,1);
            if (i<4 && step<4 && burst.kind()!=SOFT) emit(chips,at,spray.scale(0.52),0.18f+rand.nextFloat()*0.13f,
                    7+rand.nextInt(6),0xffffff,1);
            if (i<(air ? 5 : 2)) emit(SKY_PUFF,at,spray.scale(air ? 0.35 : 0.19),
                    air ? 1.75f : 0.72f,air ? 25 : 12,tint,air ? 0.64f : 0.48f);
        }
    }

    private static final class Sprite extends TextureSheetParticle {
        private final boolean lit,smoke,chip;
        private float size,opacity;
        private SkyBurst round;
        private boolean stopped,muzzleGas;

        Sprite(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,
               SimpleParticleType type,SpriteSet frames) {
            super(level,x,y,z);
            smoke = type==SKY_PUFF.get();
            lit = type==SKY_MUZZLE.get() || type==SKY_GLOW.get() || type==SKY_TRACER.get()
                    || type==SKY_HIT.get() || type==SKY_FRAGMENTS.get();
            chip = !lit && !smoke;
            hasPhysics = chip;
            gravity = smoke ? -0.047f : chip ? 0.91f : 0.07f;
            friction = smoke ? 0.89f : 0.95f;
            xd=dx; yd=dy; zd=dz;
            roll=oRoll=random.nextFloat()*Mth.TWO_PI;
            pickSprite(frames);
            configure(0.3f,8,0xffffff,1);
        }

        void configure(float radius,int ticks,int rgb,float opacity) {
            size=quadSize=radius;
            lifetime=ticks;
            this.opacity=alpha=opacity;
            setColor((rgb>>16&255)/255f,(rgb>>8&255)/255f,(rgb&255)/255f);
        }

        @Override public void tick() {
            if (round!=null) {
                if (++age>=lifetime || stopped) remove();
                else advance();
                return;
            }
            super.tick();
            float t = (float)age/lifetime;
            alpha = opacity*(1-t*t);
            if (smoke) {
                quadSize = size*(0.52f+1.35f*t);
                alpha = opacity*(1-t);
            } else if (chip) {
                oRoll=roll;
                roll+=0.42f;
            } else quadSize = size*(1-0.44f*t);
        }

        void advance() {
            xo=x; yo=y; zo=z;
            var next = SkyBallistics.position(round.point(),round.vector(),Math.min(age+1,SkyBallistics.LIFETIME));
            var player = Minecraft.getInstance().player;
            if (player!=null) {
                var block = level.clip(new ClipContext(new Vec3(x,y,z),next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player));
                if (block.getType()!=HitResult.Type.MISS) {
                    next=block.getLocation();
                    stopped=true;
                }
            }
            setPos(next.x,next.y,next.z);
        }

        @Override public void remove() {
            if (round!=null) tracers.remove(round.round(),this);
            super.remove();
        }

        @Override public int getLightColor(float partial) {
            if (lit) return LightTexture.FULL_BRIGHT;
            int ambient=super.getLightColor(partial);
            if (!muzzleGas) return ambient;
            int flash=Mth.clamp((int)(16-(age+partial)*0.71f),0,15);
            return LightTexture.pack(Math.max(LightTexture.block(ambient),flash),LightTexture.sky(ambient));
        }

        @Override public ParticleRenderType getRenderType() {
            return lit ? LIGHT : smoke ? GAS : ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
        }

        @Override public void render(VertexConsumer out,Camera camera,float partial) {
            if (smoke && (alpha<0.1f || camera.getPosition().distanceToSqr(x,y,z)<0.49)) return;
            if (round!=null) {
                Vec3 head = new Vec3(xo,yo,zo).lerp(new Vec3(x,y,z),partial);
                Vec3 dir = new Vec3(x-xo,y-yo,z-zo).normalize();
                Vec3 eye = head.subtract(camera.getPosition());
                Vec3 width = dir.cross(eye).normalize();
                double distance=eye.length();
                double length = Math.min(Math.min(2.55,distance*0.052),head.distanceTo(round.point()));
                Vec3 tail = eye.subtract(dir.scale(length));
                // A small angular floor keeps distant rounds legible. Draw each
                // capsule in the camera plane so its ends stay round at oblique angles.
                Vec3 toward=eye.normalize().reverse();
                if (width.lengthSqr()<0.01) width=new Vec3(camera.getLeftVector());
                Vec3 along=width.cross(toward).normalize();
                double radius=Mth.clamp(distance*0.0054,0.027,0.79);
                capsule(out,eye,tail,width,along,radius*5.7,0xffbf78,0.23f,0);
                capsule(out,eye,tail,width,along,radius*2.6,0xffce88,0.54f,0);
                capsule(out,eye,tail,width,along,radius,0xfff6dc,1,0.43f);
                return;
            }
            super.render(out,camera,partial);
        }

        private void capsule(VertexConsumer out,Vec3 a,Vec3 b,Vec3 width,Vec3 along,
                             double radius,int rgb,float alpha,float edge) {
            for (int sign=-1;sign<=1;sign+=2) {
                Vec3 p=sign>0?a:b, q=sign>0?b:a;
                double r=radius*sign;
                double sx=width.x*r, sy=width.y*r, sz=width.z*r;
                double tx=along.x*r, ty=along.y*r, tz=along.z*r;
                vertex(out,p,sx,sy,sz,rgb,edge);
                vertex(out,q,sx,sy,sz,rgb,edge);
                vertex(out,q,0,0,0,rgb,alpha);
                vertex(out,p,0,0,0,rgb,alpha);
                // Two quads per rounded end, no per-vertex vector allocations.
                vertex(out,p,0,0,0,rgb,alpha);
                vertex(out,p,-sx,-sy,-sz,rgb,edge);
                vertex(out,p,(tx-sx)*0.707,(ty-sy)*0.707,(tz-sz)*0.707,rgb,edge);
                vertex(out,p,tx,ty,tz,rgb,edge);
                vertex(out,p,0,0,0,rgb,alpha);
                vertex(out,p,tx,ty,tz,rgb,edge);
                vertex(out,p,(tx+sx)*0.707,(ty+sy)*0.707,(tz+sz)*0.707,rgb,edge);
                vertex(out,p,sx,sy,sz,rgb,edge);
            }
        }

        private void vertex(VertexConsumer out,Vec3 p,double dx,double dy,double dz,int rgb,float opacity) {
            out.addVertex((float)(p.x+dx),(float)(p.y+dy),(float)(p.z+dz)).setUv((getU0()+getU1())/2,(getV0()+getV1())/2)
                    .setColor((int)((rgb>>16&255)*opacity),(int)((rgb>>8&255)*opacity),(int)((rgb&255)*opacity),255)
                    .setLight(LightTexture.FULL_BRIGHT);
        }
    }
}
