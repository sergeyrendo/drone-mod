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
    private final Puff[] puffs=new Puff[8];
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
                     SpriteSet textures, ParticleRenderType sheet) {
        if (tint(kind)==0) return;
        for (var it=active.descendingIterator();it.hasNext();) {
            var old=it.next();
            if (old.material!=kind || old.level!=level || !sameSurface(point.subtract(old.center),normal,old.normal))
                continue;
            // Refresh the tail without restarting the expansion or flash.
            old.lifetime=old.age+DURATION;
            old.reinforcement=Math.min(1,old.reinforcement+0.24f);
            it.remove();
            active.addLast(old);
            return;
        }
        if (active.size()>=MAX_CLOUDS) active.removeFirst().remove();
        var dust=new SkyDust(level,point,normal,kind,textures,sheet);
        active.addLast(dust);
        Minecraft.getInstance().particleEngine.add(dust);
    }

    private SkyDust(ClientLevel level, Vec3 point, Vec3 normal, Kind kind,
                    SpriteSet textures, ParticleRenderType sheet) {
        super(level,point.x,point.y,point.z);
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
        current=Math.min(current+0.075f,density(lifetime-age)*(1+0.19f*reinforcement));
    }

    @Override public ParticleRenderType getRenderType() { return sheet; }
    @Override public AABB getRenderBoundingBox(float partial) { return SkyEffectView.bounds(center,8); }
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
            light=level.hasChunkAt(origin) ? super.getLightColor(partial) : LightTexture.pack(0,15);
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
}
