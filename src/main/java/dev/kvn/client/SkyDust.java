package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.SkyBurst.Kind;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.ArrayDeque;

/** Low, surface-bound haze left behind after the blast plume rises. */
final class SkyDust extends TextureSheetParticle {
    static final int DURATION=360;
    private static final int MAX_CLOUDS=24;
    private static final ArrayDeque<SkyDust> active=new ArrayDeque<>();
    private final ParticleRenderType sheet;
    private final Vec3 center,normal;
    private final Kind material;
    private final Quaternionf rotation=new Quaternionf();
    private final Puff[] puffs;
    private final boolean ground;
    private final float size,windX,windZ;
    private final BlockPos origin;
    private SkyEffectView.Sightline sightline;
    private int light, nextLight;
    private float previous,current,reinforcement;

    private record Puff(Vec3 offset, TextureAtlasSprite texture, float roll, float radius, float lift) {}

    static int tint(Kind kind) {
        return switch (kind) {
            case GLASS -> 0xc4c4c4;
            case STONE -> 0x999999;
            case SOIL -> 0x676767;
            case WOOD -> 0x424242;
            case METAL -> 0x232323;
            default -> 0;
        };
    }

    static boolean sameSurface(Vec3 delta, Vec3 normal, Vec3 otherNormal) {
        return delta.lengthSqr()<=4 && normal.dot(otherNormal)>0.90 && Math.abs(delta.dot(normal))<0.5;
    }

    static void emit(ClientLevel level, Vec3 point, Vec3 normal, Kind kind,
                     SpriteSet textures, ParticleRenderType sheet,float size) {
        if (tint(kind)==0) return;
        for (var it=active.descendingIterator();it.hasNext();) {
            var old=it.next();
            if (old.material!=kind || old.level!=level || old.size<size*.78f
                    || !sameSurface(point.subtract(old.center),normal,old.normal))
                continue;
            // Refresh the tail without restarting the expansion or flash.
            old.lifetime=old.age+DURATION;
            old.reinforcement=Math.min(1,old.reinforcement+0.24f);
            it.remove();
            active.addLast(old);
            return;
        }
        if (active.size()>=MAX_CLOUDS) active.removeFirst().remove();
        var dust=new SkyDust(level,point,normal,kind,textures,sheet,Mth.clamp(size,.6f,2.5f));
        active.addLast(dust);
        Minecraft.getInstance().particleEngine.add(dust);
    }

    private SkyDust(ClientLevel level, Vec3 point, Vec3 normal, Kind kind,
                    SpriteSet textures, ParticleRenderType sheet,float size) {
        super(level,point.x,point.y,point.z);
        this.size=size;
        ground=normal.y>.98 && (kind==Kind.SOIL || kind==Kind.STONE);
        puffs=new Puff[ground ? 28 : 8];
        float breeze=random.nextFloat()*Mth.TWO_PI;
        windX=.008f*Mth.cos(breeze);
        windZ=.008f*Mth.sin(breeze);
        center=point;
        origin=BlockPos.containing(point);
        this.normal=normal;
        this.sheet=sheet;
        material=kind;
        lifetime=DURATION;
        hasPhysics=false;
        alpha=0;
        float grey=(tint(kind)&255)/255f;
        setColor(grey,grey,grey);
        var u=normal.cross(Math.abs(normal.y)>0.9 ? new Vec3(1,0,0) : new Vec3(0,1,0)).normalize();
        var v=normal.cross(u);
        float angle=random.nextFloat()*Mth.TWO_PI;
        for (int i=0;i<puffs.length;i++) {
            if (ground) {
                // An expanding skirt and a few taller, independently lifting columns.
                boolean plume=i%4==1;
                float radius=i==0 ? 0 : plume ? .4f+1.9f*random.nextFloat() :
                        (i%3==0 ? 1.1f : 2.35f)+1.55f*random.nextFloat();
                float lift=plume ? 1.25f+1.35f*random.nextFloat() : .23f+.47f*random.nextFloat();
                var offset=new Vec3(Mth.cos(angle)*radius,random.nextFloat()*.22,Mth.sin(angle)*radius);
                // The first five sky_hit frames are SnAssets smoke clusters.
                puffs[i]=new Puff(offset,textures.get(random.nextInt(5),11),angle,
                        .78f+random.nextFloat()*.59f,lift);
                angle+=2.399963f;
                continue;
            }
            // Start at the impact and distribute the remaining lobes along
            // the struck face. Each prefix also covers the centre at range.
            boolean column=i==2 || i==4 || i==7;
            float radius=i==0 ? 0 : (column ? 0.23f : 0.57f)+random.nextFloat()*0.46f;
            var offset=u.scale(Mth.cos(angle)*radius).add(v.scale(Mth.sin(angle)*radius))
                    .add(normal.scale((column ? 0.45 : 0.08)+random.nextDouble()*0.32));
            puffs[i]=new Puff(offset,textures.get(random.nextInt(5),11),angle,
                    i==0 ? 1.22f : 0.76f+random.nextFloat()*0.37f,
                    (column ? 1.30f : 0.28f)+random.nextFloat()*0.72f);
            angle+=2.399963f;
        }
    }

    static void clear() { active.clear(); }

    @Override public void remove() {
        active.remove(this);
        super.remove();
    }

    static float density(int remaining) {
        float fraction=Mth.clamp(remaining/(float)DURATION,0,1);
        return (0.48f+0.23f*fraction)*(float)Mth.smoothstep(Math.min(1,fraction*6));
    }

    @Override public void tick() {
        if (++age>=lifetime) {
            remove();
            return;
        }
        previous=current;
        reinforcement*=0.98f;
        current=Math.min(current+(ground ? .16f : .075f),density(lifetime-age)*(1+0.19f*reinforcement));
    }

    @Override public ParticleRenderType getRenderType() { return sheet; }
    @Override public AABB getRenderBoundingBox(float partial) { return SkyEffectView.bounds(center,ground ? 10*size : 8); }
    @Override public int getLightColor(float partial) { return light; }

    static int detail(double range, ParticleStatus setting) {
        if (range>80 || setting==ParticleStatus.MINIMAL) return 2;
        return range>32 || setting==ParticleStatus.DECREASED ? 4 : 8;
    }

    @Override public void render(VertexConsumer out,Camera camera,float partial) {
        if (!isAlive()) return;
        float opacity=Mth.lerp(partial,previous,current);
        if (opacity<0.1f) return;
        Vec3 eye=camera.getPosition();
        double range=eye.distanceTo(center);
        float scale=SkyEffectView.depthScale(range);
        if (scale<1) {
            if (sightline==null) sightline=new SkyEffectView.Sightline();
            if (sightline.blocked(eye,center,range,scale)) return;
        }
        if (age>=nextLight) {
            light=VoxyView.loaded(level,origin.getX(),origin.getZ()) ? super.getLightColor(partial) : LightTexture.pack(0,15);
            nextLight=age+5;
        }
        float t=age+partial;
        float spread=t/(t+12);
        float rise=t/(t+74);
        float size=scale*Math.max(1,4f*Mth.sqrt(SkyOptics.zoom(partial))*SkyEffectView.pixelSize(range));
        float x=(float)(center.x-eye.x)*scale;
        float y=(float)(center.y-eye.y)*scale;
        float z=(float)(center.z-eye.z)*scale;
        int count=detail(range,Minecraft.getInstance().options.particles().get());
        if (active.size()>12 || t>240) count=Math.min(count,4);
        if (ground) {
            renderGround(out,camera,t,x,y,z,size*this.size,opacity,count);
            return;
        }
        float width=(0.52f+spread*0.84f+rise*0.58f)*size;
        float reach=(1.91f*spread+0.94f*rise)*size;
        setAlpha(opacity);
        for (int i=0;i<count;i++) {
            var puff=puffs[i];
            float cx=x+(float)puff.offset.x*reach;
            float cy=y+(float)puff.offset.y*reach+size*rise*puff.lift;
            float cz=z+(float)puff.offset.z*reach;
            quadSize=width*puff.radius;
            setSprite(puff.texture);
            rotation.set(camera.rotation()).rotateZ(puff.roll+rise*0.6f);
            renderRotatedQuad(out,rotation,cx,cy,cz,partial);
        }
    }

    private void renderGround(VertexConsumer out,Camera camera,float t,float x,float y,float z,
                              float unit,float opacity,int detail) {
        var look=camera.getLookVector();
        var up=camera.getUpVector();
        var left=camera.getLeftVector();
        int count=detail==8 ? puffs.length : detail==4 ? 16 : 9;
        int half=detail==8 && t<90 ? 2 : 1;
        float surge=1-(float)Math.exp(-t*.128f);
        float roll=t/(t+35);
        float settle=(float)Math.exp(-t/102);
        float spread=.07f+surge*.82f+roll*.42f;
        float fade=opacity*(.16f+.84f*(float)Math.exp(-t/113)+reinforcement*.32f);
        float density=fade*(count==9 ? 1.23f : count==16 ? .94f : .77f);
        float drift=t*roll;
        for (int i=0;i<count;i++) {
            Puff p=puffs[i];
            boolean plume=p.lift>1;
            float sway=roll*.32f*Mth.sin(t*.046f+p.roll);
            float cx=x+unit*((float)p.offset.x*spread+windX*drift+sway);
            float cy=y+unit*(.08f+(float)p.offset.y+surge*p.lift*(plume ? .48f+roll*1.72f : 1)*settle+.23f*roll);
            float cz=z+unit*((float)p.offset.z*spread+windZ*drift-sway*.6f);
            float w=unit*p.radius*(.17f+.89f*surge+1.27f*roll);
            float squash=plume ? .87f : .46f;
            int tint=material==Kind.SOIL ? 0xe1c8a1 : 0xc3b8a6;
            float shade=.86f+.12f*Mth.cos(p.roll);
            int rgb=((int)((tint>>16)*shade)<<16)|((int)((tint>>8&255)*shade)<<8)|(int)((tint&255)*shade);
            // Slice a sphere in depth, then compress along world Y so its
            // footprint stays horizontal as the observer orbits the blast.
            for (int k=-half;k<=half;k++) {
                float depth=k/(half+.63f);
                float q=1-depth*depth;
                int alpha=(int)(255*density*q/(1+half*1.25f));
                if (alpha<2) continue;
                float radius=w*Mth.sqrt(q);
                float spin=p.roll+t*.003f+depth*.27f;
                float co=radius*Mth.cos(spin),si=radius*Mth.sin(spin);
                float dz=w*depth;
                for (int j=0;j<4;j++) {
                    float a=j<2 ? 1 : -1;
                    float b=j==1 || j==2 ? 1 : -1;
                    float dx=a*co-b*si,dy=a*si+b*co;
                    out.addVertex(cx-left.x*dx+up.x*dy+look.x*dz,
                                    cy+(-left.y*dx+up.y*dy+look.y*dz)*squash,cz-left.z*dx+up.z*dy+look.z*dz)
                            .setUv(a>0 ? p.texture.getU1() : p.texture.getU0(),b>0 ? p.texture.getV0() : p.texture.getV1())
                            .setColor(alpha<<24|rgb).setLight(light);
                }
            }
        }
    }
}
