package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.KvnMod;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ru.player.firesystem.api.client.FireClientHooks;
import ru.player.firesystem.client.particle.AttachedFlameParticle;

/** One persistent particle per burning face. All tongues share the particle atlas
 * and the existing translucent pass. Only nearby faces need a second plane. */
public final class FireFront extends TextureSheetParticle {
    private static final ResourceLocation FRONT = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"burn/front");
    private static final Long2ObjectOpenHashMap<FireFront> LIVE = new Long2ObjectOpenHashMap<>(256);
    private static TextureAtlasSprite atlas;
    private final long id;
    private final int phase;
    private final float scale;
    private final AABB bounds;
    private Vec3 direction, wind;
    private float size, intensity, breadth, second;
    private int stale;

    static void stitch(TextureAtlas sheet) {
        if (!TextureAtlas.LOCATION_PARTICLES.equals(sheet.location())) return;
        LIVE.clear();
        var sprite=sheet.getSprite(FRONT);
        atlas=FRONT.equals(sprite.contents().name()) ? sprite : null;
    }

    static void clear() {
        for (FireFront flame : LIVE.values()) flame.remove();
        LIVE.clear();
    }

    public static void attach(int key, Vec3 base, Vec3 footprint, Vec3 axis, Vec3 bend,
                              float height, float heat, int planes, float blaze) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level==null || planes<1 || heat<=0.005f) return;
        if (atlas==null) {
            AttachedFlameParticle.attachFire(key,base,footprint,axis,bend,height,heat,planes,blaze);
            return;
        }
        long id=BlockPos.asLong(Mth.floor(base.x),Mth.floor(base.y),Mth.floor(base.z))
                ^ Integer.toUnsignedLong(key)*0x9E3779B97F4A7C15L;
        FireFront f=LIVE.get(id);
        if (f==null || !f.isAlive() || f.level!=level) {
            f=new FireFront(level,id,base);
            LIVE.put(id,f);
            mc.particleEngine.add(f);
        }
        f.stale=0;
        f.direction=axis;
        f.wind=bend;
        float target=FireDetail.flameHeight(height,heat);
        f.size=f.age==0 ? target : Mth.lerp(0.32f,f.size,target);
        f.intensity=Mth.lerp(0.45f,f.intensity,Math.min(1,heat*1.14f));
        f.breadth=(footprint.y>0 ? 0.82f : 1f) + blaze*0.19f;
        f.second=Mth.lerp(0.36f,f.second,planes>1 ? 1 : 0);
    }

    private FireFront(ClientLevel level,long id,Vec3 base) {
        super(level,base.x,base.y,base.z);
        this.id=id;
        phase=Long.hashCode(id) & 255;
        scale=0.91f+((phase>>3)&15)*0.012f;
        hasPhysics=false;
        bounds=new AABB(x-2.8,y-1.3,z-2.8,x+2.8,y+4,z+2.8);
        setSprite(atlas);
        FireClientHooks.get().flameCreated(this,()->base,level);
    }

    @Override public void tick() {
        age++;
        if (++stale>5) {
            remove();
            LIVE.remove(id,this);
        }
    }

    @Override public AABB getRenderBoundingBox(float partial) { return bounds; }
    @Override public ParticleRenderType getRenderType() { return SkyParticles.GAS; }
    @Override public int getLightColor(float partial) { return LightTexture.FULL_BRIGHT; }

    @Override public void render(VertexConsumer out, Camera camera, float partial) {
        FireClientHooks hooks=FireClientHooks.get();
        if (!hooks.drawFlame(this)) return;
        float time=age+partial;
        float fade=Math.min(1,time*0.28f)*Math.min(1,(6-stale-partial)*0.25f);
        float opacity=fade*Math.min(1,intensity*2.6f);
        if (opacity<=0.015f) return;
        Vec3 eye=camera.getPosition();
        float px=(float)(x-eye.x), py=(float)(y-eye.y), pz=(float)(z-eye.z);
        float wave=time*(0.24f+0.013f*(phase&7))+phase;
        float h=size*scale*(1+0.055f*Mth.sin(wave)+0.03f*Mth.sin(wave*2.3f));
        float w=breadth*Math.min(1.56f,0.55f+0.46f*h)*(0.7f+0.3f*intensity);
        float dx=(float)(direction.x+wind.x*0.57)+0.073f*Mth.sin(wave*0.72f);
        float dy=(float)direction.y;
        float dz=(float)(direction.z+wind.z*0.57)+0.061f*Mth.cos(wave*0.81f);
        // The foot never slides with the camera. The long edge follows the
        // draft from AFS, including sideways flames under a ceiling.
        float rx=dy*pz-dz*py, ry=dz*px-dx*pz, rz=dx*py-dy*px;
        float length=rx*rx+ry*ry+rz*rz;
        if (length>0.00001f) {
            float k=Mth.invSqrt(length);
            rx*=k; ry*=k; rz*=k;
        } else {
            rx=camera.getLeftVector().x(); ry=camera.getLeftVector().y(); rz=camera.getLeftVector().z();
        }
        // Keep the base horizontal for wall and floor fires.
        if (dy>0.7f) {
            float planar=rx*rx+rz*rz;
            if (planar>0.01f) {
                float k=Mth.invSqrt(planar);
                rx*=k; ry=0; rz*=k;
            }
        }
        boolean thermal=hooks.thermalFlame();
        if (thermal) hooks.thermalColour(this,intensity);
        float red=thermal ? rCol : 1;
        float green=thermal ? gCol : 0.59f+0.41f*intensity;
        float blue=thermal ? bCol : 0.33f+0.67f*intensity;
        int frame=((int)(time*(0.84f+0.037f*(phase&7)))+phase)&31;
        quad(out,frame,px,py-0.045f,pz,dx*h,dy*h,dz*h,rx*w,ry*w,rz*w,red,green,blue,opacity);
        if (second*opacity<0.055f) return;
        float sign=(phase&1)==0 ? 1 : -1;
        float offset=sign*0.18f;
        float h2=h*(1.06f+0.12f*Mth.cos(wave*0.89f));
        // Tilt the narrow fork across the first one, with independent phase and motion.
        float sx=0.58f*rx+sign*0.80f*(dy*rz-dz*ry);
        float sy=0.58f*ry+sign*0.80f*(dz*rx-dx*rz);
        float sz=0.58f*rz+sign*0.80f*(dx*ry-dy*rx);
        quad(out,32+((frame+13+(phase&7))&31),px+offset*rx,py-0.025f,pz+offset*rz,
                (dx-0.1f*rz*sign)*h2,dy*h2,(dz+0.1f*rx*sign)*h2,
                sx*w,sy*w,sz*w,red,green,blue,second*opacity*0.94f);
    }

    private void quad(VertexConsumer out,int frame,float x,float y,float z,float dx,float dy,float dz,
                      float sx,float sy,float sz,float red,float green,float blue,float opacity) {
        float u=(frame&7)*0.125f, v=(frame>>3)*0.125f;
        // A half-texel inset keeps adjacent frames out of the sample footprint.
        float u0=sprite.getU(u+0.001953125f), u1=sprite.getU(u+0.123046875f);
        float v0=sprite.getV(v+0.001953125f), v1=sprite.getV(v+0.123046875f);
        if ((phase&2)!=0) { float swap=u0; u0=u1; u1=swap; }
        float ax=sx*0.5f, ay=sy*0.5f, az=sz*0.5f;
        vertex(out,x-ax,y-ay,z-az,u0,v1,red,green,blue,opacity);
        vertex(out,x+dx-ax,y+dy-ay,z+dz-az,u0,v0,red,green,blue,opacity);
        vertex(out,x+dx+ax,y+dy+ay,z+dz+az,u1,v0,red,green,blue,opacity);
        vertex(out,x+ax,y+ay,z+az,u1,v1,red,green,blue,opacity);
    }

    private static void vertex(VertexConsumer out,float x,float y,float z,float u,float v,
                               float red,float green,float blue,float opacity) {
        out.addVertex(x,y,z).setUv(u,v).setColor(red,green,blue,opacity).setLight(LightTexture.FULL_BRIGHT);
    }
}
