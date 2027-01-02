package dev.kvn.client;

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

    private static final ModelResourceLocation PLATFORM = model("geran_4_launcher_airframe");
    private static final ModelResourceLocation BASE = model("keyboard"), LID = model("lid");
    private static final ModelResourceLocation RAIL = model("rail"), CARRIAGE = model("carriage");
    private static final ModelResourceLocation SOCKET = model("usb_socket"), USB = model("usb_plug"), HDMI = model("hdmi_plug");

    @SubscribeEvent public static void parts(ModelEvent.RegisterAdditional event) {
        Minecraft.getInstance().execute(HornetSkin::clear);
        for (var variant : WingVariant.values()) {
            event.register(model(variant, "airframe"));
            if (variant.propellers() > 0) event.register(model(variant, "propeller"));
            if (variant.propellers() == 2) event.register(model(variant, "propeller2"));
            if (variant.geran()) {
                event.register(model(variant, "mounted"));
                event.register(model(variant, "engine"));
                event.register(model(variant, "shell"));
                event.register(model(variant, "booster"));
                event.register(model(variant, "saddle"));
            }
        }
        event.register(PLATFORM);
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
            if (variant.registersRail()) event.registerEntityRenderer(variant.launcherType(), Frame::new);
        }
        event.registerEntityRenderer(KvnMod.GERAN_WRECK.get(), WreckModel::new);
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
        private final ModelResourceLocation body, mounted, booster;
        private final ModelResourceLocation[] props;

        Aircraft(EntityRendererProvider.Context context, WingVariant variant) {
            super(context);
            plane = new ItemStack(variant.aircraftItem());
            body = model(variant, "airframe");
            mounted = variant.geran() ? model(variant, "mounted") : body;
            booster = variant.geran() ? model(variant, "booster") : null;
            props = new ModelResourceLocation[variant.propellers()];
            for (int i = 0; i < props.length; i++) props[i] = model(variant, i == 0 ? "propeller" : "propeller2");
            shadowRadius = 0;
        }

        @Override public void render(Hornet entity, float yaw, float partial, PoseStack pose,
                                     MultiBufferSource buffers, int light) {
            if (entity.awaitingStart() && !entity.level().getEntitiesOfClass(Launcher.class,
                    new net.minecraft.world.phys.AABB(entity.position(), entity.position()).inflate(entity.variant().geran() ? 6 : 3),
                    frame -> frame.displays(entity)).isEmpty()) return;
            var shadow=AircraftShadow.begin(entity,partial,pose,entity.variant().pivot(),(entity.variant().geran() ? 2.6f : 1.86f) * entity.variant().scale());
            pose.pushPose();
            var modelPose = entity.modelPose(partial);
            var offset = modelPose.offset();
            pose.translate(offset.x, entity.variant().pivot() + offset.y, offset.z);
            pose.mulPose(modelPose.rotation());
            var shell = entity.flightTicks() < 0 ? mounted : body;
            boolean damaged = entity.scarred();
            float angle = entity.aileronAngle(partial);
            float pitch = entity.elevonAngle(partial);
            if (!damaged && angle == 0 && pitch == 0 && !entity.variant().geran()) part(plane, shell, pose, buffers, light);
            else HornetSkin.render(entity, shell, pose, buffers, light, damaged, angle, pitch, partial);
            if (shadow!=null) shadow.model(pose,shell);
            if (booster != null && shell == body && entity.hasBooster()) {
                part(plane, booster, pose, buffers, light);
                if (shadow != null) shadow.model(pose, booster);
            }
            if (entity.netted()) {
                var size = entity.variant().extents();
                ChipaModel.wrap(pose, buffers, light, (float)size.x, (float)size.y, (float)size.z);
            }
            if (!entity.brokenRotor(0)) {
                float spin = entity.rotorAngle(0, partial);
                for (int i = 0; i < props.length; i++) {
                    pose.pushPose();
                    double x = props.length == 2 ? (i == 0 ? 5.2 : -5.2) * entity.variant().scale() / 16 : 0;
                    double y = props.length == 2 ? 1.216 * entity.variant().scale() / 16 : 0;
                    pose.translate(x, y, 0);
                    pose.mulPose(Axis.ZP.rotation(i == 0 ? spin : -spin));
                    pose.translate(-x, -y, 0);
                    if (shadow != null) shadow.model(pose, props[i]);
                    part(plane, props[i], pose, buffers, light);
                    pose.popPose();
                }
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
        private final ItemStack platform = new ItemStack(WingVariant.GERAN_4.launcherItem());

        Frame(EntityRendererProvider.Context context) {
            super(context);
        }

        @Override public void render(Launcher entity, float yaw, float partial, PoseStack pose,
                                     MultiBufferSource buffers, int light) {
            var waiting=entity.waitingAircraft();
            var plane=waiting==null ? entity.aircraft() : waiting.getPickResult();
            var variant=WingVariant.aircraft(plane);
            float frameScale = entity.frameScale();
            var shadow=AircraftShadow.begin(entity,partial,pose,CENTER * frameScale,entity.geran() ? 6.5f : 4f);
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(-entity.getYRot()));
            pose.translate(0,CENTER,0);
            if (entity.geran()) {
                // Only the steel platform grows. The aircraft and its rest have their own scale.
                pose.pushPose();
                pose.translate(0, CENTER * (frameScale - 1), 0);
                pose.scale(frameScale, frameScale, frameScale);
                part(platform, PLATFORM, pose, buffers, light);
                if (shadow != null) shadow.model(pose, PLATFORM);
                pose.popPose();
                // Retract the telescoping support into the rails as the pod passes over it.
                var launched = entity.departingAircraft();
                if (launched != null) {
                    var type = launched.variant();
                    var mount = type.mount();
                    float u = Math.clamp((launched.flightTicks() + partial) / 4f, 0f, 1f);
                    float drop = u*u*(3-2*u);
                    pose.pushPose();
                    pose.translate(mount.x, mount.y - CENTER, mount.z);
                    pose.mulPose(Axis.XP.rotationDegrees(type.pitch()));
                    pose.translate(0, -2.0 * type.scale() / 16 * drop, 0);
                    pose.scale(1, Math.max(.001f,1-drop), 1);
                    var saddle = model(type, "saddle");
                    if (shadow != null) shadow.model(pose, saddle);
                    part(launched.getPickResult(), saddle, pose, buffers, light);
                    pose.popPose();
                }
            } else {
                part(frame,RAIL,pose,buffers,light);
                if (shadow!=null) shadow.model(pose,RAIL);
                pose.pushPose();
                double slide = entity.slide(partial);
                double slope = Math.toRadians(-Launcher.PITCH);
                pose.translate(0,slide*Math.sin(slope),slide*Math.cos(slope));
                part(frame,CARRIAGE,pose,buffers,light);
                if (shadow!=null) shadow.model(pose,CARRIAGE);
                pose.popPose();
            }
            if (variant != null && (waiting==null || Display.renderCamera().getEntity()!=waiting
                    || DroneInput.perspective()!=0 || DroneInput.fpvView(waiting))) {
                var mount = variant.mount();
                pose.translate(mount.x, mount.y - CENTER, mount.z);
                pose.mulPose(Axis.XP.rotationDegrees(variant.pitch()));
                var body = model(variant, variant.geran() ? "mounted" : "airframe");
                if (shadow != null) shadow.model(pose, body);
                if (waiting!=null && (variant.geran() || waiting.scarred()))
                    HornetSkin.render(waiting,body,pose,buffers,light,waiting.scarred(),0,0,partial);
                else part(plane, body, pose, buffers, light);
                for (int i = 0; i < variant.propellers(); i++) {
                    var prop = model(variant, i == 0 ? "propeller" : "propeller2");
                    if (shadow != null) shadow.model(pose, prop);
                    part(plane, prop, pose, buffers, light);
                }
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
                pose.translate(0,VideoDevice.HINGE_Y,VideoDevice.HINGE_Z);
                part(laptop,BASE,pose,buffers,light);
                pose.mulPose(Axis.XP.rotationDegrees(VideoDevice.LID_OPEN));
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

    static void laptop(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light, float angle) {
        part(stack, BASE, pose, buffers, light);
        pose.pushPose();
        pose.mulPose(Axis.XP.rotationDegrees(angle));
        part(stack, LID, pose, buffers, light);
        if (Display.onRadio(stack)) Display.drawRadio(pose,buffers);
        pose.popPose();
    }
}
