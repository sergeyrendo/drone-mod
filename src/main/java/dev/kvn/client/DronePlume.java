package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;

/** The flash is the hot phase of the gas itself. Luminous and sooty
 * cross-sections participate in the same depth sort as ground dust. */
final class DronePlume extends TextureSheetParticle {
    private static final ArrayDeque<DronePlume> active=new ArrayDeque<>();
    private static final int LIFE=400;
    private final Vec3 center;
    private final float scale;
    private final ArrayList<Lobe> lobes=new ArrayList<>();
    private final SkyEffectView.Sightline sightline=new SkyEffectView.Sightline();
    private final int detail;
    private final float clockRate;
    private final PlumeDeck.Card style;

    private enum Layer { CORE, FLAME, SOOT, DIRT }
    private record Lobe(BlastFlow flow,Layer layer,Vec3 push,TextureAtlasSprite cluster,float radius,
                        float phase,float lift,float cooling,float life) {}

    static void clear() { active.clear(); }

    static void emit(ClientLevel level,Vec3 center,Vec3 normal,float scale,long seed,int detail,SpriteSet textures) {
        if (active.size()>=16) active.removeFirst().remove();
        var plume=new DronePlume(level,center,normal,scale,seed,active.size()>=7 ? 4 : detail,textures,0);
        active.addLast(plume);
        Minecraft.getInstance().particleEngine.add(plume);
    }

    // A projectile owns its hot phase. SkyBlast already supplies the persistent
    // soot and terrain dust, and a salvo must not evict an aircraft plume.
    DronePlume(ClientLevel level,Vec3 center,Vec3 normal,float scale,long seed,int detail,SpriteSet textures,int flashTicks) {
        super(level,center.x,center.y,center.z);
        this.center=center;
        this.scale=scale;
        this.detail=detail;
        hasPhysics=false;
        boolean flash=flashTicks>0;
        boolean broad=!flash && scale>=SkyParticles.AIRFRAME_BLAST_SCALE;
        lifetime=flash ? flashTicks : LIFE;
        clockRate=flash ? 26f/flashTicks : 1;
        style=PlumeDeck.SMOKE.draw(random);
        var profile=style.shape();
        var rng=RandomSource.create(seed*0x9e3779b97f4a7c15L ^ BlockPos.containing(center).asLong());
        boolean ground=normal.y>.85;
        int spokes=detail==1 ? 12 : detail==2 ? 8 : 5;
        if (broad || flash && scale>=1) spokes=Math.max(spokes,9);
        if (flash && scale<1) spokes=Math.min(spokes,detail==1 ? 6 : 4);
        float angle=rng.nextFloat()*Mth.TWO_PI;
        float axis=angle;
        add(Layer.CORE,normal.scale(.55),1.65f,23,29,rng,textures);
        if (!flash) add(Layer.SOOT,normal.scale(.32),1.32f,25,LIFE,rng,textures);
        for (int i=0;i<spokes;i++) {
            angle+=2.399963f;
            double y=1-2*(i+rng.nextDouble())/spokes;
            double r=Math.sqrt(1-y*y);
            float reach=profile.forks()==0 ? 1 : 1+.34f*Mth.cos(profile.forks()*(angle-axis));
            double spread=reach*profile.spread()*r;
            var dir=new Vec3(Math.cos(angle)*spread+profile.bias()*Mth.cos(axis),
                    y*profile.height(),Math.sin(angle)*spread+profile.bias()*Mth.sin(axis));
            if (dir.dot(normal)<.05) dir=dir.add(normal.scale(.11-1.65*dir.dot(normal))).normalize();
            var arm=dir.scale(.86+rng.nextDouble()*.86);
            if (broad) arm=arm.multiply(1.21,.96,1.21);
            float hot=(16f+10f*rng.nextFloat())*style.finish().cooling();
            add(Layer.FLAME,arm.scale(.85),.77f+.47f*rng.nextFloat(),hot,hot+5,rng,textures);
            if (!flash) add(Layer.SOOT,arm.scale(broad ? 1.27 : 1.13),.62f+.51f*rng.nextFloat(),
                    hot*(broad && i%3!=0 ? .37f : .82f),240+rng.nextInt(161),rng,textures);
            if (i%3!=1)
                add(Layer.CORE,arm.scale(.68),.68f+.48f*rng.nextFloat(),hot*.85f,hot+2,rng,textures);
        }
        if (flash) return;
        // A rising centre and a slower perimeter keep the column connected
        // after the fast expanding front rolls out over the terrain.
        for (int i=0;i<(detail==1 ? 6 : 3);i++) {
            float a=axis+2.399963f*i;
            var column=new Vec3(.43*Mth.cos(a),.24+.25*i,.43*Mth.sin(a));
            add(Layer.SOOT,column,.91f+.41f*rng.nextFloat(),23+rng.nextInt(10),LIFE-i*12,rng,textures);
        }
        // Irregular fingers of thrown earth follow independent inclined paths.
        if (ground) for(int i=0;i<(detail==1 ? 5 : 3);i++) {
            angle+=2.399963f;
            var jet=new Vec3(Mth.cos(angle)*profile.spread(),(.26+rng.nextDouble()*.83)*profile.height(),
                    Mth.sin(angle)*profile.spread()).scale(1.6+rng.nextDouble());
            for (int j=1;j<=4;j++) add(Layer.DIRT,jet.scale(.26*j),.66f-.083f*j,0,19+rng.nextInt(17),rng,textures);
        }
    }

    private void add(Layer type,Vec3 push,float radius,float cooling,float life,RandomSource rng,SpriteSet textures) {
        var flow=new BlastFlow(center,rng.nextBoolean());
        int frame=rng.nextInt(5);
        if (type==Layer.DIRT && rng.nextBoolean()) frame=12+rng.nextInt(10);
        if (type==Layer.CORE && radius<.85 && rng.nextBoolean()) frame=24;
        lobes.add(new Lobe(flow,type,push.scale(scale),textures.get(frame,PlumeDeck.LAST_FRAME),
                radius*scale*style.shape().width(),
                rng.nextFloat()*Mth.TWO_PI,.018f+.026f*rng.nextFloat(),cooling,life));
    }

    @Override public void tick() {
        if (++age>=lifetime) { remove(); return; }
        var wind=BlastFlow.wind().scale(style.finish().drift()*age/(age+16.0));
        float surge=.26f*(float)Math.exp(-.25f*(age-1));
        for (var l:lobes) {
            if (age*clockRate>l.life) continue;
            boolean dirt=l.layer==Layer.DIRT;
            float spin=l.phase+age*.053f*style.shape().spin();
            float rise=dirt ? .015f-.0017f*age : l.lift*style.shape().height()*(1.22f+1.55f/(1+.028f*age));
            double roll=dirt ? 0 : .034*Math.sin(age*.045+l.phase)/(1+age*.012);
            double convection=dirt ? 0 : .036*Math.clamp(l.push.y/scale+.6,0,1.6)/(1+age*.013);
            if (l.layer==Layer.SOOT && age>14)
                convection+=.045*Math.min(1,(age-14)*.1)/(1+age*.008);
            Vec3 delta=l.push.scale(surge).add(wind.scale(dirt ? .3 : 1+Math.min(.7,(l.flow.position.y-center.y)*.044)))
                    .add((.012+roll)*Mth.cos(spin),rise+convection,(.012+roll)*Mth.sin(spin));
            // Keep the collision core stable as the visual volume expands.
            // Growing it into a wall would start the next sweep inside solid rock.
            if (clockRate<1) delta=delta.scale(.26+.74*surge);
            l.flow.smoke(level,delta,Math.min(.27,l.radius*.27));
        }
    }

    @Override public void remove() {
        active.remove(this);
        super.remove();
    }
    @Override public ParticleRenderType getRenderType() { return SkyParticles.SMOKE; }
    @Override public AABB getRenderBoundingBox(float partial) { return SkyEffectView.bounds(center,64); }

    static int temperature(float heat) {
        float h=Mth.clamp(heat,0,1);
        int red=Math.min(255,126+(int)(h*410));
        int green=20+(int)(225*h*h);
        float h4=h*h*h*h;
        int blue=5+(int)(208*h4*h4);
        return red<<16 | green<<8 | blue;
    }

    @Override public void render(VertexConsumer out,Camera camera,float partial) {
        if (!isAlive()) return;
        var eye=camera.getPosition();
        double distance=eye.distanceTo(center);
        float perspective=SkyEffectView.depthScale(distance);
        if (perspective<1 && sightline.blocked(eye,center,distance,perspective)) return;
        float t=(age+partial)*clockRate;
        float expand=1-(float)Math.exp(-t*.52f);
        float footprint=SkyEffectView.footprint(distance);
        // A narrow persistent halo lets the flame and outer soot read as
        // separate volumes when the real core falls below one pixel.
        float unit=perspective*Math.max(1,4.1f*footprint/scale);
        Vec3 origin=center.subtract(eye).scale(perspective);
        int ambient=VoxyView.loaded(level,x,z) ? super.getLightColor(partial) : LightTexture.pack(0,15);
        int half=detail==1 && distance<48 && t<25 ? 3 : t<25 || detail<4 && t<60 ? 2 : 1;
        for (var l:lobes) {
            if (t>=l.life) continue;
            var p=l.flow.previous.lerp(l.flow.position,partial).subtract(center).scale(unit).add(origin);
            float spin=l.phase+(.25f*expand+.013f*t)*style.shape().spin();
            float radius=l.radius*(.34f+.79f*expand)*unit;
            int rgb,light;
            float density;
            if (l.layer==Layer.DIRT) {
                radius*=1+.042f*t;
                density=1.32f*FireDetail.debrisFade(t)*(1-t/l.life)*style.finish().density();
                rgb=style.finish().soil();
                light=ambient;
            } else if (l.layer==Layer.SOOT) {
                float heat=Math.max(0,1-t/l.cooling);
                int grey=(int)(.82f*style.finish().ash()+10*Mth.sin(l.phase)+Math.min(t*.16f,42));
                rgb=Math.min(255,grey+(int)(heat*220))<<16 | (grey+(int)(heat*95))<<8 | grey;
                light=LightTexture.pack(Math.max(LightTexture.block(ambient),(int)(15*heat)),LightTexture.sky(ambient));
                radius*=(.78f+.75f*t/(t+20)+1.45f*t/(t+125))*(1+.065f*Mth.sin(t*.075f+l.phase));
                density=FireDetail.sootFade(t,false)*(.035f+1.35f*(1-heat)*(1-heat))*(1-t/l.life)*style.finish().density();
                // Spread the same soot over a wider cross section as it rises.
                density/=1+Math.max(0,t-32)*.023f;
            } else {
                float heat=Mth.clamp(1-(t-5.0f)/l.cooling,0,1);
                if (l.layer==Layer.FLAME) heat*=.79f+.18f*Mth.cos(l.phase+t*.32f);
                else heat=Math.min(1,heat*(.97f+.13f*Mth.sin(l.phase)));
                rgb=temperature(heat);
                light=LightTexture.FULL_BRIGHT;
                float f=t/l.life;
                density=(l.layer==Layer.CORE ? 4.45f : 2.8f)*(1-f*f);
                if (lifetime<LIFE) density*=Mth.clamp((26-t)*.24f,0,1);
                radius*=(1+.25f*expand-.4f*f*f)*(1+.065f*Mth.sin(l.phase+t*.31f));
                // A hotter pocket inside each flame keeps detail through
                // the orange outer layer from every viewing direction.
                if (l.layer==Layer.FLAME && heat>.22f)
                    SkyDust.volume(out,camera,l.cluster,(float)p.x,(float)p.y,(float)p.z,radius*.68f,
                            1.08f,-spin,1,density,temperature(Math.min(1,heat*1.29f)),light);
            }
            SkyDust.volume(out,camera,l.cluster,(float)p.x,(float)p.y,(float)p.z,radius,
                    1+.13f*Mth.sin(l.phase),spin,half,density,rgb,light,
                    l.layer==Layer.SOOT ? SmokeLoad.thin(t,distance*distance,l.phase) : 0);
        }
    }
}
