package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kvn.KvnMod;
import dev.kvn.PantsirMissile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.EnumSet;

@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class PantsirMissileRenderer extends EntityRenderer<PantsirMissile> {
    private static final ResourceLocation SKIN=ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"textures/entity/pantsir_57e6.png");
    private static final ResourceLocation WHITE=ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png");
    private static final java.util.Map<PantsirMissile,PantsirSmoke.Trail> TRAILS=new java.util.WeakHashMap<>();
    private static final ModelPart.Cube FLAME=new ModelPart.Cube(0,0,-0.72f,-0.72f,PantsirMissile.LENGTH*16,
            1.44f,1.44f,4.5f,0,0,0,false,64,64,EnumSet.allOf(Direction.class));

    private PantsirMissileRenderer(EntityRendererProvider.Context context) { super(context); }

    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(KvnMod.PANTSIR_MISSILE.get(),PantsirMissileRenderer::new);
    }

    @Override public ResourceLocation getTextureLocation(PantsirMissile missile) { return SKIN; }

    @Override public void render(PantsirMissile missile,float yaw,float t,PoseStack pose,MultiBufferSource buffers,int light) {
        var rail=missile.rail(t);
        if (rail!=null && missile.exposed(t)<=0) return;
        pose.pushPose();
        if (rail!=null) {
            Vec3 offset=rail.at(missile.exposed(t)).subtract(missile.getPosition(t));
            pose.translate(offset.x,offset.y,offset.z);
            var axis=rail.axis().toVector3f();
            pose.mulPose(new org.joml.Quaternionf().rotationTo(0,0,-1,axis.x,axis.y,axis.z));
        } else {
            pose.mulPose(Axis.YP.rotationDegrees(180-Mth.rotLerp(t,missile.yRotO,missile.getYRot())));
            pose.mulPose(Axis.XP.rotationDegrees(-Mth.rotLerp(t,missile.xRotO,missile.getXRot())));
            FLAME.compile(pose.last(),buffers.getBuffer(RenderType.entityCutoutNoCull(WHITE)),
                    LightTexture.FULL_BRIGHT,OverlayTexture.NO_OVERLAY,0xffffbc55);
        }
        float k=PantsirMissile.SCALE;
        pose.scale(k,k,k);
        PantsirModel.ammo("57e6",pose,buffers.getBuffer(RenderType.entityCutoutNoCull(SKIN)),light);
        pose.popPose();
    }

    @SubscribeEvent public static void trail(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof PantsirMissile m) || !m.level().isClientSide || m.tickCount<2) return;
        var rail=m.rail(1);
        var trail=TRAILS.computeIfAbsent(m,key->new PantsirSmoke.Trail(key.launchTick()));
        if (rail!=null) {
            trail.tail=rail.mouth();
            return;
        }
        var prev=m.getPosition(0);
        Vec3 step=m.position().subtract(prev);
        double distance=step.length();
        if (distance<0.01) return;
        var tail=m.position().subtract(step.scale(PantsirMissile.LENGTH/distance));
        smoke(trail,tail);
    }

    static void finish(int id,Vec3 impact) {
        if (Minecraft.getInstance().level.getEntity(id) instanceof PantsirMissile m) {
            var trail=TRAILS.remove(m);
            if (trail!=null) smoke(trail,impact);
        }
    }

    private static void smoke(PantsirSmoke.Trail trail,Vec3 tail) {
        Vec3 start=trail.tail;
        trail.tail=tail;
        if (start==null) return;
        var mc=Minecraft.getInstance();
        var rng=mc.level.random;
        double distance=start.distanceTo(tail);
        if (distance>3*PantsirMissile.MAX_STEP+PantsirMissile.LENGTH || distance<0.01) return;
        trail.length+=distance;
        var eye=mc.gameRenderer.getMainCamera().getPosition();
        double range=Math.min(start.distanceTo(eye),tail.distanceTo(eye));
        int limit=VoxyView.active() ? dev.kvn.SkyBurst.VIEW_RANGE : 256;
        if (range>limit+distance) return;
        var mode=mc.options.particles().get();
        double spacing=mode==ParticleStatus.MINIMAL || range>100 ? 1.4 :
                mode==ParticleStatus.DECREASED || range>50 ? 0.85 : 0.42;
        if (range>256) spacing=Math.max(spacing,Math.min(4.0,range*0.004));
        int count=Mth.ceil(distance/spacing);
        for (int i=0;i<count;i++) {
            var point=tail.lerp(start,(double)i/count);
            if (point.distanceToSqr(eye)>limit*limit) continue;
            var rise=Vec3.ZERO.offsetRandom(rng,0.026f).add(0.006,0.018,0);
            PantsirSmoke.trail(point,rise,(float)(0.6+0.24*spacing)+0.18f*rng.nextFloat(),
                    rng.nextBoolean()?0xfff9e9:0xd9d9d6,trail,trail.length-distance*i/count);
        }
    }
}
