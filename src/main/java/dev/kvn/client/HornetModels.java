package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kvn.Hornet;
import dev.kvn.KvnMod;
import dev.kvn.Launcher;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class HornetModels {
    private static ResourceLocation model(String name) {
        return ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "hornet/" + name);
    }

    private static final ResourceLocation BODY = model("airframe"), PROP = model("propeller");
    private static final ResourceLocation BASE = model("keyboard"), LID = model("lid");

    @SubscribeEvent public static void parts(ModelEvent.RegisterAdditional event) {
        event.register(BODY);
        event.register(PROP);
        event.register(BASE);
        event.register(LID);
    }

    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(KvnMod.HORNET_ENTITY.get(), Aircraft::new);
        event.registerEntityRenderer(KvnMod.LAUNCHER_ENTITY.get(), Frame::new);
    }

    private static void part(ItemStack stack, ResourceLocation id, PoseStack pose, MultiBufferSource buffers, int light) {
        var mc = Minecraft.getInstance();
        mc.getItemRenderer().render(stack, ItemDisplayContext.NONE, false, pose, buffers, light,
                OverlayTexture.NO_OVERLAY, mc.getModelManager().getModel(id));
    }

    private static class Aircraft extends EntityRenderer<Hornet> {
        private final ItemStack model = new ItemStack(KvnMod.HORNET.get());

        Aircraft(EntityRendererProvider.Context context) {
            super(context);
            shadowRadius = 0.6f;
        }

        @Override public void render(Hornet entity, float yaw, float partial, PoseStack pose,
                                     MultiBufferSource buffers, int light) {
            pose.pushPose();
            pose.translate(0,Hornet.PIVOT,0);
            pose.mulPose(entity.orientation(partial));
            part(model, BODY, pose, buffers, light);
            if (!entity.brokenRotor(0)) {
                pose.mulPose(Axis.ZP.rotation(entity.rotorAngle(partial)));
                part(model, PROP, pose, buffers, light);
            }
            pose.popPose();
            super.render(entity, yaw, partial, pose, buffers, light);
        }

        @Override public ResourceLocation getTextureLocation(Hornet entity) { return TextureAtlas.LOCATION_BLOCKS; }
    }

    private static class Frame extends EntityRenderer<Launcher> {
        private final ItemStack frame = new ItemStack(KvnMod.LAUNCHER.get()), plane = new ItemStack(KvnMod.HORNET.get());

        Frame(EntityRendererProvider.Context context) { super(context); }

        @Override public void render(Launcher entity, float yaw, float partial, PoseStack pose,
                                     MultiBufferSource buffers, int light) {
            var renderer = Minecraft.getInstance().getItemRenderer();
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(-yaw));
            pose.translate(0,18.0/16,0);
            renderer.renderStatic(frame, ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY,
                    pose, buffers, entity.level(), entity.getId());
            if (entity.loaded()) {
                pose.translate(0,Launcher.MOUNT.y - 18.0/16,Launcher.MOUNT.z);
                pose.mulPose(Axis.XP.rotationDegrees(Launcher.PITCH));
                renderer.renderStatic(plane, ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY,
                        pose, buffers, entity.level(), entity.getId());
            }
            pose.popPose();
            super.render(entity, yaw, partial, pose, buffers, light);
        }

        @Override public ResourceLocation getTextureLocation(Launcher entity) { return TextureAtlas.LOCATION_BLOCKS; }
    }

    static float ease(float t) {
        t = Mth.clamp(t,0,1);
        return t*t*(3-2*t);
    }

    static void laptop(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light,
                       float open, float raise, boolean firstPerson) {
        if (firstPerson) {
            var projection = RenderSystem.getProjectionMatrix();
            // At full extension the glass is perpendicular to the view. Fit its actual
            // 13.817 x 8.483 aperture even when changing hand FOV or aspect ratio.
            float distance = 0.66f;
            float fit = 2*distance*Math.min(0.94f/(0.86356f*projection.m00()), 0.91f/(0.53019f*projection.m11()));
            float size = Mth.lerp(raise, 0.70f, fit);
            pose.translate(0, Mth.lerp(raise, -0.25f, -5.23f/16*fit),
                    Mth.lerp(raise, -1.12f, -distance-0.54f/16*fit));
            pose.scale(size, size, size);
            pose.mulPose(Axis.XP.rotationDegrees(Mth.lerp(raise, 21f, 13.5f)));
        } else {
            pose.translate(0, -0.08f*raise, -0.25f + 0.28f*raise);
            pose.scale(0.84f,0.84f,0.84f);
        }
        part(stack, BASE, pose, buffers, light);
        if (firstPerson) Grip.arm(pose,buffers,light,false,-0.41f,-0.08f,0.35f);
        pose.pushPose();
        pose.mulPose(Axis.XP.rotationDegrees(Mth.lerp(open, 90f, -13.5f)));
        part(stack, LID, pose, buffers, light);
        if (Display.onRadio(stack)) Display.drawRadio(pose,buffers);
        pose.popPose();
        if (firstPerson) {
            float reach = ease(open*7) * (1-ease((open-0.62f)/0.38f));
            float angle = Mth.lerp(open,90f,-13.5f) * Mth.DEG_TO_RAD;
            Grip.arm(pose,buffers,light,true,0.41f-0.11f*reach,
                    Mth.lerp(reach,-0.08f,0.61f*Mth.cos(angle)),
                    Mth.lerp(reach,0.35f,0.61f*Mth.sin(angle)+0.04f));
        }
    }
}
