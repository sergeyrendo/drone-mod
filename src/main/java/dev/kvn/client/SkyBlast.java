package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.SkyBurst;
import net.minecraft.client.Camera;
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
import org.joml.Vector3f;
import java.util.ArrayDeque;

/** One expanding 3D cloud. SnAssets textures supply density inside each
 * cross-section. Heat and soot share the same back-to-front depth slices. */
final class SkyBlast extends TextureSheetParticle {
    private static final int MISSILE_SMOKE_TICKS=20*20;
    private static final int FIRE_TICKS=FireDetail.SHELL_TICKS, SMOKE_TICKS=150, SMOKE_VARIATION=20, OVERLAP_FADE=16;
    private static final ArrayDeque<SkyBlast> active=new ArrayDeque<>();
    private final SpriteSet textures;
    private final ParticleRenderType sheet;
    private final Vec3 center;
    private final Vector3f right=new Vector3f();
    private Cell[] cells;
    private DronePlume flash;
    private float radius;
    private SkyEffectView.Sightline sightline;
    private int layers, cellCount;
    private boolean missile;

    SkyBlast(ClientLevel level,double x,double y,double z,SpriteSet textures,ParticleRenderType sheet) {
        super(level,x,y,z);
        this.textures=textures;
        this.sheet=sheet;
        center=new Vec3(x,y,z);
        hasPhysics=false;
        lifetime=SMOKE_TICKS;
    }

    static void clear() { active.clear(); }

    void ignite(SkyBurst burst,Vec3 normal,int detail,float scale) {
        long seed=burst.round();
        var material=burst.kind();
        missile=material==SkyBurst.Kind.MISSILE_BLAST;
        if (missile) lifetime=MISSILE_SMOKE_TICKS;
        boolean air=material==SkyBurst.Kind.AIRBURST || material==SkyBurst.Kind.HORNET_HIT || missile;
        float size=missile ? SkyParticles.MISSILE_SCALE : burst.pantsirShell() ? .38f : .43f;
        int nearby=0;
        // Keep the previous plume alongside the new one. During sustained
        // fire, fade older overlapping smoke without cutting short the flash.
        for (var it=active.descendingIterator();it.hasNext();) {
            var old=it.next();
            if (old.center.distanceToSqr(center)>3.24) continue;
            // Four simultaneous rounds often hit the very same surface. Keep
            // one hot volume there instead of evicting four earlier impacts.
            if (!missile && !old.missile && old.age==0 && old.center.distanceToSqr(center)<.81) {
                remove();
                return;
            }
            nearby++;
            if (nearby>1 && !old.missile) old.lifetime=Math.min(old.lifetime,Math.max(FIRE_TICKS,old.age)+OVERLAP_FADE);
        }
        SkyDust.emit(level,center,normal,material,textures,sheet,.74f,size);
        if (active.size()>=40) active.stream().filter(b->!b.missile).findFirst().orElse(active.getFirst()).remove();
        if (nearby>=3 || active.size()>=12) detail=Math.max(detail,2);
        active.addLast(this);
        int duration=missile ? 26 : FIRE_TICKS;
        FireHeat.impact(center.add(0,.4*size,0),size,duration);
        // Reuse the aircraft fireball, but keep the cheap hot slices when
        // several shells hit the same place at once.
        Vec3 face=air ? Vec3.ZERO : normal;
        if (missile && VoxyView.loaded(level,center.x,center.z)) {
            var below=BlockPos.containing(center.subtract(0,.35,0));
            if (level.getBlockState(below).isCollisionShapeFullBlock(level,below)) face=new Vec3(0,1,0);
        }
        if (missile || nearby<3 && active.size()<=16)
            flash=new DronePlume(level,center,face,size,seed,detail,textures,duration);
        var rng=RandomSource.create(seed*0x9e3779b97f4a7c15L);
        radius=(air ? 1.34f : 1.04f)*scale;
        int arms=detail==1 ? 12 : detail==2 ? 8 : 5;
        if (missile) arms+=6;
        layers=detail==1 ? 15 : detail==2 ? 10 : 5;
        if (missile) layers=Math.max(layers,10);
        int stride=flash==null ? 3 : 2;
        cells=new Cell[stride-1+arms*stride];
        cellCount=cells.length;
        cells[0]=new Cell(Vec3.ZERO,0.78f,false,rng,missile);
        if (flash==null) cells[1]=new Cell(Vec3.ZERO,0.63f,true,rng);
        float angle=rng.nextFloat()*Mth.TWO_PI;
        for (int i=0;i<arms;i++) {
            // Spread branches around a sphere. A wall deflects the plume back
            // towards free space, while an air burst can expand in all directions.
            double h=1-2*(i+rng.nextDouble())/arms;
            double r=Math.sqrt(1-h*h);
            angle+=2.399963f;
            var dir=new Vec3(r*Mth.cos(angle),h,r*Mth.sin(angle));
            double dot=dir.dot(normal);
            if (!air && dot<0.12) dir=dir.add(normal.scale(0.18-1.6*dot)).normalize();
            if (missile && face.y>0 && dir.y<0) dir=dir.multiply(1,-.6,1);
            var branch=dir.scale(0.68+0.74*rng.nextDouble());
            if (missile) branch=branch.multiply(1,1.22,1).add(0,0.20,0);
            int j=stride-1+i*stride;
            cells[j]=new Cell(branch.scale(0.62),0.45f+rng.nextFloat()*0.26f,false,rng,missile);
            cells[j+1]=new Cell(branch,0.20f+rng.nextFloat()*0.21f,false,rng,missile);
            if (flash==null)
                cells[j+2]=new Cell(branch.scale(0.43+rng.nextDouble()*0.37),0.33f+rng.nextFloat()*0.20f,true,rng);
            if (missile) {
                cells[j].soot=true;
                cells[j+1].soot=true;
            }
        }
    }

    @Override public void tick() {
        if (++age>=lifetime || cells==null) {
            remove();
            return;
        }
        if (flash!=null) {
            flash.tick();
            if (!flash.isAlive()) flash=null;
        }
        // Retire spent cells once per tick, outside the depth-slice loop.
        if (age==FIRE_TICKS || !missile && age>=lifetime-SMOKE_VARIATION) {
            int live=0;
            for (int i=0;i<cellCount;i++) {
                if (cells[i].life>age) cells[live++]=cells[i];
            }
            java.util.Arrays.fill(cells,live,cellCount,null);
            cellCount=live;
            if (live==0) remove();
        }
    }
    @Override public void remove() {
        active.remove(this);
        super.remove();
    }
    @Override public ParticleRenderType getRenderType() { return sheet; }
    @Override public AABB getRenderBoundingBox(float partial) {
        return SkyEffectView.bounds(center,missile ? 36 : 8);
    }

    static final class Cell {
        final boolean missile;
        final Vec3 direction;
        final boolean fire;
        boolean soot;
        final int texture;
        final float size,phase,life,spin;
        float x,y,z,depth,r,opacity,ax,ay,az,bx,by,bz;
        int color,light;

        Cell(Vec3 direction,float size,boolean fire,RandomSource rng) {
            this(direction,size,fire,rng,false);
        }
        Cell(Vec3 direction,float size,boolean fire,RandomSource rng,boolean missile) {
            this.missile=missile;
            this.direction=direction;
            this.size=size;
            this.fire=fire;
            texture=fire ? 5+rng.nextInt(7) : rng.nextInt(5);
            phase=rng.nextFloat()*Mth.TWO_PI;
            spin=(rng.nextFloat()-0.5f)*0.19f;
            life=fire ? FIRE_TICKS*(.86f+rng.nextFloat()*.14f) : missile ? MISSILE_SMOKE_TICKS : SMOKE_TICKS-rng.nextFloat()*SMOKE_VARIATION;
        }

        void advance(float t,float expansion,Vector3f look,Vector3f right,Vector3f up,int ambient) {
            float f=t/life;
            if (f>=1) { opacity=0; return; }
            // Turbulence slows while the cloud continues to rise. Extending
            // the lifetime alone would fling the soot outside its volume.
            float motion=fire ? t*.42f : t/(1+0.022f*t);
            float curl=phase+motion*spin;
            float cos=Mth.cos(curl), sin=Mth.sin(curl);
            ax=right.x*cos+up.x*sin; ay=right.y*cos+up.y*sin; az=right.z*cos+up.z*sin;
            bx=up.x*cos-right.x*sin; by=up.y*cos-right.y*sin; bz=up.z*cos-right.z*sin;
            float drift=fire ? motion*0.014f : motion*0.024f;
            x=(float)direction.x*expansion+cos*drift;
            y=(float)direction.y*expansion+(fire ? drift*(1.1f+f)+0.005f*t : rise(missile ? t*0.18f : t)+drift*(0.15f+0.55f*f));
            z=(float)direction.z*expansion+sin*drift;
            depth=look.dot(x,y,z);
            if (fire) {
                r=size*(0.71f+0.38f*expansion)*(1-0.76f*f*f);
                color=DronePlume.temperature(1-f*.89f);
                opacity=(1-f*f)*0.97f;
                light=LightTexture.FULL_BRIGHT;
            } else {
                r=size*(0.59f+0.48f*expansion+0.72f*f);
                float heat=Math.max(0,1-t/(missile ? 24f : FIRE_TICKS));
                int grey=(int)(37+sin*10+direction.y*12+f*29);
                if (soot) grey=Math.max(10,grey-19);
                color=(grey+(int)(heat*84))<<16 | (grey+(int)(heat*9))<<8 | grey;
                opacity=(0.74f-0.50f*heat)*(missile ? 1-f*f*f*f*f*f : 1-f*f)*(1-0.32f*f);
                if (soot) opacity*=1.14f;
                // Hot gases remain translucent until the fireball cools.
                opacity*=FireDetail.sootFade(t,!missile);
                light=LightTexture.pack(Math.max(LightTexture.block(ambient),(int)(heat*15)),LightTexture.sky(ambient));
            }
        }
    }

    private static float rise(float t) { return 0.028f*t/(1+0.002f*t); }

    @Override public void render(VertexConsumer out,Camera camera,float partial) {
        if (cells==null || !isAlive()) return;
        if (flash!=null) flash.render(out,camera,partial);
        Vec3 eye=camera.getPosition();
        double distance=eye.distanceTo(center);
        float perspective=SkyEffectView.depthScale(distance);
        if (perspective<1) {
            if (sightline==null) sightline=new SkyEffectView.Sightline();
            if (sightline.blocked(eye,center,distance,perspective)) return;
        }
        float t=age+partial;
        float expansion=0.13f+0.92f*(1-(float)Math.exp(-t*0.67f));
        if (missile) expansion*=.46f+.54f*(1-(float)Math.exp(-t*.067f));
        // Keep the smoke legible at 1024 blocks. The hot core is only a
        // fraction of the volume and still cools on the normal timeline.
        float minRadius=5f*SkyEffectView.footprint(distance);
        float size=Math.max(radius,minRadius)*perspective;
        // For a hit beyond the loaded terrain, center holds the original point.
        // The entire volume scales together along its true sight line.
        float x=(float)(center.x-eye.x)*perspective;
        float y=(float)(center.y-eye.y)*perspective;
        float z=(float)(center.z-eye.z)*perspective;
        if (x*x+y*y+z*z<0.16f) return;
        var look=camera.getLookVector();
        camera.getLeftVector().negate(right);
        var up=camera.getUpVector();
        int ambient=VoxyView.loaded(level,center.x,center.z) ? super.getLightColor(partial) : LightTexture.pack(0,15);
        for (int i=0;i<cellCount;i++) {
            Cell cell=cells[i];
            cell.advance(t,expansion,look,right,up,ambient);
        }
        int slices=age<FIRE_TICKS ? layers : layers*2/3;
        if (age>80) slices=Math.min(slices,5);
        float spacing=(1.35f+2.65f*expansion)/slices;
        float density=Math.min(1.6f,spacing*5.2f)*Mth.clamp((lifetime-t)/OVERLAP_FADE,0,1);
        // Follow the projection of the rising cloud, including when looking
        // horizontally or down from above.
        float depthOffset=look.y*rise(missile ? t*0.18f : t);
        var clip=perspective<1 ? null : GasSpace.clipper(level,eye,x,y,z,5*size);
        if (clip!=null && clip.sealed()) return;
        for (int slice=0;slice<slices;slice++) {
            float plane=(slices*0.5f-0.5f-slice)*spacing+depthOffset;
            for (int i=0;i<cellCount;i++) {
                var c=cells[i];
                float dz=plane-c.depth;
                if (c.opacity*density<1/255f || Math.abs(dz)>=c.r) continue;
                // Slice a sphere at this depth. Centres are fixed in world
                // space, so turning the camera changes overlap and occlusion.
                float section=Mth.sqrt(c.r*c.r-dz*dz);
                float opacity=c.opacity*Math.min(1,section*3.2f)*density;
                if (!c.fire && missile) opacity=1-(float)Math.exp(-0.54f*opacity);
                if (opacity<1/255f) continue;
                float w=section*size;
                float cx=x+size*(c.x+look.x*dz);
                float cy=y+size*(c.y+look.y*dz);
                float cz=z+size*(c.z+look.z*dz);
                float ax=w*c.ax,ay=w*c.ay,az=w*c.az;
                float bx=w*c.bx,by=w*c.by,bz=w*c.bz;
                int color=c.color | (int)(255*Math.min(1,opacity))<<24;
                // A luminous density slice gives the core a soft edge even at close range.
                TextureAtlasSprite tex=textures.get(c.texture,PlumeDeck.LAST_FRAME);
                if (clip!=null) {
                    clip.corner(0,cx+ax-bx,cy+ay-by,cz+az-bz,1,1);
                    clip.corner(1,cx+ax+bx,cy+ay+by,cz+az+bz,1,0);
                    clip.corner(2,cx-ax+bx,cy-ay+by,cz-az+bz,0,0);
                    clip.corner(3,cx-ax-bx,cy-ay-by,cz-az-bz,0,1);
                    clip.emit(out,tex,color,c.light);
                    continue;
                }
                out.addVertex(cx+ax-bx,cy+ay-by,cz+az-bz).setUv(tex.getU1(),tex.getV1()).setColor(color).setLight(c.light);
                out.addVertex(cx+ax+bx,cy+ay+by,cz+az+bz).setUv(tex.getU1(),tex.getV0()).setColor(color).setLight(c.light);
                out.addVertex(cx-ax+bx,cy-ay+by,cz-az+bz).setUv(tex.getU0(),tex.getV0()).setColor(color).setLight(c.light);
                out.addVertex(cx-ax-bx,cy-ay-by,cz-az-bz).setUv(tex.getU0(),tex.getV1()).setColor(color).setLight(c.light);
            }
        }
    }
}
