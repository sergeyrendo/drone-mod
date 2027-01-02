package dev.kvn.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.kvn.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import ru.player.firesystem.client.FireLighting.Light;
import ru.player.firesystem.client.BlockFireClient.FireLight;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.opengl.GL30.*;

/** Client lighting only. Use the existing AFS block shadow volume and light budget. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class FireHeat {
    private record Flash(Vec3 position,long start,float energy,float radius,int life,Sight sight) {
        Flash(Vec3 position,long start,float energy,float radius,int life) {
            this(position,start,energy,radius,life,new Sight());
        }
    }

    /** Cover between the eye and a burst, renewed on the next tick or step of the eye. */
    private static final class Sight {
        private Vec3 from;
        private long checked;
        private boolean covered;

        boolean covered(Minecraft mc,Vec3 eye,Vec3 end,long now) {
            if (from!=null && checked==now && from.distanceToSqr(eye)<.0025) return covered;
            from=eye;
            checked=now;
            return covered=mc.level.clip(new ClipContext(eye,end,ClipContext.Block.VISUAL,
                    ClipContext.Fluid.NONE,mc.player)).getType()!=HitResult.Type.MISS;
        }
    }
    record Wave(Vec3 origin,float radius,float gain) {}
    private static final List<Flash> flashes=new ArrayList<>();
    private static final List<Flash> impacts=new ArrayList<>();
    private static ShaderInstance shader, fireLight;
    private static TextureTarget copy;
    private static List<Light> visible=List.of();
    private static long litTick;
    private static final Map<Long,FireLight> previous=new HashMap<>();
    private static final Map<Long,FireLight> current=new HashMap<>();
    private static long sampledAt=Long.MIN_VALUE;
    private static BlockPos grid;
    private static long dirty;
    private static final List<Caster> casters=new ArrayList<>();
    private record Caster(Entity entity,List<AABB> custom) {}

    @SubscribeEvent public static void register(RegisterShadersEvent e) throws IOException {
        e.registerShader(new ShaderInstance(e.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"fire_light"),DefaultVertexFormat.BLIT_SCREEN),s->fireLight=s);
        e.registerShader(new ShaderInstance(e.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"heat"),DefaultVertexFormat.POSITION_TEX),s->shader=s);
    }

    public static ShaderInstance lightingShader(ShaderInstance fallback) {
        return fireLight==null ? fallback : fireLight;
    }

    @SubscribeEvent public static void clear(LevelEvent.Unload e) {
        if (!e.getLevel().isClientSide()) return;
        flashes.clear();
        impacts.clear();
        visible=List.of();
        previous.clear();
        current.clear();
        casters.clear();
        sampledAt=Long.MIN_VALUE;
        grid=null;
        dirty=0;
        if (copy!=null) {
            copy.destroyBuffers();
            copy=null;
        }
    }

    static void impact(Vec3 pos,float scale) {
        impact(pos,scale,26);
    }

    static void impact(Vec3 pos,float scale,int life) {
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        long now=mc.level.getGameTime();
        for (var f:impacts)
            if (f.start==now && f.position.distanceToSqr(pos)<2.25 && f.energy>=scale) return;
        if (impacts.size()>=12) impacts.removeFirst();
        impacts.add(new Flash(pos,now,scale,0,life));
        float strength=mc.options.screenEffectScale().get().floatValue();
        flash(pos,(6+24*strength)*scale,Math.min(20,15*scale),Math.round(life*.85f));
    }

    public static void flash(Vec3 pos,float energy,float radius,int life) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || SkyEffectView.range(mc,pos)>48) return;
        long now=mc.level.getGameTime();
        for (var f:flashes)
            if (f.start==now && f.position.distanceToSqr(pos)<2.25 && f.energy>=energy) return;
        if (flashes.size()>=12) flashes.removeFirst();
        flashes.add(new Flash(pos,now,energy,radius,life));
    }

    // AFS groups nearby flames by a stable cell key. The sorted light order
    // can change as the camera moves and must not be used for interpolation.
    public static List<FireLight> smooth(List<FireLight> sources,float partial) {
        long tick=Minecraft.getInstance().level.getGameTime();
        if (tick!=sampledAt) {
            previous.clear();
            if (tick==sampledAt+1) previous.putAll(current);
            current.clear();
            for (var light:sources) current.put(light.key(),light);
            sampledAt=tick;
        }
        var result=new ArrayList<FireLight>(sources.size());
        for (var light:sources) {
            var old=previous.get(light.key());
            result.add(old==null ? light : new FireLight(light.key(),old.pos().lerp(light.pos(),partial),
                    Mth.lerp(partial,old.energy(),light.energy()),Mth.lerp(partial,old.radius(),light.radius())));
        }
        return result;
    }

    public static void markChanged(BlockPos pos) {
        if (grid==null) return;
        int x=pos.getX()-grid.getX(), y=pos.getY()-grid.getY(), z=pos.getZ()-grid.getZ();
        if (x>=0 && x<96 && y>=0 && y<48 && z>=0 && z<96) dirty|=1L<<y;
    }

    public static int nextChanged(BlockPos origin) {
        if (!origin.equals(grid)) { grid=origin; dirty=0; }
        if (dirty==0) return -1;
        int y=Long.numberOfTrailingZeros(dirty);
        dirty&=dirty-1;
        return y;
    }

    public static List<Light> lights(List<Light> fire,Vec3 eye,float partial) {
        visible=List.of();
        if (fire.isEmpty() && flashes.isEmpty()) return fire;
        var mc=Minecraft.getInstance();
        long now=mc.level.getGameTime();
        int limit=FireDetail.budget(mc.options.particles().get(),6);
        var result=new ArrayList<Light>(limit+flashes.size());
        float time=(now%24000)+partial;
        for (Light l:fire) {
            float fade=FireDetail.fade(l.pos().distanceToSqr(eye),64);
            if (fade==0 || result.size()==limit) break;
            // A small, continuous shift of the flame centre moves the shadow tip.
            float phase=(float)((l.pos().x*2.1+l.pos().z*1.7)%6.283185);
            float a=Mth.sin(time*.47f+phase), b=Mth.sin(time*.79f-phase);
            var pos=l.pos().add(.064*a,.085*b,.055*Mth.cos(time*.36f+phase));
            float power=Math.min(6,l.energy()*(1.7f+.105f*a+.057f*b))*fade;
            result.add(new Light(pos,power,Math.min(20,l.radius()*1.35f)));
        }
        if (!flashes.isEmpty()) {
            flashes.removeIf(f->now-f.start>=f.life || now<f.start);
            for (var f:flashes) {
                float k=FireDetail.flashFade(now-f.start+partial,f.life);
                if (k>.005f) result.add(new Light(f.position,f.energy*k,f.radius*(.65f+.35f*k)));
            }
            // Reserve room for a bright burst even in a cluster of small flames.
            result.sort(Comparator.comparingDouble(l->(16+l.pos().distanceToSqr(eye))/Math.max(.001,l.energy())));
            if (result.size()>limit) result.subList(limit,result.size()).clear();
        }
        return result;
    }

    // Entity shadows render before the light pass. Use the last completed pass
    // and only suppress the round decal if the light reaches the caster.
    public static boolean casts(Entity e) {
        if (visible.isEmpty() || Display.capturing() || e.level().getGameTime()-litTick>1
                || !(e instanceof LivingEntity || e instanceof SkyRanger || e instanceof Drone)) return false;
        Vec3 at=e.getBoundingBox().getCenter();
        for (var light:visible) {
            float range=Math.min(9,light.radius()*.70f);
            if (light.energy()>.45 && light.pos().distanceToSqr(at)<range*range &&
                    e.level().clip(new ClipContext(at,light.pos(),ClipContext.Block.VISUAL,
                            ClipContext.Fluid.NONE,e)).getType()==HitResult.Type.MISS) return true;
        }
        return false;
    }

    // Keep the entity query and third-party hooks at tick rate. Reproject
    // only the nearby casters at the same partial tick as their actual models.
    public static void beginCasters() { casters.clear(); }

    public static List<AABB> remember(Entity e,List<AABB> custom) {
        if (custom!=null || e instanceof LivingEntity || e instanceof SkyRanger || e instanceof Drone || e.isMultipartEntity())
            casters.add(new Caster(e,custom));
        return custom!=null ? custom : shadow(e);
    }

    public static List<AABB> frameBoxes(ClientLevel level) {
        var boxes=new ArrayList<AABB>(64);
        for (var c:casters) {
            Entity e=c.entity;
            if (e.isRemoved() || e.level()!=level) continue;
            var shape=c.custom!=null ? c.custom : shadow(e);
            if (shape!=null) boxes.addAll(shape);
            if (boxes.size()>=64) break;
        }
        return boxes;
    }

    /** AFS accepts up to 64 world-space boxes shared by all nearby casters.
     * Use only the major body panels, with separate shoulders and moving feet. */
    public static List<AABB> shadow(Entity e) {
        return shadow(e,Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false));
    }

    public static List<AABB> shadow(Entity e,float partial) {
        if (e.isInvisible() || e.isSpectator()) return List.of();
        if (e instanceof SkyRanger sky) {
            var boxes=new ArrayList<AABB>(20);
            var wheels=new ArrayList<AABB>(8);
            int lastWheel=-1;
            for (var b:new SkyArmor(sky,partial).boxes()) {
                double volume=8*b.half.x*b.half.y*b.half.z;
                // The three collision chords of a tyre share a single silhouette.
                if (b.part==OrientedBox.Part.TRACK && sky instanceof Pantsir) {
                    if (lastWheel!=b.index) wheels.add(b.bounds);
                    lastWheel=b.index;
                    continue;
                }
                if (volume<(b.part==OrientedBox.Part.HATCH ? .15 : .85)) continue;
                if (b.half.z>2) {
                    // A long diagonal chassis would otherwise fill its entire
                    // axis-aligned bounding rectangle, including empty ground.
                    int segments=(int)Math.ceil(b.half.z/1.5);
                    var axis=new Vec3(b.rotation.transform(new org.joml.Vector3f(0,0,1)));
                    var cut=axis.scale(b.half.z*(1-1.0/segments));
                    var slice=b.bounds.deflate(Math.abs(cut.x),Math.abs(cut.y),Math.abs(cut.z));
                    for (int i=0;i<segments;i++) boxes.add(slice.move(cut.scale(2.*i/(segments-1)-1)));
                } else boxes.add(b.bounds);
            }
            boxes.addAll(wheels);
            if (boxes.size()>24) boxes.subList(24,boxes.size()).clear();
            return boxes;
        }
        if (e instanceof Drone drone) {
            // Local fire lights take boxes rather than sun projection maps.
            // Keep the gaps between the wings and avoid flicker from spinning blades.
            var boxes=new ArrayList<AABB>(16);
            for (var b:new Airframe(drone,partial).boxes()) {
                // The bounds of a whole swept wing would also cover the air ahead of it.
                if (b instanceof Taper taper && taper.length()>1) {
                    boxes.addAll(taper.slices(3));
                } else if (Math.max(b.half.x,Math.max(b.half.y,b.half.z))>.2) switch (b.part) {
                    case BODY, ARM, MOTOR, POD, RACK -> boxes.add(b.bounds);
                    default -> {}
                }
                if (boxes.size()>=16) break;
            }
            return boxes;
        }
        Vec3 p=e.getPosition(partial);
        if (!(e instanceof LivingEntity living) || !(e instanceof Player || e instanceof Zombie || e instanceof AbstractSkeleton)
                || e.isPassenger() || e.getBbHeight()<e.getBbWidth()*1.8f)
            return e instanceof LivingEntity || e.isMultipartEntity() ?
                    List.of(e.getBoundingBox().move(p.subtract(e.position()))) : null;
        float yaw=Mth.rotLerp(partial,living.yBodyRotO,living.yBodyRot)*Mth.DEG_TO_RAD;
        double w=e.getBbWidth(),h=e.getBbHeight();
        var across=new Vec3(Mth.cos(yaw),0,Mth.sin(yaw));
        var ahead=new Vec3(-across.z,0,across.x);
        float stride=Mth.cos(living.walkAnimation.position(partial)*.6662f)*living.walkAnimation.speed(partial);
        Vec3 bend=ahead.scale(e.isCrouching()?.24*w:0);
        var boxes=new ArrayList<AABB>(6);
        boxes.add(AABB.ofSize(p.add(bend).add(0,h*.86,0),.83*w,.28*h,.83*w));
        boxes.add(AABB.ofSize(p.add(bend.scale(.5)).add(0,h*.56,0),.82*w,.38*h,.82*w));
        for (int side=-1;side<=1;side+=2) {
            var swing=ahead.scale(stride*side*w*.42);
            boxes.add(AABB.ofSize(p.add(across.scale(side*.21*w)).add(swing).add(0,h*.20,0),w*.41,h*.4,w*.41));
            boxes.add(AABB.ofSize(p.add(across.scale(side*.59*w)).subtract(swing).add(0,h*.56,0),w*.38,h*.38,w*.38));
        }
        return boxes;
    }

    // Sample a separate image so no framebuffer is read while being written.
    // The world depth texture occludes the refracted column behind nearby walls.
    public static void draw(RenderLevelStageEvent event,List<Light> lights) {
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        visible=lights;
        litTick=mc.level.getGameTime();
        apply(event,lights,null,0,null,null);
    }

    // Resolve the brief atmospheric glow after smoke, even when the scene has
    // no burning blocks. Use only the strongest visible source per frame.
    @SubscribeEvent public static void glow(RenderLevelStageEvent event) {
        if (impacts.isEmpty() || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null || shader==null) return;
        long now=mc.level.getGameTime();
        impacts.removeIf(f->now<f.start || now-f.start>=f.life);
        var camera=event.getCamera();
        Vec3 eye=camera.getPosition();
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float best=0;
        Vec3 centre=null;
        double focal=Math.max(1,Math.abs(event.getProjectionMatrix().m11())*mc.getMainRenderTarget().height*.5);
        var look=new Vec3(camera.getLookVector());
        Wave first=null,second=null;
        for (var f:impacts) {
            float age=now-f.start+partial;
            Vec3 point=f.position.add(0,Math.min(age,18)*.048,0);
            Vec3 delta=point.subtract(eye);
            double distance=delta.length();
            if (distance>SkyBurst.VIEW_RANGE || delta.dot(look)<0) continue;
            float pulse=FireDetail.impactFade(age,f.life);
            float strength=distance<=240 ? (float)(pulse*f.energy/(1+distance*distance/3600)) : 0;
            float gain=FireDetail.waveGain(age,f.energy);
            if (strength<=best && (gain<=0 || second!=null && gain<=second.gain)) continue;
            double reach=Math.min(distance,mc.gameRenderer.getRenderDistance());
            Vec3 end=reach<distance ? eye.lerp(f.position,reach/distance) : f.position;
            if (f.sight.covered(mc,eye,end,now)) continue;
            if (gain>0) {
                float projection=SkyEffectView.depthScale(distance);
                float size=FireDetail.waveScale(f.energy,(float)(distance/focal));
                var wave=new Wave(f.position.subtract(eye).scale(projection),FireDetail.waveRadius(age,size)*projection,gain);
                if (first==null || gain>first.gain) { second=first; first=wave; }
                else if (second==null || gain>second.gain) second=wave;
            }
            if (strength>best) {
                best=strength;
                centre=delta;
            }
        }
        if (best>.004f || first!=null) apply(event,List.of(),best>.004f ? centre : null,best,first,second);
    }

    static TextureTarget scratch() {
        var target=Minecraft.getInstance().getMainRenderTarget();
        int w=target.width,h=target.height;
        if (copy==null || copy.isStencilEnabled()!=target.isStencilEnabled()) {
            if (copy!=null) copy.destroyBuffers();
            copy=new TextureTarget(w,h,true,Minecraft.ON_OSX);
            if (target.isStencilEnabled()) copy.enableStencil();
            copy.setFilterMode(GL_LINEAR);
        } else if (copy.width!=w || copy.height!=h) {
            copy.resize(w,h,Minecraft.ON_OSX);
            copy.setFilterMode(GL_LINEAR);
        }
        return copy;
    }

    /** Screen rectangle of a box given relative to the camera, or null when it is out of view. */
    static float[] area(AABB box,Matrix4f view) {
        var p=new org.joml.Vector4f();
        float x0=1,y0=1,x1=-1,y1=-1;
        for (int i=0;i<8;i++) {
            p.set((float)((i&1)==0?box.minX:box.maxX),
                    (float)((i&2)==0?box.minY:box.maxY),(float)((i&4)==0?box.minZ:box.maxZ),1).mul(view);
            if (p.w<.01f) return new float[]{-1,-1,1,1};
            x0=Math.min(x0,p.x/p.w); y0=Math.min(y0,p.y/p.w);
            x1=Math.max(x1,p.x/p.w); y1=Math.max(y1,p.y/p.w);
        }
        x0=Math.max(-1,x0); x1=Math.min(1,x1);
        y0=Math.max(-1,y0); y1=Math.min(1,y1);
        return x0>=x1 || y0>=y1 ? null : new float[]{x0,y0,x1,y1};
    }

    /** Copy part of the frame to the same pixels of the scratch target. */
    static void copy(RenderTarget target,int parts,float x0,float y0,float x1,float y1) {
        int w=target.width,h=target.height;
        int left=Math.max(0,Mth.floor((x0*.5f+.5f)*w)-2),bottom=Math.max(0,Mth.floor((y0*.5f+.5f)*h)-2);
        int right=Math.min(w,Mth.ceil((x1*.5f+.5f)*w)+2),top=Math.min(h,Mth.ceil((y1*.5f+.5f)*h)+2);
        GlStateManager._glBindFramebuffer(GL_READ_FRAMEBUFFER,target.frameBufferId);
        GlStateManager._glBindFramebuffer(GL_DRAW_FRAMEBUFFER,copy.frameBufferId);
        GlStateManager._glBlitFrameBuffer(left,bottom,right,top,left,bottom,right,top,parts,GL_NEAREST);
    }

    // The refraction moves a sample by up to .022 of the screen.
    private static final float SHIFT=.05f;

    // Pixels outside this rectangle would only be written back unchanged.
    static float[] affected(Matrix4f view,List<Light> lights,Vec3 eye,Wave first,Wave second,float pixel) {
        float[] all=null;
        int count=0;
        for (var light:lights) {
            Vec3 delta=light.pos().subtract(eye);
            if (delta.lengthSqr()>24*24 || light.energy()<.08f) continue;
            // The bounds of the shader's stretched column of hot air.
            all=union(all,area(AABB.ofSize(delta.add(0,1.15,0),2.3,4.4,2.3),view));
            if (++count==4) break;
        }
        for (var wave:new Wave[]{first,second}) {
            if (wave==null) continue;
            double outer=wave.radius+Math.max(.15+.19*wave.radius,1.65*pixel*(wave.origin.length()+wave.radius));
            all=union(all,area(AABB.ofSize(wave.origin,2*outer,2*outer,2*outer),view));
        }
        return all;
    }

    private static float[] union(float[] a,float[] b) {
        if (a==null) return b;
        if (b==null) return a;
        return new float[]{Math.min(a[0],b[0]),Math.min(a[1],b[1]),Math.max(a[2],b[2]),Math.max(a[3],b[3])};
    }

    private static void waveUniform(String name,Wave wave) {
        var uniform=shader.safeGetUniform(name);
        if (wave==null) uniform.set(0f,0f,0f,0f);
        else uniform.set((float)wave.origin.x,(float)wave.origin.y,(float)wave.origin.z,wave.radius);
    }

    private static void apply(RenderLevelStageEvent event,List<Light> lights,Vec3 burst,float energy,Wave first,Wave second) {
        var mc=Minecraft.getInstance();
        float gain=mc.options.screenEffectScale().get().floatValue();
        if (shader==null || mc.player==null || (lights.isEmpty() && burst==null && first==null) || gain<=0 ||
                event.getCamera().getFluidInCamera()!=FogType.NONE || mc.options.particles().get()==ParticleStatus.MINIMAL) return;
        Vec3 eye=event.getCamera().getPosition();
        float warmth=0;
        int count=0;
        for (var light:lights) {
            Vec3 delta=light.pos().subtract(eye);
            double d=delta.lengthSqr();
            if (d>24*24 || light.energy()<.08f) continue;
            float power=Math.min(1,light.energy()*.62f)*FireDetail.fade(d,24);
            if (d<49 && mc.level.clip(new ClipContext(eye,light.pos(),ClipContext.Block.VISUAL,
                    ClipContext.Fluid.NONE,mc.player)).getType()==HitResult.Type.MISS)
                warmth+=power*(float)Math.pow(1-Math.sqrt(d)/7,2);
            shader.safeGetUniform("Source"+count).set((float)delta.x,(float)delta.y,(float)delta.z,power);
            if (++count==4) break;
        }
        if (count==0 && burst==null && first==null) return;
        waveUniform("Wave0",first);
        waveUniform("Wave1",second);
        shader.safeGetUniform("WaveGain").set(first==null ? 0f : first.gain,second==null ? 0f : second.gain);
        if (burst==null) shader.safeGetUniform("Burst").set(0f,0f,0f,0f);
        else shader.safeGetUniform("Burst").set((float)burst.x,(float)burst.y,(float)burst.z,energy);
        while (count<4) shader.safeGetUniform("Source"+count++).set(0f,0f,0f,0f);
        var target=mc.getMainRenderTarget();
        int w=target.width,h=target.height;
        var view=new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        float[] area=burst!=null || warmth>0 ? new float[]{-1,-1,1,1} :
                affected(view,lights,eye,first,second,2f/(h*Math.abs(event.getProjectionMatrix().m11())));
        if (area==null) return;
        scratch();
        var oldShader=RenderSystem.getShader();
        int old0=RenderSystem.getShaderTexture(0),old1=RenderSystem.getShaderTexture(1);
        try {
            copy(target,GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT,area[0]-SHIFT,area[1]-SHIFT,area[2]+SHIFT,area[3]+SHIFT);
            target.bindWrite(true);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableBlend();
            RenderSystem.setShader(()->shader);
            RenderSystem.setShaderTexture(0,copy.getColorTextureId());
            RenderSystem.setShaderTexture(1,copy.getDepthTextureId());
            float t=(mc.level.getGameTime()%24000+event.getPartialTick().getGameTimeDeltaPartialTick(false))*.05f;
            shader.safeGetUniform("Heat").set(t,Math.min(warmth,1),gain,(float)h/w);
            shader.safeGetUniform("InverseView").set(view.invert());
            var quad=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
            quad.addVertex(area[0],area[1],0).setUv(.5f+.5f*area[0],.5f+.5f*area[1]);
            quad.addVertex(area[2],area[1],0).setUv(.5f+.5f*area[2],.5f+.5f*area[1]);
            quad.addVertex(area[2],area[3],0).setUv(.5f+.5f*area[2],.5f+.5f*area[3]);
            quad.addVertex(area[0],area[3],0).setUv(.5f+.5f*area[0],.5f+.5f*area[3]);
            BufferUploader.drawWithShader(quad.buildOrThrow());
        } finally {
            target.bindWrite(true);
            RenderSystem.setShaderTexture(0,old0);
            RenderSystem.setShaderTexture(1,old1);
            RenderSystem.setShader(()->oldShader);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
        }
    }
}
