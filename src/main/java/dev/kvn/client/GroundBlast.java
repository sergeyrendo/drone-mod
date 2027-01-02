package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.GroundBurst;
import dev.kvn.SkyBurst;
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
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;

/** A heavy warhead on the ground: a flash, a rolling fireball, a column of black
 * smoke and a crown of thrown soil. One particle draws all of the volumes, so
 * flame, soot and soil hide one another correctly from every side. */
final class GroundBlast extends TextureSheetParticle {
    private static final int LIFE=620, FLASH=5, LIMIT=6;
    // Hot light and the pressure front of FireHeat, and the low dust of SkyDust.
    private static final float HEAT=2.9f, DUST=1.8f;
    private static final float GRAVITY=.05f, DRAG=.974f;
    private static final ArrayDeque<GroundBlast> active=new ArrayDeque<>();
    private final Vec3 center;
    private final int detail;
    private final ArrayList<Lobe> lobes=new ArrayList<>();
    private final SkyEffectView.Sightline sightline=new SkyEffectView.Sightline();

    private enum Layer { FLASH, CORE, FLAME, CAP, STEM, SOIL }

    private static final class Lobe {
        final Layer layer;
        final BlastFlow flow;
        final TextureAtlasSprite cluster;
        final float radius,phase,life;
        /** Azimuth, and the start angle around the tube of the rolling ring. */
        float azimuth,pitch;
        float ring,tube,lift=1,born,cooling;
        int rgb;
        Vec3 velocity;
        float landed=-1;
        /** The next faster puff of the same finger of earth. */
        Lobe next;
        boolean tip;

        Lobe(Layer layer,Vec3 from,float radius,float life,TextureAtlasSprite cluster,RandomSource rng) {
            this.layer=layer;
            this.radius=radius;
            this.life=life;
            this.cluster=cluster;
            flow=new BlastFlow(from,rng.nextBoolean());
            phase=azimuth=rng.nextFloat()*Mth.TWO_PI;
        }
    }

    static void clear() { active.clear(); }

    /** The aircraft sends its own packet right after the ground contact. */
    static boolean covers(Vec3 point) {
        for (var blast:active) if (blast.age<=3 && blast.center.distanceToSqr(point)<25) return true;
        return false;
    }

    static void play(GroundBurst burst,SpriteSet textures) {
        var mc=Minecraft.getInstance();
        ClientLevel level=mc.level;
        Vec3 point=burst.point();
        double range=SkyEffectView.range(mc,point);
        if (range>SkyBurst.VIEW_RANGE) return;
        var setting=mc.options.particles().get();
        int step=setting==ParticleStatus.MINIMAL || range>160 ? 4 : setting==ParticleStatus.DECREASED || range>72 ? 2 : 1;
        if (active.size()>=LIMIT) active.removeFirst().remove();
        if (active.size()>=2) step=Math.max(step,2);
        var state=ground(level,point,burst.material());
        var blast=new GroundBlast(level,point,burst.material(),state,step,textures);
        active.addLast(blast);
        mc.particleEngine.add(blast);
        SkyDust.emit(level,point,new Vec3(0,1,0),burst.material(),textures,SkyParticles.SMOKE,DUST,HEAT);
        FireHeat.impact(point.add(0,1.6,0),HEAT,34);
        SkyParticles.flare(point.add(0,2.2,0),range);
        if (range>96) return;
        // Lumps of the struck ground and burning scraps follow separate arcs.
        var rng=level.random;
        int lumps=FireDetail.budget(setting,range>48 ? 32 : 72);
        for (int i=0;i<lumps;i++) {
            double slope=.62+.86*Math.sqrt(rng.nextDouble()), speed=.5+.95*rng.nextDouble();
            double a=i*2.399963+rng.nextDouble()*.5;
            var v=new Vec3(Math.cos(a)*Math.cos(slope),Math.sin(slope),Math.sin(a)*Math.cos(slope)).scale(speed);
            mc.particleEngine.add(new Clod(level,point.add(v.x*1.5,.35,v.z*1.5),v,state,
                    i%5==0 ? .3f+.2f*rng.nextFloat() : .09f+.17f*rng.nextFloat()));
        }
        for (int i=FireDetail.budget(setting,30);i>0;i--) {
            double a=i*2.399963, slope=.35+rng.nextDouble(), speed=.5+.75*rng.nextDouble();
            SkyParticles.ember(point.add(0,.8,0),new Vec3(Math.cos(a)*Math.cos(slope)*speed,Math.sin(slope)*speed,
                    Math.sin(a)*Math.cos(slope)*speed),.05f+.05f*rng.nextFloat(),14+rng.nextInt(22));
        }
    }

    // Turf throws up the earth below it. Beyond the loaded chunks only the kind of the surface is known.
    private static BlockState ground(ClientLevel level,Vec3 point,SkyBurst.Kind kind) {
        if (VoxyView.loaded(level,point.x,point.z)) {
            var pos=BlockPos.containing(point.x,point.y-.05,point.z);
            var state=level.getBlockState(pos);
            if (!state.isAir() && !state.is(BlockTags.DIRT) && !state.is(BlockTags.LEAVES)) return state;
        }
        return (kind==SkyBurst.Kind.STONE ? Blocks.STONE : Blocks.DIRT).defaultBlockState();
    }

    static int shade(int rgb,float k) {
        return Math.clamp((int)((rgb>>16&255)*k),0,255)<<16 | Math.clamp((int)((rgb>>8&255)*k),0,255)<<8
                | Math.clamp((int)((rgb&255)*k),0,255);
    }

    private GroundBlast(ClientLevel level,Vec3 point,SkyBurst.Kind kind,BlockState state,int detail,SpriteSet textures) {
        super(level,point.x,point.y,point.z);
        center=point;
        this.detail=detail;
        hasPhysics=false;
        lifetime=LIFE;
        // All viewers see the same blast.
        var rng=RandomSource.create(Double.doubleToLongBits(point.x)*31+Double.doubleToLongBits(point.z));
        float ring=2.7f+.6f*rng.nextFloat();
        Vec3 from=point.add(0,.45,0);
        add(new Lobe(Layer.FLASH,from.add(0,1.1,0),7.5f,FLASH,cluster(textures,rng),rng));
        int count=pick(21,13,8);
        for (int i=0;i<count;i++) {
            var l=new Lobe(Layer.FLAME,from,1.95f+1.1f*rng.nextFloat(),24+12*rng.nextFloat(),cluster(textures,rng),rng);
            roll(l,i,count,ring,3,rng);
            l.cooling=l.life*.84f;
            add(l);
        }
        count=pick(9,6,4);
        for (int i=0;i<count;i++) {
            var l=new Lobe(Layer.CORE,from,1.8f+1.1f*rng.nextFloat(),15+8*rng.nextFloat(),cluster(textures,rng),rng);
            roll(l,i,count,ring*.66f,1.9f,rng);
            l.cooling=l.life;
            add(l);
        }
        // Soot wraps the same rolling ring, so it closes over the flame from the outside.
        count=pick(25,15,9);
        for (int i=0;i<count;i++) {
            var l=new Lobe(Layer.CAP,from,2.1f+1.15f*rng.nextFloat(),LIFE*(.72f+.28f*rng.nextFloat()),cluster(textures,rng),rng);
            roll(l,i,count,ring*1.08f,3.3f,rng);
            l.lift=.9f+.16f*rng.nextFloat();
            l.cooling=i%3==0 ? 9 : 16+9*rng.nextFloat();
            add(l);
        }
        // The crater keeps feeding the column. Later puffs are weaker and stay lower,
        // so the cloud never tears off from the ground.
        count=pick(30,18,10);
        for (int i=0;i<count;i++) {
            float late=i/(float)count;
            var l=new Lobe(Layer.STEM,from,(1.75f-.7f*late)*(.85f+.35f*rng.nextFloat()),
                    LIFE*(.6f+.12f*rng.nextFloat())-120*late,cluster(textures,rng),rng);
            l.born=2+250*late*(.45f+.55f*late);
            l.ring=(.35f+.95f*rng.nextFloat())*(1-.3f*late);
            l.lift=(.84f-.56f*late)*(.88f+.24f*rng.nextFloat());
            l.cooling=14;
            add(l);
        }
        soil(kind,state,from,textures,rng);
    }

    private void soil(SkyBurst.Kind kind,BlockState state,Vec3 from,SpriteSet textures,RandomSource rng) {
        int tint=state.getMapColor(level,BlockPos.containing(center)).col;
        if (tint==0) tint=0x8a6a4c;
        float tone=kind==SkyBurst.Kind.STONE ? .8f : .47f;
        // Inclined fingers of earth, each stretched between its slow root and fast tip.
        int jets=pick(21,13,8), links=pick(9,6,4);
        float turn=rng.nextFloat()*Mth.TWO_PI;
        for (int i=0;i<jets;i++) {
            float a=turn+Mth.TWO_PI*(i+.7f*rng.nextFloat())/jets;
            float slope=i%3==0 ? 1.2f+.28f*rng.nextFloat() : .74f+.46f*rng.nextFloat();
            float speed=.9f+.78f*rng.nextFloat();
            float tall=tone*(.7f+.5f*rng.nextFloat()), wide=.78f+.5f*rng.nextFloat();
            Lobe slower=null;
            for (int j=0;j<links;j++) {
                float k=(j+.35f+.5f*rng.nextFloat())/links;
                var l=new Lobe(Layer.SOIL,from,(1.12f-.74f*k)*wide,28+20*rng.nextFloat(),
                        cluster(textures,rng),rng);
                float s=speed*(.34f+.66f*k), e=slope+.06f*(rng.nextFloat()-.5f), b=a+.08f*(rng.nextFloat()-.5f);
                l.velocity=new Vec3(Mth.cos(b)*Mth.cos(e)*s,Mth.sin(e)*s,Mth.sin(b)*Mth.cos(e)*s);
                l.rgb=shade(tint,tall*(.84f+.24f*k));
                l.tip=j==links-1;
                if (slower!=null) slower.next=l;
                slower=l;
                add(l);
            }
        }
        // A ragged low curtain hides the roots of the fingers.
        int curtain=pick(16,10,6);
        for (int i=0;i<curtain;i++) {
            float a=turn+2.399963f*i, e=.35f+.85f*rng.nextFloat(), s=.18f+.42f*rng.nextFloat();
            var l=new Lobe(Layer.SOIL,from,1.05f+.75f*rng.nextFloat(),44+40*rng.nextFloat(),cluster(textures,rng),rng);
            l.velocity=new Vec3(Mth.cos(a)*Mth.cos(e)*s,Mth.sin(e)*s,Mth.sin(a)*Mth.cos(e)*s);
            l.rgb=shade(tint,tone*(.72f+.5f*rng.nextFloat()));
            add(l);
        }
    }

    private int pick(int full,int half,int far) { return detail==1 ? full : detail==2 ? half : far; }
    private static TextureAtlasSprite cluster(SpriteSet textures,RandomSource rng) {
        return textures.get(rng.nextInt(5),PlumeDeck.LAST_FRAME);
    }
    private void add(Lobe l) { lobes.add(l); }

    private static void roll(Lobe l,int i,int count,float ring,float tube,RandomSource rng) {
        l.azimuth=i*2.399963f+.4f*rng.nextFloat();
        l.pitch=Mth.TWO_PI*(i+rng.nextFloat())/count*3;
        l.ring=ring*(.86f+.28f*rng.nextFloat());
        l.tube=tube*(.55f+.45f*rng.nextFloat());
    }

    /** Height of the hot gas. It shoots up with the fireball and then slows down. */
    static float rise(float t) {
        return 6.4f*(1-(float)Math.exp(-t/15))+8.8f*(1-(float)Math.exp(-t/85))+.012f*t;
    }

    private static float turn(Lobe l,float t) {
        return l.pitch-6.2f*(1-(float)Math.exp(-t/36))-.009f*t;
    }

    // The gas rolls as a smoke ring: up through the middle, out over the top and back in under the rim.
    private static Vec3 path(Lobe l,float t) {
        float open=1-(float)Math.exp(-t*.42f);
        if (l.layer==Layer.STEM) {
            float r=l.ring*(1+.022f*t/(1+.008f*t))*open;
            return new Vec3(Mth.cos(l.azimuth+.02f*t)*r,rise(t)*l.lift,Mth.sin(l.azimuth+.02f*t)*r);
        }
        float turn=turn(l,t), wide=open*(1+.9f*t/(t+130));
        float r=(l.ring+l.tube*Mth.cos(turn))*wide;
        float y=(2.3f+l.tube*.82f*Mth.sin(turn))*wide+rise(t)*l.lift;
        return new Vec3(Mth.cos(l.azimuth)*r,Math.max(y,.1f),Mth.sin(l.azimuth)*r);
    }

    @Override public void tick() {
        if (++age>=lifetime) { remove(); return; }
        var wind=BlastFlow.wind().scale(age/(age+22.0));
        for (var l:lobes) {
            float t=age-l.born;
            if (t<=0 || t>l.life || l.layer==Layer.FLASH) continue;
            if (l.layer==Layer.SOIL) {
                fall(l);
                continue;
            }
            double height=Math.max(0,l.flow.position.y-center.y);
            var delta=path(l,t).subtract(path(l,t-1)).add(wind.scale(.35+Math.min(1,height*.07)));
            l.flow.smoke(level,delta,.26);
        }
    }

    private void fall(Lobe l) {
        if (l.landed>=0) {
            l.flow.previous=l.flow.position;
            return;
        }
        l.velocity=l.velocity.scale(DRAG).add(0,-GRAVITY,0);
        double y=l.flow.position.y;
        l.flow.smoke(level,l.velocity,.2);
        if (l.velocity.y<0 && l.flow.position.y-y>l.velocity.y*.5) l.landed=age;
    }

    @Override public void remove() {
        active.remove(this);
        super.remove();
    }
    @Override public ParticleRenderType getRenderType() { return SkyParticles.SMOKE; }
    @Override public AABB getRenderBoundingBox(float partial) { return SkyEffectView.bounds(center,64); }

    @Override public void render(VertexConsumer out,Camera camera,float partial) {
        if (!isAlive()) return;
        var eye=camera.getPosition();
        double distance=eye.distanceTo(center);
        float perspective=SkyEffectView.depthScale(distance);
        if (perspective<1 && sightline.blocked(eye,center,distance,perspective)) return;
        // Keep the column legible at the limit of the view, as the other blasts do.
        float unit=perspective*Math.max(1,1.5f*SkyEffectView.footprint(distance));
        Vec3 origin=center.subtract(eye).scale(perspective);
        int ambient=VoxyView.loaded(level,x,z) ? super.getLightColor(partial) : LightTexture.pack(0,15);
        float now=age+partial;
        int half=detail==1 && distance<56 && now<30 ? 3 : now<40 || detail<4 && now<100 ? 2 : 1;
        for (var l:lobes) {
            float t=now-l.born;
            if (t<=0 || t>=l.life) continue;
            var p=l.flow.previous.lerp(l.flow.position,partial).subtract(center).scale(unit).add(origin);
            switch (l.layer) {
                case FLASH, CORE, FLAME -> flame(out,camera,l,p,t,unit,half);
                case CAP, STEM -> soot(out,camera,l,p,t,unit,half,ambient,distance);
                case SOIL -> earth(out,camera,l,p,t,partial,unit,ambient);
            }
        }
    }

    private static void flame(VertexConsumer out,Camera camera,Lobe l,Vec3 p,float t,float unit,int half) {
        float f=t/l.life, expand=1-(float)Math.exp(-t*.6f);
        if (l.layer==Layer.FLASH) {
            // Soft shells around a white centre. The shader rounds off every one of them.
            Vec3 right=new Vec3(camera.getLeftVector()), up=new Vec3(camera.getUpVector());
            for (int k=0;k<5;k++) {
                double r=l.radius*(.55f+.45f*expand)*unit*(.5+.32*k);
                int alpha=(int)(255*(1-f)*(1-f)*(k==0 ? .95f : .5f/(k+.4f)));
                glare(out,p,right.scale(r),up.scale(r),l.cluster,alpha<<24|(k<2 ? 0xfffaee : 0xffdf9c));
            }
            return;
        }
        float heat=Mth.clamp(1-(t-3.5f)/l.cooling,0,1);
        // Tongues flicker between white, orange and dark red, so the ball never looks flat.
        heat*=l.layer==Layer.CORE ? .96f+.1f*Mth.sin(l.phase+t*.4f) : .76f+.2f*Mth.cos(l.phase+t*.36f);
        float density=(l.layer==Layer.CORE ? 4.2f : 2.9f)*(1-f*f);
        float radius=l.radius*(.36f+.74f*expand+.18f*f)*(1+.07f*Mth.sin(l.phase+t*.33f))*unit;
        float spin=l.phase+.025f*t;
        if (l.layer==Layer.FLAME && heat>.2f)
            SkyDust.volume(out,camera,l.cluster,(float)p.x,(float)p.y,(float)p.z,radius*.66f,1.06f,-spin,1,density,
                    DronePlume.temperature(Math.min(1,heat*1.32f)),LightTexture.FULL_BRIGHT);
        SkyDust.volume(out,camera,l.cluster,(float)p.x,(float)p.y,(float)p.z,radius,1+.12f*Mth.sin(l.phase),spin,
                half,density,DronePlume.temperature(heat),LightTexture.FULL_BRIGHT);
    }

    private static void soot(VertexConsumer out,Camera camera,Lobe l,Vec3 p,float t,float unit,int half,int ambient,
                             double distance) {
        float heat=Math.max(0,1-t/l.cooling), f=t/l.life;
        boolean stem=l.layer==Layer.STEM;
        if (stem) heat*=Math.max(0,1-l.born/60);
        // The crown of each roll catches the sky. The underside stays black.
        float relief=stem ? .3f*Mth.sin(l.phase) : Mth.sin(turn(l,t));
        int grey=(int)(25+14*relief+5*Mth.sin(l.phase)+Math.min(t*.035f,16));
        int rgb=Math.min(255,grey+(int)(heat*205))<<16 | grey+(int)(heat*78)<<8 | grey+(int)(heat*8);
        int light=LightTexture.pack(Math.max(LightTexture.block(ambient),(int)(15*heat)),LightTexture.sky(ambient));
        float appear=stem ? Math.min(1,t/9) : FireDetail.sootFade(t+(l.cooling<10 ? 5 : 0),false);
        float expand=1-(float)Math.exp(-t*.5f);
        float radius=l.radius*(.4f+.7f*expand+.85f*t/(t+55)+1.3f*t/(t+320))*(1+.05f*Mth.sin(t*.06f+l.phase))*unit;
        float density=2.1f*appear*(1-.8f*heat)*(1-f*f)*(1-.35f*f)/(1+Math.max(0,t-60)*.0045f);
        SkyDust.volume(out,camera,l.cluster,(float)p.x,(float)p.y,(float)p.z,radius,1+.1f*Mth.sin(l.phase),
                l.phase+.011f*t,half,density,rgb,light,SmokeLoad.thin(t,distance*distance,l.phase));
    }

    private void earth(VertexConsumer out,Camera camera,Lobe l,Vec3 p,float t,float partial,float unit,int ambient) {
        // The ribbon of the puff below already reaches past the tip.
        if (l.tip && l.landed<0) return;
        float fade=1-t/l.life;
        float rest=l.landed<0 ? 0 : t-l.landed;
        if (rest>0) fade=Math.min(fade,1-rest/14);
        if (fade<=0) return;
        float glow=Math.max(0,1-t/11);
        int light=LightTexture.pack(Math.max(LightTexture.block(ambient),(int)(15*glow)),LightTexture.sky(ambient));
        float radius=l.radius*(.5f+.5f*Math.min(1,t/5)+.027f*t+.06f*rest)*Math.min(1,.3f+2*fade)*unit;
        float density=1.9f*Math.min(1,t/2)*Math.min(1,fade*2.6f);
        // Draw a finger as one ribbon between its puffs, and a loose puff along its path.
        double reach=radius;
        Vec3 along=l.velocity;
        if (l.landed<0 && l.next!=null && l.next.landed<0 && t<l.next.life) {
            along=l.next.flow.previous.lerp(l.next.flow.position,partial)
                    .subtract(l.flow.previous.lerp(l.flow.position,partial)).scale(unit);
            p=p.add(along.scale(.5));
            reach=Math.max(radius,along.length()*.95);
        } else if (l.landed<0) reach*=1+1.6*Math.min(1,along.length()/.7);
        if (reach<1.2*radius || GasSpace.clipper(level,camera.getPosition(),(float)p.x,(float)p.y,(float)p.z,(float)reach)!=null) {
            SkyDust.volume(out,camera,l.cluster,(float)p.x,(float)p.y,(float)p.z,radius,1,l.phase,1,density,l.rgb,light);
            return;
        }
        along=along.normalize();
        Vec3 across=along.cross(p);
        if (across.lengthSqr()<1e-4) across=new Vec3(camera.getLeftVector());
        across=across.normalize();
        int alpha=Math.min(255,(int)(165*density));
        if (alpha<2) return;
        for (int k=0;k<2;k++) {
            double w=radius*(k==0 ? .9 : .55), h=reach*(k==0 ? 1 : .8);
            quad(out,p,across.scale(k==0 ? w : -w),along.scale(h),l.cluster,alpha<<24|shade(l.rgb,k==0 ? 1 : .8f),light);
        }
    }

    // One opaque texel of the cluster, so that only the round falloff of the shader is left.
    private static void glare(VertexConsumer out,Vec3 p,Vec3 w,Vec3 h,TextureAtlasSprite tex,int argb) {
        float u=(tex.getU0()+tex.getU1())/2, v=(tex.getV0()+tex.getV1())/2;
        for (int j=0;j<4;j++) {
            int a=j<2 ? 1 : -1, b=j==1 || j==2 ? 1 : -1;
            out.addVertex((float)(p.x+a*w.x+b*h.x),(float)(p.y+a*w.y+b*h.y),(float)(p.z+a*w.z+b*h.z))
                    .setUv(u,v).setColor(argb).setLight(LightTexture.FULL_BRIGHT);
        }
    }

    private static void quad(VertexConsumer out,Vec3 p,Vec3 w,Vec3 h,TextureAtlasSprite tex,int argb,int light) {
        for (int j=0;j<4;j++) {
            int a=j<2 ? 1 : -1, b=j==1 || j==2 ? 1 : -1;
            out.addVertex((float)(p.x+a*w.x+b*h.x),(float)(p.y+a*w.y+b*h.y),(float)(p.z+a*w.z+b*h.z))
                    .setUv(a>0 ? tex.getU1() : tex.getU0(),b>0 ? tex.getV0() : tex.getV1()).setColor(argb).setLight(light);
        }
    }
}
