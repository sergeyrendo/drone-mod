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
import ru.player.firesystem.client.BlockFireClient;
import ru.player.firesystem.client.FireSites;
import ru.player.firesystem.client.particle.AttachedFlameParticle;

/** AFS controls each source and its lifetime. Adjacent sources share a continuous
 * field. Keep the pre-integrated atlas for thermal views and overflow. */
public final class FireFront extends TextureSheetParticle {
    private static final ResourceLocation FRONT = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"burn/front");
    private static final ResourceLocation VOLUME = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"burn/volume");
    private static final Long2ObjectOpenHashMap<FireFront> LIVE = new Long2ObjectOpenHashMap<>(256);
    Vec3 base;
    private boolean remote;
    boolean integrated;
    private static TextureAtlasSprite atlas, volume;
    private final long id;
    private final int phase;
    private final float scale;
    private AABB bounds;
    Vec3 direction, wind;
    float size, intensity, breadth;
    private int layers;
    private final float[] axes=new float[9];
    boolean wallX,wallZ;
    private int stale;

    static void stitch(TextureAtlas sheet) {
        if (!TextureAtlas.LOCATION_PARTICLES.equals(sheet.location())) return;
        LIVE.clear();
        FireVolume.reset();
        var sprite=sheet.getSprite(FRONT);
        atlas=FRONT.equals(sprite.contents().name()) ? sprite : null;
        var voxels=sheet.getSprite(VOLUME);
        volume=VOLUME.equals(voxels.contents().name()) ? voxels : null;
    }

    static void clear() {
        for (FireFront flame : LIVE.values()) flame.remove();
        LIVE.clear();
        FireVolume.reset();
    }

    public static void attach(int key, Vec3 base, Vec3 footprint, Vec3 axis, Vec3 bend,
                              float height, float heat, int planes, float blaze) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level==null || planes<1 || heat<=0.005f) return;
        // The fire update can be a few ticks behind a roof collapsing. Check
        // the actual face, including the 0.02 offset on wall and surface fires.
        if (VoxyView.loaded(level,base.x,base.z) && !supported(level,base,footprint)) return;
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
        f.layers=planes;
        f.wallX=footprint.y>0 && footprint.x<0.1;
        f.wallZ=footprint.y>0 && footprint.z<0.1;
    }

    private static boolean supported(ClientLevel level,Vec3 base,Vec3 footprint) {
        var p=BlockPos.containing(base);
        if (!level.getBlockState(p).isAir()) return true;
        if (footprint.y<=0) return !level.getBlockState(BlockPos.containing(base.x,base.y-.06,base.z)).isAir();
        if (footprint.x<.1) return !level.getBlockState(p.east()).isAir() || !level.getBlockState(p.west()).isAir();
        return !level.getBlockState(p.north()).isAir() || !level.getBlockState(p.south()).isAir();
    }

    private FireFront(ClientLevel level,long id,Vec3 base) {
        super(level,base.x,base.y,base.z);
        this.id=id;
        this.base=base;
        phase=Long.hashCode(id) & 255;
        scale=0.91f+((phase>>3)&15)*0.012f;
        hasPhysics=false;
        bounds=new AABB(x-2.8,y-1.3,z-2.8,x+2.8,y+4,z+2.8);
        setSprite(atlas);
        FireClientHooks.get().flameCreated(this,()->this.base,level);
    }

    @Override public void tick() {
        age++;
        if (++stale>5) {
            remove();
            LIVE.remove(id,this);
        }
    }

    public static void connect(Vec3 eye) {
        var mc=Minecraft.getInstance();
        if (eye==null || mc.level==null || mc.isPaused()) return;
        if (VoxyView.active() && atlas!=null) {
            for (var site:FireSites.far(eye,20)) {
                if (site.pos().distanceToSqr(eye)>dev.kvn.SkyBurst.VIEW_RANGE*dev.kvn.SkyBurst.VIEW_RANGE) continue;
                // AFS reports a weighted centre per 8x8x8 region. Prefer real
                // faces when the camera receives both representations.
                boolean detailed=false;
                for (var f:LIVE.values()) {
                    if (!f.remote && f.stale<=1 && f.base.distanceToSqr(site.pos())<36) {
                        detailed=true;
                        break;
                    }
                }
                if (!detailed) distant(mc,site);
            }
        }
        FireVolume.collect(LIVE.values(),eye);
    }

    private static void distant(Minecraft mc,FireSites.Site site) {
        var pos=site.pos().add(0,-.48,0);
        long group=BlockPos.asLong(Mth.floor(pos.x)>>3,Mth.floor(pos.y)>>3,Mth.floor(pos.z)>>3);
        long key=group^0x6253B8A93228E5F1L;
        var f=LIVE.get(key);
        if (f==null || !f.isAlive() || f.level!=mc.level) {
            f=new FireFront(mc.level,key,pos);
            f.remote=true;
            LIVE.put(key,f);
            mc.particleEngine.add(f);
        }
        f.stale=0;
        Vec3 next=f.base.lerp(pos,.18);
        f.bounds=f.bounds.move(next.subtract(f.base));
        f.base=next;
        f.setPos(next.x,next.y,next.z);
        f.direction=new Vec3(0,1,0);
        f.wind=BlockFireClient.wind().scale(.42);
        float root=Mth.sqrt(site.power());
        float heat=Math.min(1,site.power());
        float height=FireDetail.flameHeight(.5f+.73f*Math.min(2,root),heat);
        f.size=f.age==0 ? height : Mth.lerp(.2f,f.size,height);
        f.breadth=Math.min(1.86f,.8f+root*.3f);
        f.intensity=Mth.lerp(.35f,f.intensity,heat);
        f.layers=4;
    }

    float opacity(float partial) {
        float fade=Math.min(1,(age+partial)*.28f)*Math.min(1,(6-stale-partial)*.25f);
        return Math.max(0,fade*Math.min(1,intensity*2.6f));
    }

    @Override public AABB getRenderBoundingBox(float partial) { return bounds; }
    @Override public ParticleRenderType getRenderType() { return SkyParticles.GAS; }
    @Override public int getLightColor(float partial) { return LightTexture.FULL_BRIGHT; }

    @Override public void render(VertexConsumer out, Camera camera, float partial) {
        FireClientHooks hooks=FireClientHooks.get();
        if (integrated || !hooks.drawFlame(this)) return;
        float time=age+partial;
        float opacity=opacity(partial);
        if (opacity<=0.015f) return;
        Vec3 eye=camera.getPosition();
        float px=(float)(x-eye.x), py=(float)(y-eye.y), pz=(float)(z-eye.z);
        float wave=time*(0.24f+0.013f*(phase&7))+phase;
        float h=size*scale*(1+0.055f*Mth.sin(wave)+0.03f*Mth.sin(wave*2.3f));
        float w=breadth*Math.min(1.78f,1.12f+0.38f*h)*(.91f+.09f*intensity);
        float flicker=Mth.sin(((level.getGameTime()%24000)+partial)*.23f+(float)(x*1.17+z*.85));
        h*=1+.09f*flicker;
        float dx=(float)(direction.x+wind.x*0.57)+0.073f*Mth.sin(wave*0.72f);
        float dy=(float)direction.y;
        float dz=(float)(direction.z+wind.z*0.57)+0.061f*Mth.cos(wave*0.81f);
        if (wallX || wallZ) py-=0.27f;
        boolean thermal=hooks.thermalFlame();
        if (thermal) hooks.thermalColour(this,intensity);
        float red=thermal ? rCol : 1;
        float green=thermal ? gCol : 0.68f+0.32f*intensity;
        float blue=thermal ? bCol : 0.31f+0.55f*intensity;
        float animation=time*(0.78f+0.032f*(phase&7))+phase;
        if (volume!=null && layers>=2) {
            float wx=wallX ? w*0.55f : w, wz=wallZ ? w*0.55f : w;
            float vx=dx*h, vy=dy*h, vz=dz*h;
            if (wallX) px+=Math.signum((float)direction.x)*wx*0.20f;
            if (wallZ) pz+=Math.signum((float)direction.z)*wz*0.20f;
            axes[0]=wx; axes[1]=0; axes[2]=0;
            axes[3]=vx; axes[4]=vy; axes[5]=vz;
            axes[6]=0; axes[7]=0; axes[8]=wz;
            // Under a low ceiling rotate the entire column out of the wall.
            if (dy<0.60f) {
                float k=Mth.invSqrt(dx*dx+dz*dz+0.0001f);
                axes[0]=dz*k*wx; axes[2]=-dx*k*wx;
                axes[6]=-dx*k*dy*wz; axes[7]=(dx*dx+dz*dz)*k*wz; axes[8]=-dz*k*dy*wz;
            }
            volume(out,(int)animation%24,px+vx*0.5f,py+vy*0.5f,pz+vz*0.5f,red,green,blue,opacity);
            return;
        }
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
        int frame=(int)animation&31;
        quad(out,frame,px,py-0.045f,pz,dx*h,dy*h,dz*h,rx*w,ry*w,rz*w,red,green,blue,opacity);
    }

    private void volume(VertexConsumer out,int frame,float x,float y,float z,
                        float red,float green,float blue,float alpha) {
        float best=-1, facing=0;
        int axis=0;
        for (int a=0;a<3;a++) {
            int u=(a+1)%3*3,v=(a+2)%3*3;
            float nx=axes[u+1]*axes[v+2]-axes[u+2]*axes[v+1];
            float ny=axes[u+2]*axes[v]-axes[u]*axes[v+2];
            float nz=axes[u]*axes[v+1]-axes[u+1]*axes[v];
            float dot=-(x*nx+y*ny+z*nz);
            float score=dot*dot/(nx*nx+ny*ny+nz*nz+1e-8f);
            if (score>best) { axis=a; best=score; facing=dot; }
        }
        int u=(axis+1)%3*3,v=(axis+2)%3*3,a=axis*3;
        float ux=axes[u]*0.5f,uy=axes[u+1]*0.5f,uz=axes[u+2]*0.5f;
        float vx=axes[v]*0.5f,vy=axes[v+1]*0.5f,vz=axes[v+2]*0.5f;
        float v0=volume.getV((frame+0.021f)/24), v1=volume.getV((frame+0.979f)/24);
        int step=8/layers;
        for (int i=0;i<layers;i++) {
            int index=facing>0 ? i : layers-1-i;
            int slice=index*step+(index<layers/2 ? step/2 : (step-1)/2);
            float f=(slice+0.5f)/8-0.5f;
            float cx=x+axes[a]*f,cy=y+axes[a+1]*f,cz=z+axes[a+2]*f;
            float tile=axis*8+slice;
            float u0=volume.getU((tile+0.021f)/24),u1=volume.getU((tile+0.979f)/24);
            if (facing<0) {
                vertex(out,cx-ux-vx,cy-uy-vy,cz-uz-vz,u0,v1,red,green,blue,alpha);
                vertex(out,cx-ux+vx,cy-uy+vy,cz-uz+vz,u0,v0,red,green,blue,alpha);
                vertex(out,cx+ux+vx,cy+uy+vy,cz+uz+vz,u1,v0,red,green,blue,alpha);
                vertex(out,cx+ux-vx,cy+uy-vy,cz+uz-vz,u1,v1,red,green,blue,alpha);
            } else {
                vertex(out,cx-ux-vx,cy-uy-vy,cz-uz-vz,u0,v1,red,green,blue,alpha);
                vertex(out,cx+ux-vx,cy+uy-vy,cz+uz-vz,u1,v1,red,green,blue,alpha);
                vertex(out,cx+ux+vx,cy+uy+vy,cz+uz+vz,u1,v0,red,green,blue,alpha);
                vertex(out,cx-ux+vx,cy-uy+vy,cz-uz+vz,u0,v0,red,green,blue,alpha);
            }
        }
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
