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
    static final int TRAIL_TICKS=20*20;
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
        hasPhysics=false;
        lifetime=30;
        roll=random.nextFloat()*Mth.TWO_PI;
        spin=(random.nextFloat()-0.5f)*0.12f;
        pickSprite(frames);
    }

    static void emit(Vec3 point,Vec3 motion,float size,int ticks,int color,float opacity) {
        var particle=Minecraft.getInstance().particleEngine.createParticle(KvnMod.PANTSIR_SMOKE.get(),
                point.x,point.y,point.z,motion.x,motion.y,motion.z);
        if (particle instanceof PantsirSmoke cloud) {
            cloud.radius=size;
            cloud.density=opacity;
            if (ticks==TRAIL_TICKS) {
                cloud.lifetime=ticks;
                cloud.gravity=-0.007f;
            } else cloud.lifetime=ticks+cloud.random.nextInt(6);
            cloud.setColor((color>>16&255)/255f,(color>>8&255)/255f,(color&255)/255f);
        }
    }

    @Override public ParticleRenderType getRenderType() { return SkyParticles.GAS; }
    @Override public AABB getRenderBoundingBox(float t) { return getBoundingBox().inflate(2*radius); }
    @Override public int getLightColor(float t) { return SkyParticles.powderLight(super.getLightColor(t),age+t,true); }

    @Override public void render(VertexConsumer out,Camera camera,float partial) {
        float t=age+partial;
        float fraction=Mth.clamp(t/lifetime,0,1);
        float opacity=density*(lifetime==TRAIL_TICKS ? 1-fraction*fraction*fraction*fraction : 1-fraction*fraction);
        if (opacity<0.1f) return;
        Vec3 eye=camera.getPosition();
        float dx=(float)(Mth.lerp(partial,xo,x)-eye.x);
        float dy=(float)(Mth.lerp(partial,yo,y)-eye.y);
        float dz=(float)(Mth.lerp(partial,zo,z)-eye.z);
        float d2=dx*dx+dy*dy+dz*dz;
        float size=radius*(0.47f+0.58f*t/(t+3)+fraction*0.67f);
        int half=d2<900 && age<90 ? 2 : d2<8100 && age<240 ? 1 : 0;
        var look=camera.getLookVector();
        for (int layer=half;layer>=-half;layer--) {
            float depth=layer/(half+0.65f);
            float offset=depth*size;
            quadSize=Mth.sqrt(1-depth*depth)*size;
            alpha=opacity*(1-0.48f*depth*depth)/(1+0.42f*half);
            if (alpha<0.1f) continue;
            rotation.set(camera.rotation()).rotateZ(roll+t*spin+0.37f*depth);
            renderRotatedQuad(out,rotation,dx+look.x*offset,dy+look.y*offset,dz+look.z*offset,partial);
        }
    }
}
