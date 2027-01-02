package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.KvnMod;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Cross-sections of an expanding puff, textured with SnAssets smoke clusters.
 * Each puff keeps its own world position, velocity, curl and density. */
final class PantsirSmoke extends TextureSheetParticle {
    static final int TRAIL_TICKS=15*20;
    private static final int FADE_START=5*20;
    // The final length can change until impact. Measure along the curved
    // path so both short launches and turns get the same moving fade.
    static final class Trail {
        final long launchTick;
        Vec3 tail;
        double length;

        Trail(long launchTick) { this.launchTick=launchTick; }
    }
    private Trail trail;
    private double along;
    private final Quaternionf rotation=new Quaternionf();
    private final float spin;
    private float radius=0.6f,density=0.5f;

    PantsirSmoke(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,SpriteSet frames) {
        super(level,x,y,z);
        xd=dx;
        yd=dy;
        zd=dz;
        gravity=-0.045f;
        friction=0.92f;
        hasPhysics=true;
        lifetime=30;
        roll=random.nextFloat()*Mth.TWO_PI;
        spin=(random.nextFloat()-0.5f)*0.12f;
        pickSprite(frames);
    }

    private boolean starter;
    private final GasSpace.Clearance clearance=new GasSpace.Clearance();

    @Override public void tick() {
        // The next step includes this tick's lift. In open air it cannot
        // touch a block, so the vanilla collision sweep has nothing to find.
        hasPhysics=!clearance.open(level,getBoundingBox(),new Vec3(xd,yd-.04*gravity,zd));
        super.tick();
    }

    static void exhaust(Vec3 point,Vec3 motion,float size,int ticks,int color,float opacity) {
        var cloud=emit(point,motion,size,ticks,color,opacity,null,0);
        if (cloud!=null) cloud.starter=true;
    }

    static void emit(Vec3 point,Vec3 motion,float size,int ticks,int color,float opacity) {
        emit(point,motion,size,ticks,color,opacity,null,0);
    }

    static float trailOpacity(float sinceLaunch,float position) {
        float duration=(TRAIL_TICKS-FADE_START)*0.5f;
        float f=Math.clamp((sinceLaunch-FADE_START)/duration-position,0f,1f);
        return 1-f*f*(3-2*f);
    }

    static void trail(Vec3 point,Vec3 motion,float size,int color,Trail trail,double along) {
        long remaining=trail.launchTick+TRAIL_TICKS-Minecraft.getInstance().level.getGameTime();
        if (remaining>0) emit(point,motion,size,Math.clamp(remaining,1,TRAIL_TICKS),color,0.60f,trail,along);
    }

    private static PantsirSmoke emit(Vec3 point,Vec3 motion,float size,int ticks,int color,float opacity,Trail trail,double along) {
        var particle=Minecraft.getInstance().particleEngine.createParticle(KvnMod.PANTSIR_SMOKE.get(),
                point.x,point.y,point.z,motion.x,motion.y,motion.z);
        if (particle instanceof PantsirSmoke cloud) {
            cloud.radius=size;
            cloud.density=opacity;
            if (trail!=null) {
                cloud.trail=trail;
                cloud.along=along;
                cloud.lifetime=ticks;
                cloud.gravity=-0.007f;
            } else cloud.lifetime=ticks+cloud.random.nextInt(6);
            cloud.setColor((color>>16&255)/255f,(color>>8&255)/255f,(color&255)/255f);
            return cloud;
        }
        return null;
    }

    @Override public ParticleRenderType getRenderType() { return SkyParticles.SMOKE; }
    @Override public AABB getRenderBoundingBox(float t) { return getBoundingBox().inflate(2*radius); }
    @Override public int getLightColor(float t) {
        int ambient=VoxyView.active() && !VoxyView.loaded(level,x,z)
                ? net.minecraft.client.renderer.LightTexture.pack(0,15) : super.getLightColor(t);
        if (starter && age<12) {
            int glow=(int)(240*(1-(age+t)/12f));
            return (ambient&0xffff0000) | Math.max(ambient&0xffff,glow);
        }
        return SkyParticles.powderLight(ambient,age+t,true);
    }

    @Override public void render(VertexConsumer out,Camera camera,float partial) {
        float t=age+partial;
        float fraction=Mth.clamp(t/(trail!=null ? TRAIL_TICKS : lifetime),0,1);
        float opacity=density*(trail!=null ? trailOpacity(level.getGameTime()-trail.launchTick+partial,
                (float)(along/trail.length)) : 1-fraction*fraction);
        if (opacity<1/255f) return;
        Vec3 eye=camera.getPosition();
        float dx=(float)(Mth.lerp(partial,xo,x)-eye.x);
        float dy=(float)(Mth.lerp(partial,yo,y)-eye.y);
        float dz=(float)(Mth.lerp(partial,zo,z)-eye.z);
        float d2=dx*dx+dy*dy+dz*dz;
        float size=radius*(0.47f+0.58f*t/(t+3)+fraction*0.67f);
        if (trail!=null && VoxyView.active() && d2>128*128)
            size=Math.max(size,1.3f*SkyEffectView.pixelSize(Mth.sqrt(d2)));
        int half=d2<900 && age<90 ? 2 : d2<8100 && (trail!=null || age<240) ? 1 : 0;
        if (starter) {
            // SnAssets smoke clusters with one shared light sample and a distance budget.
            int slices=d2<32*32 ? 2 : d2<80*80 ? 1 : 0;
            int tint=(int)(255*rCol)<<16 | (int)(255*gCol)<<8 | (int)(255*bCol);
            SkyDust.volume(out,camera,sprite,dx,dy,dz,size,1,roll+t*spin,slices,opacity,tint,getLightColor(partial));
            return;
        }
        float thin=half>0 ? SmokeLoad.thin(t,d2,roll) : 0;
        if (GasSpace.clipper(level,eye,dx,dy,dz,size*1.45f)!=null) {
            int tint=(int)(255*rCol)<<16 | (int)(255*gCol)<<8 | (int)(255*bCol);
            SkyDust.volume(out,camera,sprite,dx,dy,dz,size,1,roll+t*spin,half,opacity,tint,getLightColor(partial),thin);
            return;
        }
        var look=camera.getLookVector();
        float middle=1;
        for (int layer=1;layer<=half;layer++) {
            float depth=layer/(half+0.65f);
            middle+=2*thin*(1-0.48f*depth*depth);
        }
        if (thin>=1) {
            opacity=Math.min(1,opacity*middle/(1+1.2f*half));
            middle=1;
            half=0;
        }
        for (int layer=half;layer>=-half;layer--) {
            float depth=layer/(half+0.65f);
            float offset=depth*size;
            quadSize=Mth.sqrt(1-depth*depth)*size;
            alpha=opacity*(layer==0 ? middle : (1-thin)*(1-0.48f*depth*depth))/(1+1.2f*half);
            if (alpha<1/255f) continue;
            rotation.set(camera.rotation()).rotateZ(roll+t*spin+0.37f*depth);
            renderRotatedQuad(out,rotation,dx+look.x*offset,dy+look.y*offset,dz+look.z*offset,partial);
        }
    }
}
