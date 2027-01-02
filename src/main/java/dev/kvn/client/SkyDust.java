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
    private final org.joml.Vector3f axis=new org.joml.Vector3f();
    private final Puff[] puffs;
    private final BlastFlow[] flow;
    private final Front[] front;
    private final float waveSize;
    private final PlumeDeck.Card style;
    private final boolean ground;
    private final float size;
    private final BlockPos origin;
    private SkyEffectView.Sightline sightline;
    private int light, nextLight;
    private float previous,current,reinforcement;

    private record Puff(Vec3 offset, TextureAtlasSprite texture, float roll, float radius, float lift,
                        TextureAtlasSprite grains) {}
    private record Front(BlastFlow path,float angle,float reach,int stop) {}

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

    static boolean mergeDust(boolean ground,int age) { return !ground || age<=4; }

    static int frontCount(double range,float energy,ParticleStatus quality) {
        if (quality==ParticleStatus.MINIMAL || range>dev.kvn.SkyBurst.VIEW_RANGE) return 0;
        // Distant impacts still move in world space. Use fewer distinct
        // trajectories when their projected spacing falls below a pixel.
        int full=energy>=1 ? (range>84 ? 24 : 48) : (range>84 ? 10 : 16);
        return FireDetail.budget(quality,full);
    }

    static void emit(ClientLevel level, Vec3 point, Vec3 normal, Kind kind,
                     SpriteSet textures, ParticleRenderType sheet,float size,float waveSize) {
        if (tint(kind)==0) return;
        for (var it=active.descendingIterator();it.hasNext();) {
            var old=it.next();
            if (old.material!=kind || old.level!=level || old.size<size*.78f
                    || !sameSurface(point.subtract(old.center),normal,old.normal))
                continue;
            if (!mergeDust(old.ground,old.age)) {
                // A second strike at the same spot draws a fresh dust pattern.
                // Only merge the near-simultaneous rounds of a single salvo.
                old.lifetime=Math.min(old.lifetime,old.age+48);
                continue;
            }
            // Refresh the tail without restarting the expansion or flash.
            old.lifetime=old.age+DURATION;
            old.reinforcement=Math.min(1,old.reinforcement+0.24f);
            it.remove();
            active.addLast(old);
            return;
        }
        if (active.size()>=MAX_CLOUDS) active.removeFirst().remove();
        var dust=new SkyDust(level,point,normal,kind,textures,sheet,Mth.clamp(size,.6f,2.5f),waveSize);
        active.addLast(dust);
        Minecraft.getInstance().particleEngine.add(dust);
    }

    private SkyDust(ClientLevel level, Vec3 point, Vec3 normal, Kind kind,
                    SpriteSet textures, ParticleRenderType sheet,float size,float waveSize) {
        super(level,point.x,point.y,point.z);
        this.size=size;
        style=PlumeDeck.DUST.draw(random);
        var shape=style.shape();
        ground=normal.y>.98 && (kind==Kind.SOIL || kind==Kind.STONE);
        puffs=new Puff[ground ? 28 : 8];
        flow=ground ? new BlastFlow[puffs.length] : null;
        this.waveSize=waveSize;
        var mc=Minecraft.getInstance();
        int rays=ground && active.size()<12 ? frontCount(SkyEffectView.range(mc,point),
                waveSize,mc.options.particles().get()) : 0;
        front=new Front[rays];
        float start=random.nextFloat()*Mth.TWO_PI;
        for (int i=0;i<rays;i++) {
            float a=start+Mth.TWO_PI*(i+random.nextFloat()*.55f)/rays;
            int stop=2+random.nextInt(FireDetail.waveTicks(waveSize)-2);
            front[i]=new Front(new BlastFlow(point,i%2==0),a,.8f+.17f*random.nextFloat(),stop);
        }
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
        float axis=angle;
        for (int i=0;i<puffs.length;i++) {
            if (ground) {
                flow[i]=new BlastFlow(point,(i&1)==0);
                // An expanding skirt and a few taller, independently lifting columns.
                boolean plume=i%4==1;
                float radius=i==0 ? 0 : plume ? .4f+1.9f*random.nextFloat() :
                        (i%3==0 ? 1.1f : 2.35f)+1.55f*random.nextFloat();
                float lift=plume ? 1.25f+1.35f*random.nextFloat() : .23f+.47f*random.nextFloat();
                float reach=shape.forks()==0 ? 1 : 1+.32f*Mth.cos(shape.forks()*(angle-axis));
                float r=radius*shape.spread()*reach;
                var offset=new Vec3(Mth.cos(angle)*r+radius*shape.bias()*Mth.cos(axis),random.nextFloat()*.22,
                        Mth.sin(angle)*r+radius*shape.bias()*Mth.sin(axis));
                // The first five sky_hit frames are SnAssets smoke clusters.
                var grains=i%3==0 ? textures.get(kind==Kind.SOIL ? 25+random.nextInt(3) : 12+random.nextInt(12),
                        PlumeDeck.LAST_FRAME) : null;
                puffs[i]=new Puff(offset,textures.get(random.nextInt(5),PlumeDeck.LAST_FRAME),angle,
                        (.78f+random.nextFloat()*.59f)*shape.width(),lift*shape.height(),grains);
                angle+=2.399963f;
                continue;
            }
            // Start at the impact and distribute the remaining lobes along
            // the struck face. Each prefix also covers the centre at range.
            boolean column=i==2 || i==4 || i==7;
            float radius=i==0 ? 0 : (column ? 0.23f : 0.57f)+random.nextFloat()*0.46f;
            var offset=u.scale(Mth.cos(angle)*radius).add(v.scale(Mth.sin(angle)*radius))
                    .add(normal.scale((column ? 0.45 : 0.08)+random.nextDouble()*0.32));
            puffs[i]=new Puff(offset.scale(shape.spread()),textures.get(random.nextInt(5),PlumeDeck.LAST_FRAME),angle,
                    (i==0 ? 1.22f : 0.76f+random.nextFloat()*0.37f)*shape.width(),
                    ((column ? 1.30f : 0.28f)+random.nextFloat()*0.72f)*shape.height(),null);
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
        if (ground) {
            // Dust briefly follows the front, peels off in patches and settles.
            // The same terrain sweep as the slower skirt stops it at walls.
            if (age<=FireDetail.waveTicks(waveSize)) {
                float advance=FireDetail.waveRadius(age,waveSize)-FireDetail.waveRadius(age-1,waveSize);
                for (var f:front) {
                    if (age>f.stop) continue;
                    float step=advance*f.reach;
                    f.path.ground(level,Mth.cos(f.angle)*step,Mth.sin(f.angle)*step,age);
                }
            }
            var wind=BlastFlow.wind().scale(.45*style.finish().drift()*age/(age+35));
            float step=(spread(age)-spread(age-1))*size;
            for (int i=0;i<flow.length;i++) {
                var offset=puffs[i].offset;
                flow[i].ground(level,offset.x*step+wind.x,offset.z*step+wind.z,age);
            }
        }
    }

    private static float spread(float t) {
        return .89f*(1-(float)Math.exp(-t*.128f))+.42f*t/(t+35);
    }

    @Override public ParticleRenderType getRenderType() { return sheet; }
    @Override public AABB getRenderBoundingBox(float partial) {
        return SkyEffectView.bounds(center,ground ? Math.max(10*size,12*waveSize) : 8);
    }
    @Override public int getLightColor(float partial) { return light; }

    static int detail(double range, ParticleStatus setting) {
        if (range>80 || setting==ParticleStatus.MINIMAL) return 2;
        return range>32 || setting==ParticleStatus.DECREASED ? 4 : 8;
    }

    @Override public void render(VertexConsumer out,Camera camera,float partial) {
        if (!isAlive()) return;
        float opacity=Mth.lerp(partial,previous,current)*FireDetail.debrisFade(age+partial);
        if (opacity<0.005f) return;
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
        float size=scale*Math.max(1,4f*SkyEffectView.footprint(range));
        float x=(float)(center.x-eye.x)*scale;
        float y=(float)(center.y-eye.y)*scale;
        float z=(float)(center.z-eye.z)*scale;
        int count=detail(range,Minecraft.getInstance().options.particles().get());
        if (active.size()>12 || t>240) count=Math.min(count,4);
        if (ground) {
            float screenScale=FireDetail.waveScale(waveSize,SkyEffectView.pixelSize(range))/waveSize;
            renderGround(out,camera,t,x,y,z,size*this.size,opacity,count,scale*screenScale);
            return;
        }
        // Wall dust from an airframe hit falls out quickly. The rising
        // combustion plume has its own lifetime and should remain visible.
        if (this.size>1.7f && normal.y<.75) {
            opacity*=.84f*(float)Math.exp(-(t-1)/25);
            if (opacity<.006f) return;
            y-=size*.00055f*t*t;
        }
        float width=(0.52f+spread*0.84f+rise*0.58f)*size;
        float reach=(1.91f*spread+0.94f*rise)*size;
        setAlpha(opacity);
        // All of the initial dust jets originate on the struck face. Use
        // that side of the wall even when an offset reaches the next room.
        var clip=scale<1 ? null : GasSpace.clipper(level,eye,x,(float)(center.y-eye.y),z,8*size);
        if (clip!=null && clip.sealed()) return;
        int color=(int)(opacity*255)<<24 | (int)(255*rCol)<<16 | (int)(255*gCol)<<8 | (int)(255*bCol);
        for (int i=0;i<count;i++) {
            var puff=puffs[i];
            float cx=x+(float)puff.offset.x*reach;
            float cy=y+(float)puff.offset.y*reach+size*rise*puff.lift;
            float cz=z+(float)puff.offset.z*reach;
            quadSize=width*puff.radius;
            setSprite(puff.texture);
            rotation.set(camera.rotation()).rotateZ(puff.roll+rise*0.6f);
            if (clip!=null) {
                for (int j=0;j<4;j++) {
                    float u=j<2 ? 1 : 0,v=j==1 || j==2 ? 0 : 1;
                    axis.set(2*u-1,1-2*v,0).rotate(rotation).mul(quadSize);
                    clip.corner(j,cx+axis.x,cy+axis.y,cz+axis.z,u,v);
                }
                clip.emit(out,puff.texture,color,light);
                continue;
            }
            renderRotatedQuad(out,rotation,cx,cy,cz,partial);
        }
    }

    private void renderGround(VertexConsumer out,Camera camera,float t,float x,float y,float z,
                              float unit,float opacity,int detail,float waveUnit) {
        if (front.length>0 && t<FireDetail.waveTicks(waveSize)+10) {
            int color=material==Kind.SOIL ? style.finish().soil() : style.finish().stone();
            int flash=LightTexture.pack(Math.max(LightTexture.block(light),
                    Math.round(15*FireDetail.waveGain(t,waveSize))),LightTexture.sky(light));
            for (int i=0;i<front.length;i++) {
                var f=front[i];
                float rest=Math.max(0,t-f.stop);
                if (rest>=10) continue;
                Vec3 at=(age>f.stop ? f.path.position : f.path.previous.lerp(f.path.position,t-age)).subtract(center);
                var puff=puffs[i%puffs.length];
                float width=(.44f+.57f*waveSize)*puff.radius*(.66f+.35f*t/(t+2)+rest*.08f)*waveUnit;
                float density=(.24f+.25f*(float)puff.offset.y)*FireDetail.debrisFade(t)*(1-rest*.1f);
                if (detail==2) { width*=1.55f; density*=1.44f; }
                float lift=width*(.10f+.038f*rest);
                volume(out,camera,puff.texture,x+waveUnit*(float)at.x,y+waveUnit*(float)at.y+lift,
                        z+waveUnit*(float)at.z,width,.16f+.035f*rest,f.angle+t*.04f,1,density,color,flash);
            }
        }
        int count=detail==8 ? puffs.length : detail==4 ? 16 : 9;
        int half=detail==8 && t<90 ? 2 : 1;
        float surge=1-(float)Math.exp(-t*.128f);
        float roll=t/(t+35);
        float settle=(float)Math.exp(-t/(102*style.finish().cooling()));
        float fade=opacity*style.finish().density()*(.16f+.84f*(float)Math.exp(-t/113)+reinforcement*.32f);
        float density=fade*(count==9 ? 1.23f : count==16 ? .94f : .77f);
        for (int i=0;i<count;i++) {
            Puff p=puffs[i];
            boolean plume=p.lift>1;
            var at=flow[i].previous.lerp(flow[i].position,t-age).subtract(center);
            float cx=x+unit*(float)at.x/size;
            float cy=y+unit*((float)at.y/size+.08f+(float)p.offset.y+surge*p.lift*(plume ? .48f+roll*1.72f : 1)*settle+.23f*roll);
            float cz=z+unit*(float)at.z/size;
            float w=unit*p.radius*(.17f+.89f*surge+1.27f*roll);
            float squash=plume ? .87f : .46f;
            int tint=material==Kind.SOIL ? style.finish().soil() : style.finish().stone();
            float shade=.86f+.12f*Mth.cos(p.roll);
            int rgb=((int)((tint>>16)*shade)<<16)|((int)((tint>>8&255)*shade)<<8)|(int)((tint&255)*shade);
            float spin=p.roll+t*.003f*style.shape().spin();
            volume(out,camera,p.texture,cx,cy,cz,w,squash,spin,half,density,rgb,light,
                    SmokeLoad.thin(t,x*x+y*y+z*z,p.roll));
            if (p.grains!=null && detail>2 && t<30)
                volume(out,camera,p.grains,cx,cy,cz,w*.62f,squash,spin,1,density*.46f*(1-t/30),rgb,light);
        }
    }

    // Slice a sphere in depth, then compress along world Y so its
    // footprint stays horizontal as the observer orbits the blast.
    static void volume(VertexConsumer out,Camera camera,TextureAtlasSprite texture,float cx,float cy,float cz,
                       float w,float squash,float roll,int half,float density,int rgb,int light) {
        volume(out,camera,texture,cx,cy,cz,w,squash,roll,half,density,rgb,light,0);
    }

    // Thin takes slices away without a jump in opacity. Of five the outer pair
    // fades into the rest. Of three the middle one fades while the other two
    // close in, which keeps the soft rim that a single card would lose.
    static void volume(VertexConsumer out,Camera camera,TextureAtlasSprite texture,float cx,float cy,float cz,
                       float w,float squash,float roll,int half,float density,int rgb,int light,float thin) {
        float inner=1,outer=1,rim=half/(half+.63f);
        if (thin>0 && half==1) {
            float sum=3-2*rim*rim;
            rim=Mth.lerp(thin,rim,.34f);
            inner=1-thin;
            outer=(sum-inner)/(2*(1-rim*rim));
        } else if (thin>0 && half>1) {
            float rest=1;
            for (int k=1;k<half;k++) rest+=2*(1-k*k/((half+.63f)*(half+.63f)));
            inner=1+thin*2*(1-rim*rim)/rest;
            outer=1-thin;
        }
        var look=camera.getLookVector();
        var up=camera.getUpVector();
        var left=camera.getLeftVector();
        var clip=GasSpace.clipper(Minecraft.getInstance().level,camera.getPosition(),cx,cy,cz,
                1.45f*w*Math.max(1,squash));
        if (clip!=null && clip.sealed()) return;
        for (int k=-half;k<=half;k++) {
            boolean edge=half>0 && Math.abs(k)==half;
            float depth=edge ? Math.signum(k)*rim : k/(half+.63f);
            float q=1-depth*depth;
            float share=edge ? outer : inner;
            int alpha=Math.min(255,(int)(255*density*q*share/(1+half*1.25f)));
            if (alpha<2) continue;
            float radius=w*Mth.sqrt(q);
            float spin=roll+depth*.27f;
            float co=radius*Mth.cos(spin),si=radius*Mth.sin(spin);
            float dz=w*depth;
            for (int j=0;j<4;j++) {
                float a=j<2 ? 1 : -1;
                float b=j==1 || j==2 ? 1 : -1;
                float dx=a*co-b*si,dy=a*si+b*co;
                float x=cx-left.x*dx+up.x*dy+look.x*dz;
                float y=cy+(-left.y*dx+up.y*dy+look.y*dz)*squash;
                float z=cz-left.z*dx+up.z*dy+look.z*dz;
                if (clip!=null) {
                    clip.corner(j,x,y,z,a>0?1:0,b>0?0:1);
                    continue;
                }
                out.addVertex(x,y,z)
                        .setUv(a>0 ? texture.getU1() : texture.getU0(),b>0 ? texture.getV0() : texture.getV1())
                        .setColor(alpha<<24|rgb).setLight(light);
            }
            if (clip!=null) clip.emit(out,texture,alpha<<24|rgb,light);
        }
    }
}
