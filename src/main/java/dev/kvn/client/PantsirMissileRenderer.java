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
    private static final ResourceLocation SKIN=ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png");
    private static final int WHITE=0xffebe5d3, DARK=0xff393934, OLIVE=0xff84826a;
    private static final float LENGTH=42;
    private static final java.util.Map<PantsirMissile,Vec3> NOZZLES=new java.util.WeakHashMap<>();
    private record Section(ModelPart.Cube cube,int color) {
        Section(float z,float width,float length,int color) {
            this(box(-width/2,-width/2,z,width,width,length),color);
        }
    }
    private static ModelPart.Cube box(float x,float y,float z,float w,float h,float d) {
        return new ModelPart.Cube(0,0,x,y,z,w,h,d,0,0,0,false,64,64,EnumSet.allOf(Direction.class));
    }
    private static final Section[] BODY={
            new Section(0,0.6f,1.8f,DARK),new Section(1.8f,1.1f,2,WHITE),
            new Section(3.8f,1.6f,3,WHITE),new Section(6.8f,1.7f,1,DARK),
            new Section(7.8f,1.75f,14,WHITE),new Section(21.8f,2.2f,1.2f,OLIVE),
            new Section(23,2.6f,12,WHITE),new Section(35,2.7f,1,DARK),
            new Section(36,2.6f,5,OLIVE),new Section(41,2,1,DARK)};
    private static final ModelPart.Cube FIN=box(-0.1f,1.1f,36,0.2f,2.1f,4.8f);
    private static final ModelPart.Cube FLAME=box(-0.72f,-0.72f,LENGTH,1.44f,1.44f,4.5f);

    private PantsirMissileRenderer(EntityRendererProvider.Context context) { super(context); }

    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(KvnMod.PANTSIR_MISSILE.get(),PantsirMissileRenderer::new);
    }

    @Override public ResourceLocation getTextureLocation(PantsirMissile missile) { return SKIN; }

    @Override public void render(PantsirMissile missile,float yaw,float t,PoseStack pose,MultiBufferSource buffers,int light) {
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(180-Mth.rotLerp(t,missile.yRotO,missile.getYRot())));
        pose.mulPose(Axis.XP.rotationDegrees(-Mth.rotLerp(t,missile.xRotO,missile.getXRot())));
        pose.mulPose(Axis.ZP.rotationDegrees(45+(missile.tickCount+t)*16));
        var out=buffers.getBuffer(RenderType.entityCutoutNoCull(SKIN));
        for (var part:BODY) part.cube.compile(pose.last(),out,light,OverlayTexture.NO_OVERLAY,part.color);
        if (missile.tickCount>=3) {
            for (int i=0;i<4;i++) {
                pose.mulPose(Axis.ZP.rotationDegrees(90));
                FIN.compile(pose.last(),out,light,OverlayTexture.NO_OVERLAY,DARK);
            }
            FLAME.compile(pose.last(),out,LightTexture.FULL_BRIGHT,OverlayTexture.NO_OVERLAY,0xffffbc55);
        }
        pose.popPose();
    }

    @SubscribeEvent public static void trail(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof PantsirMissile m) || !m.level().isClientSide || m.tickCount<2) return;
        var prev=m.getPosition(0);
        Vec3 step=m.position().subtract(prev);
        double distance=step.length();
        if (distance<0.01 || distance>12) return;
        var tail=m.position().subtract(step.scale(LENGTH/(16*distance)));
        var old=NOZZLES.put(m,tail);
        if (old==null) return;
        smoke(old,tail);
    }

    static void finish(int id,Vec3 impact) {
        if (Minecraft.getInstance().level.getEntity(id) instanceof PantsirMissile m) {
            var tail=NOZZLES.remove(m);
            if (tail!=null) smoke(tail,impact);
        }
    }

    private static void smoke(Vec3 start,Vec3 tail) {
        var mc=Minecraft.getInstance();
        var rng=mc.level.random;
        double distance=start.distanceTo(tail);
        if (distance>24 || distance<0.01) return;
        double range=tail.distanceTo(mc.gameRenderer.getMainCamera().getPosition());
        if (range>256) return;
        var mode=mc.options.particles().get();
        double spacing=mode==ParticleStatus.MINIMAL || range>100 ? 1.4 :
                mode==ParticleStatus.DECREASED || range>50 ? 0.85 : 0.42;
        int count=Mth.ceil(distance/spacing);
        for (int i=0;i<count;i++) {
            var point=tail.lerp(start,(double)i/count);
            var rise=Vec3.ZERO.offsetRandom(rng,0.026f).add(0.006,0.018,0);
            PantsirSmoke.emit(point,rise,(float)(0.6+0.24*spacing)+0.18f*rng.nextFloat(),
                    51,rng.nextBoolean()?0xfff9e9:0xd9d9d6,0.73f);
        }
    }
}
