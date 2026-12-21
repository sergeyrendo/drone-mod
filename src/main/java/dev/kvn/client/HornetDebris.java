package dev.kvn.client;

import com.mojang.math.Axis;
import dev.kvn.Hornet;
import dev.kvn.HornetBurst;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Quaternionf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static dev.kvn.client.HornetSkin.Face;

/** Short-lived render fragments. No extra save data, item drops or collision entities. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class HornetDebris {
    private static final ArrayDeque<Piece> pieces=new ArrayDeque<>();
    private static final int LIMIT=52, LIFE=160;

    public static void trail(Vec3 p, Vec3 motion) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || p.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition())>192*192) return;
        int stride=mc.options.particles().get()==ParticleStatus.ALL ? 2 : 4;
        if (mc.level.getGameTime()%stride!=0) return;
        PantsirSmoke.emit(p,motion.scale(.13).add(0,.06,0),.35f,26,0x45413e,.52f);
        mc.level.addParticle(ParticleTypes.FLAME,p.x,p.y,p.z,0,.04,0);
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            pieces.clear();
            HornetSkin.clear();
        }
    }

    public static void play(HornetBurst burst) {
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        Vec3 p=burst.center();
        double distance=mc.gameRenderer.getMainCamera().getPosition().distanceTo(p);
        int step=mc.options.particles().get()==ParticleStatus.MINIMAL || distance>92 ? 4 :
                mc.options.particles().get()==ParticleStatus.DECREASED || distance>40 ? 2 : 1;
        var cloud=mc.particleEngine.createParticle(KvnMod.SKY_HIT.get(),p.x,p.y,p.z,0,0,0);
        if (cloud instanceof SkyBlast volume) volume.igniteHornet(burst.id(),step);
        if (distance>128) return;
        var rng=RandomSource.create(burst.id()*0x9e3779b97f4a7c15L);
        var models=mc.getModelManager();
        var plane=mc.level.getEntity(burst.id()) instanceof Hornet h ? h : null;
        // Shear the wing panels and fuselage into separate, textured pieces.
        // Every polygon that straddles a fracture is divided at that plane.
        List<Face> center=HornetSkin.surface(models.getModel(HornetModels.BODY),plane,burst.cuts());
        for (int side:new int[]{-1,1}) {
            var wing=new ArrayList<Face>();
            var rest=new ArrayList<Face>();
            split(center,new Vec3(side,0,.06),.156,rest,wing);
            center=rest;
            for (double offset: step==1 ? new double[]{1.09,.62} : new double[0]) {
                var tip=new ArrayList<Face>();
                var root=new ArrayList<Face>();
                split(wing,new Vec3(side,0,rng.nextDouble()-.5),offset,root,tip);
                add(tip,burst,burst.rotation(),rng);
                wing=root;
            }
            add(wing,burst,burst.rotation(),rng);
        }
        for (double z:step==1 ? new double[]{.88,.35,-.14,-.63,-.99} : new double[]{.44,-.62}) {
            var front=new ArrayList<Face>();
            var back=new ArrayList<Face>();
            split(center,new Vec3(.5-rng.nextDouble(),.32,1),z,back,front);
            add(front,burst,burst.rotation(),rng);
            center=back;
        }
        add(center,burst,burst.rotation(),rng);
        if (burst.propeller() && step==1) {
            var prop=HornetSkin.original(models.getModel(HornetModels.PROP));
            add(prop,burst,new Quaternionf(burst.rotation()).rotateZ(burst.rotor()),rng);
        }
    }

    private static void split(List<Face> faces,Vec3 axis,double offset,List<Face> a,List<Face> b) {
        for (var face:faces) face.split(axis,offset,a,b);
    }

    private static void add(List<Face> faces,HornetBurst burst,Quaternionf rotation,RandomSource rng) {
        if (faces.isEmpty()) return;
        if (pieces.size()>=LIMIT) pieces.removeFirst();
        pieces.addLast(new Piece(faces,burst,rotation,rng));
    }

    private static final class Piece {
        final List<Face> faces;
        final Vec3 pivot;
        final Quaternionf rotation;
        final float spin,tilt;
        Vec3 previous,pos,velocity;
        int age;
        int settledAt;

        Piece(List<Face> faces,HornetBurst burst,Quaternionf rotation,RandomSource random) {
            this.faces=faces;
            this.rotation=rotation;
            Vec3 sum=Vec3.ZERO;
            int count=0;
            for (var f:faces) for(var v:f.points()) { sum=sum.add(v.pos()); count++; }
            pivot=sum.scale(1.0/count);
            Vec3 offset=new Vec3(rotation.transform(pivot.toVector3f()));
            pos=previous=burst.center().add(offset);
            velocity=burst.velocity().scale(.43).add(offset.normalize().scale(.24+.35*random.nextDouble()))
                    .offsetRandom(random,.72f).add(0,.24,0);
            spin=(random.nextFloat()-.5f)*.72f;
            tilt=(random.nextFloat()-.5f)*.49f;
        }

        boolean tick(Minecraft mc) {
            if (++age>=LIFE) return true;
            previous=pos;
            if (settledAt!=0) return false;
            velocity=velocity.scale(.974).add(0,-.043,0);
            var next=pos.add(velocity);
            if (mc.level.hasChunkAt(BlockPos.containing(next))) {
                var hit=mc.level.clip(new ClipContext(pos,next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
                if (hit.getType()==HitResult.Type.BLOCK) {
                    Vec3 normal=Vec3.atLowerCornerOf(hit.getDirection().getNormal());
                    next=hit.getLocation().add(normal.scale(.075));
                    velocity=velocity.subtract(normal.scale(1.55*velocity.dot(normal))).scale(.52);
                    if (normal.y>0 && velocity.lengthSqr()<.012) settledAt=age;
                }
            }
            pos=next;
            return false;
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.isPaused() || mc.level==null || mc.player==null) return;
        pieces.removeIf(p->p.tick(mc));
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || pieces.isEmpty()) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        var pose=event.getPoseStack();
        var buffers=mc.renderBuffers().bufferSource();
        var out=buffers.getBuffer(HornetSkin.TYPE);
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (var piece:pieces) {
            Vec3 world=piece.previous.lerp(piece.pos,partial);
            if (!event.getFrustum().isVisible(AABB.ofSize(world,2,2,2))) continue;
            Vec3 at=world.subtract(event.getCamera().getPosition());
            pose.pushPose();
            pose.translate(at.x,at.y,at.z);
            pose.mulPose(piece.rotation);
            float time=piece.age-1+partial;
            float spinTime=piece.settledAt==0 ? time : Math.min(time,piece.settledAt);
            pose.mulPose(Axis.XP.rotation(piece.spin*spinTime));
            pose.mulPose(Axis.ZP.rotation(piece.tilt*spinTime));
            float scale=Mth.clamp((LIFE-time)/14,0,1);
            pose.scale(scale,scale,scale);
            pose.translate(-piece.pivot.x,-piece.pivot.y,-piece.pivot.z);
            HornetSkin.draw(piece.faces,pose,out,LevelRenderer.getLightColor(mc.level,BlockPos.containing(world)));
            pose.popPose();
        }
        buffers.endBatch(HornetSkin.TYPE);
    }
}
