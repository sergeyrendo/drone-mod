package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kvn.Hornet;
import dev.kvn.KvnMod;
import dev.kvn.Launcher;
import dev.kvn.VideoDevice;
import dev.kvn.WingVariant;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class HornetModels {
    private static ModelResourceLocation model(String name) {
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "hornet/" + name));
    }

    static ModelResourceLocation model(WingVariant variant, String part) {
        return model(variant == WingVariant.HORNET ? part : variant.id() + "_" + part);
    }

    private static final ModelResourceLocation BASE = model("keyboard"), LID = model("lid");
    private static final ModelResourceLocation RAIL = model("rail"), CARRIAGE = model("carriage");
    private static final ModelResourceLocation SOCKET = model("usb_socket"), USB = model("usb_plug"), HDMI = model("hdmi_plug");

    @SubscribeEvent public static void parts(ModelEvent.RegisterAdditional event) {
        Minecraft.getInstance().execute(HornetSkin::clear);
        for (var variant : WingVariant.values()) {
            event.register(model(variant, "airframe"));
            event.register(model(variant, "propeller"));
        }
        event.register(BASE);
        event.register(RAIL);
        event.register(CARRIAGE);
        event.register(LID);
        event.register(SOCKET);
        event.register(USB);
        event.register(HDMI);
    }

    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        for (var variant : WingVariant.values()) {
            event.registerEntityRenderer(variant.aircraftType(), context -> new Aircraft(context, variant));
            event.registerEntityRenderer(variant.launcherType(), Frame::new);
        }
        event.registerEntityRenderer(KvnMod.DESK_LAPTOP.get(), Desk::new);
        event.registerEntityRenderer(KvnMod.DESK_MONITOR.get(), Desk::new);
    }

    private static void part(ItemStack stack, ModelResourceLocation id, PoseStack pose, MultiBufferSource buffers, int light) {
        var mc = Minecraft.getInstance();
        mc.getItemRenderer().render(stack, ItemDisplayContext.NONE, false, pose, buffers, light,
                OverlayTexture.NO_OVERLAY, mc.getModelManager().getModel(id));
    }

    private static class Aircraft extends EntityRenderer<Hornet> {
        private final ItemStack plane;
        private final ModelResourceLocation body, propeller;

        Aircraft(EntityRendererProvider.Context context, WingVariant variant) {
            super(context);
            plane = new ItemStack(variant.aircraftItem());
            body = model(variant, "airframe");
            propeller = model(variant, "propeller");
            shadowRadius = 0;
        }

        @Override public void render(Hornet entity, float yaw, float partial, PoseStack pose,
                                     MultiBufferSource buffers, int light) {
            if (entity.awaitingStart() && !entity.level().getEntitiesOfClass(Launcher.class,
                    entity.getBoundingBox().inflate(1), frame -> frame.displays(entity)).isEmpty()) return;
            var shadow=AircraftShadow.begin(entity,partial,pose,entity.variant().pivot(),1.86f);
            pose.pushPose();
            pose.translate(0,entity.variant().pivot(),0);
            pose.mulPose(entity.orientation(partial));
            // Local movement relative to the stabilised camera. Keep the lens and HUD steady.
            float sway = entity.sway(partial);
            if (sway != 0) {
                pose.translate(.115f*sway,0,0);
                pose.mulPose(Axis.YP.rotationDegrees(1.7f*sway));
                pose.mulPose(Axis.ZP.rotationDegrees(-6.5f*sway));
            }
            if (entity.damagePoints() == 0 || entity.distanceToSqr(entityRenderDispatcher.camera.getPosition()) > 96*96
                    && !SkyRangerClient.observing(entity.getId())) part(plane, body, pose, buffers, light);
            else HornetSkin.render(entity, body, pose, buffers, light);
            if (shadow!=null) shadow.model(pose,body);
            if (entity.netted()) {
                var size = entity.variant().extents();
                ChipaModel.wrap(pose, buffers, light, (float)size.x, (float)size.y, (float)size.z);
            }
            if (!entity.brokenRotor(0)) {
                pose.mulPose(Axis.ZP.rotation(entity.rotorAngle(0, partial)));
                if (shadow!=null) shadow.model(pose,propeller);
                part(plane, propeller, pose, buffers, light);
            }
            pose.popPose();
            if (shadow!=null) shadow.draw(entity,pose,buffers);
            super.render(entity, yaw, partial, pose, buffers, light);
        }

        @Override public ResourceLocation getTextureLocation(Hornet entity) { return TextureAtlas.LOCATION_BLOCKS; }
    }

    private static class Frame extends EntityRenderer<Launcher> {
        private static final double CENTER = 18. / 16;
        private final ItemStack frame = new ItemStack(KvnMod.LAUNCHER.get());

        Frame(EntityRendererProvider.Context context) {
            super(context);
        }

        @Override public void render(Launcher entity, float yaw, float partial, PoseStack pose,
                                     MultiBufferSource buffers, int light) {
            var waiting=entity.waitingAircraft();
            var plane=waiting==null ? entity.aircraft() : waiting.getPickResult();
            var variant=WingVariant.aircraft(plane);
            var shadow=AircraftShadow.begin(entity,partial,pose,CENTER,4f);
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(-entity.getYRot()));
            pose.translate(0,CENTER,0);
            part(frame,RAIL,pose,buffers,light);
            if (shadow!=null) shadow.model(pose,RAIL);
            pose.pushPose();
            double slide = entity.slide(partial);
            double slope = Math.toRadians(-Launcher.PITCH);
            pose.translate(0,slide*Math.sin(slope),slide*Math.cos(slope));
            part(frame,CARRIAGE,pose,buffers,light);
            if (shadow!=null) shadow.model(pose,CARRIAGE);
            pose.popPose();
            if (variant != null && (waiting==null || Display.renderCamera().getEntity()!=waiting
                    || DroneInput.perspective()!=0)) {
                var mount = variant.mount();
                pose.translate(mount.x, mount.y - CENTER, mount.z);
                pose.mulPose(Axis.XP.rotationDegrees(variant.pitch()));
                if (shadow!=null) {
                    shadow.model(pose,model(variant,"airframe"));
                    shadow.model(pose,model(variant,"propeller"));
                }
                part(plane,model(variant,"airframe"),pose,buffers,light);
                part(plane,model(variant,"propeller"),pose,buffers,light);
            }
            pose.popPose();
            if (shadow!=null) shadow.draw(entity,pose,buffers);
            super.render(entity, yaw, partial, pose, buffers, light);
        }

        @Override public ResourceLocation getTextureLocation(Launcher entity) { return TextureAtlas.LOCATION_BLOCKS; }
    }

    private static class Desk extends EntityRenderer<VideoDevice> {
        private final ItemStack laptop = new ItemStack(KvnMod.LAPTOP.get());
        private final ItemStack monitor = new ItemStack(KvnMod.MONITOR.get());

        Desk(EntityRendererProvider.Context context) { super(context); }

        @Override public void render(VideoDevice unit, float yaw, float partial, PoseStack pose,
                                     MultiBufferSource buffers, int light) {
            var other = unit.other();
            float s = VideoDevice.SCALE;
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(-unit.getYRot()));
            pose.scale(s,s,s);
            if (unit.monitor()) {
                pose.pushPose();
                pose.translate(0,10.31/16,0);
                Minecraft.getInstance().getItemRenderer().renderStatic(monitor, ItemDisplayContext.NONE,
                        light,OverlayTexture.NO_OVERLAY,pose,buffers,unit.level(),unit.getId());
                pose.popPose();
                if (other != null) {
                    part(monitor,HDMI,pose,buffers,light);
                    if (Display.onRadio(other.video())) Display.drawMonitor(pose,buffers);
                }
            } else {
                part(laptop,SOCKET,pose,buffers,light);
                if (other != null) part(laptop,USB,pose,buffers,light);
                pose.translate(0,2.26/16,-4.92/16);
                part(laptop,BASE,pose,buffers,light);
                pose.mulPose(Axis.XP.rotationDegrees(-13.5f));
                part(laptop,LID,pose,buffers,light);
                if (Display.onRadio(unit.video())) Display.drawRadio(pose,buffers);
            }
            pose.popPose();
            if (!unit.monitor() && other != null) cable(unit,other,pose,buffers,light);
        }

        private static Vec3 offset(VideoDevice unit, double x, double y, double z) {
            return new Vec3(x,y,z).scale(VideoDevice.SCALE/16).yRot(-unit.getYRot()*Mth.DEG_TO_RAD);
        }

        private void cable(VideoDevice laptop, VideoDevice monitor, PoseStack pose, MultiBufferSource buffers, int light) {
            // Endpoints and exit tangents follow the two plugs, even on rotated or raised blocks.
            Vec3 a = offset(laptop,10.5,0.695,2.847);
            Vec3 d = monitor.position().subtract(laptop.position()).add(offset(monitor,-10,1.98,0));
            Vec3 b = a.add(offset(laptop,5,-0.5,0));
            Vec3 c = d.add(offset(monitor,0,-2.8,1.5));
            Vec3 eye = entityRenderDispatcher.camera.getPosition().subtract(laptop.position());
            var vertices = buffers.getBuffer(RenderType.leash());
            for (int i=0; i<=24; i++) {
                double t=i/24.0, u=1-t;
                Vec3 p = a.scale(u*u*u).add(b.scale(3*t*u*u)).add(c.scale(3*t*t*u)).add(d.scale(t*t*t));
                Vec3 tangent = b.subtract(a).scale(u*u).add(c.subtract(b).scale(2*t*u)).add(d.subtract(c).scale(t*t));
                Vec3 edge = tangent.cross(p.subtract(eye)).normalize().scale(0.011);
                for (int sign=-1; sign<=1; sign+=2) {
                    Vec3 v = p.add(edge.scale(sign));
                    int shade = sign<0 ? 22 : 74;
                    vertices.addVertex(pose.last().pose(),(float)v.x,(float)v.y,(float)v.z)
                            .setColor(shade,shade+3,shade+7,255).setLight(light);
                }
            }
        }

        @Override public ResourceLocation getTextureLocation(VideoDevice unit) { return TextureAtlas.LOCATION_BLOCKS; }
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
