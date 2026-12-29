package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kvn.Drum;
import dev.kvn.Airframe;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import dev.kvn.Grenade;
import dev.kvn.KvnMod;
import dev.kvn.Mavic;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.joml.Quaternionf;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.kvn.MavicCamera.*;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class MavicModels {
    private static ModelResourceLocation model(String name) {
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "mavic/" + name));
    }

    private static final ModelResourceLocation FRAME = model("frame"), DRUM = model("rack"), RADIO = model("radio");
    private static final ModelResourceLocation GIMBAL = model("gimbal"), CAMERA = model("camera");
    private static final ModelResourceLocation[] STICKS = {model("stick0"), model("stick1")};
    private static final ModelResourceLocation[] SLOTS = new ModelResourceLocation[Drum.SIZE];
    private static final ModelResourceLocation[] ROTORS = {model("rotor0"), model("rotor1"), model("rotor2"), model("rotor3")};

    @SubscribeEvent
    public static void parts(ModelEvent.RegisterAdditional event) {
        event.register(FRAME);
        event.register(GIMBAL);
        event.register(CAMERA);
        event.register(DRUM);
        event.register(RADIO);
        for (var stick : STICKS) event.register(stick);
        for (var rotor : ROTORS) event.register(rotor);
        for (int i = 0; i < SLOTS.length; i++) event.register(SLOTS[i] = model("slot" + i));
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(KvnMod.MAVIC_ENTITY.get(), Aircraft::new);
        event.registerEntityRenderer(KvnMod.FALLING_GRENADE.get(), Falling::new);
    }

    private static void part(ItemStack stack, ModelResourceLocation id, PoseStack pose, MultiBufferSource buffers, int light) {
        Minecraft mc = Minecraft.getInstance();
        mc.getItemRenderer().render(stack, ItemDisplayContext.NONE, false, pose, buffers, light,
                OverlayTexture.NO_OVERLAY, mc.getModelManager().getModel(id));
    }

    // Only the world entity uses LOD. Replacing a model on resource reload
    // replaces its cache entry, including every reference to the old atlas.
    private record Detail(BakedModel source, List<BakedQuad> medium, List<BakedQuad> far) {}
    private static final Map<ModelResourceLocation, Detail> DETAILS = new HashMap<>();

    private static Detail simplify(ModelResourceLocation id, BakedModel model) {
        var medium = new ArrayList<BakedQuad>();
        var far = new ArrayList<BakedQuad>();
        // Smaller parts need smaller thresholds to retain the moving silhouette.
        float side = id.equals(FRAME) ? .020f : id.equals(DRUM) ? .012f : .015f;
        var original = model.getQuads(null, null, RandomSource.create(42), ModelData.EMPTY, null);
        for (var face : original) {
            double area = area(face.getVertices());
            if (area >= side * side) medium.add(face);
            if (area >= side * side * 2.56) far.add(face);
        }
        if (medium.isEmpty()) return new Detail(model, original, original);
        return new Detail(model, medium, far.isEmpty() ? medium : far);
    }

    // Cross-product of the diagonals also works for OBJ triangles baked with
    // the final vertex repeated. Use the actual stride to tolerate shader data.
    private static double area(int[] v) {
        int n = v.length / 4;
        float x = Float.intBitsToFloat(v[2*n]) - Float.intBitsToFloat(v[0]);
        float y = Float.intBitsToFloat(v[2*n+1]) - Float.intBitsToFloat(v[1]);
        float z = Float.intBitsToFloat(v[2*n+2]) - Float.intBitsToFloat(v[2]);
        float u = Float.intBitsToFloat(v[3*n]) - Float.intBitsToFloat(v[n]);
        float s = Float.intBitsToFloat(v[3*n+1]) - Float.intBitsToFloat(v[n+1]);
        float w = Float.intBitsToFloat(v[3*n+2]) - Float.intBitsToFloat(v[n+2]);
        float a = y*w-z*s, b = z*u-x*w, c = x*s-y*u;
        return .5 * Math.sqrt(a*a+b*b+c*c);
    }

    private static void part(ItemStack stack, ModelResourceLocation id, PoseStack pose, MultiBufferSource buffers,
                             int light, int lod) {
        if (lod == 0) {
            part(stack, id, pose, buffers, light);
            return;
        }
        var mc = Minecraft.getInstance();
        var model = mc.getModelManager().getModel(id);
        Detail detail = DETAILS.get(id);
        if (detail == null || detail.source != model) {
            detail = simplify(id, model);
            DETAILS.put(id, detail);
        }
        var vertices = buffers.getBuffer(RenderType.entityCutoutNoCull(InventoryMenu.BLOCK_ATLAS));
        pose.pushPose();
        pose.translate(-.5, -.5, -.5);
        mc.getItemRenderer().renderQuadList(pose, vertices, lod == 1 ? detail.medium : detail.far,
                stack, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();
    }

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        DroneInput.registerKeys(event);
    }

    static void radio(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light) {
        part(stack, RADIO, pose, buffers, light);
        var keys = Minecraft.getInstance().options;
        boolean active = Display.onRadio(stack);
        for (int i = 0; i < 2; i++) {
            pose.pushPose();
            int side = i == 0 ? -1 : 1;
            float x = side * 5.605f / 24;
            float vertical = i == 0 ? DroneInput.stick(0, Boolean.compare(keys.keyJump.isDown(), keys.keyShift.isDown()))
                        : DroneInput.stick(2, Boolean.compare(keys.keyUp.isDown(), keys.keyDown.isDown()));
            float horizontal = i == 0 ? DroneInput.stick(1, 0)
                        : DroneInput.stick(3, Boolean.compare(keys.keyRight.isDown(), keys.keyLeft.isDown()));
            if (active) {
                pose.translate(x, 3.57 / 24, 0);
                pose.mulPose(Axis.XP.rotationDegrees(-vertical * 18));
                pose.mulPose(Axis.YP.rotationDegrees(horizontal * 18));
                pose.translate(-x, -3.57 / 24, 0);
            }
            part(stack, STICKS[i], pose, buffers, light);
            pose.popPose();
        }
        if (active) Display.drawRadio(pose, buffers);
    }

    private static final class Falling extends EntityRenderer<Grenade> {
        Falling(EntityRendererProvider.Context context) {
            super(context);
        }

        @Override
        public void render(Grenade entity, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
            var stack = entity.getItem();
            float age = entity.tickCount + partial;
            pose.pushPose();
            pose.translate(0, entity.getBbHeight() / 2, 0);
            pose.scale(0.20f, 0.20f, 0.20f);
            if (Drum.type(stack) == 2) {
                pose.mulPose(Axis.YP.rotationDegrees(-yaw));
                pose.mulPose(Axis.XP.rotationDegrees(90 - entity.getViewXRot(partial)));
                pose.mulPose(Axis.YP.rotationDegrees(age * 12));
            } else {
                // Both exported noses point along local +Y. Leave the rack sideways,
                // then settle into the dive without repeating the end-over-end turn.
                float t = Mth.clamp(age / (Drum.type(stack) == 3 ? 13f : 16f), 0, 1);
                t = t * t * (3 - 2 * t);
                var velocity = entity.getDeltaMovement();
                float heading = velocity.horizontalDistanceSqr() < 1e-5 ? entity.releaseYaw() :
                        (float)Math.toDegrees(Math.atan2(-velocity.x,velocity.z));
                pose.mulPose(Axis.YP.rotationDegrees(-Mth.rotLerp(t,entity.releaseYaw(),heading)));
                pose.mulPose(Axis.XP.rotationDegrees(90 + 90 * t));
                pose.mulPose(Axis.YP.rotationDegrees(age * 8));
            }
            Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.NONE, light,
                    OverlayTexture.NO_OVERLAY, pose, buffers, entity.level(), entity.getId());
            pose.popPose();
            super.render(entity, yaw, partial, pose, buffers, light);
        }

        @Override
        public ResourceLocation getTextureLocation(Grenade entity) {
            return InventoryMenu.BLOCK_ATLAS;
        }
    }

    static void carried(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light) {
        pose.pushPose();
        pose.translate(0, 4.13 / 40, 0);
        part(stack, FRAME, pose, buffers, light);
        part(stack, GIMBAL, pose, buffers, light);
        part(stack, CAMERA, pose, buffers, light);
        for (var rotor : ROTORS) part(stack, rotor, pose, buffers, light);
        if (stack.is(KvnMod.MAVIC_PROMO.get())) rack(stack, Drum.itemLayout(stack), pose, buffers, light, 0,null);
        pose.popPose();
    }

    private static void rack(ItemStack stack, int layout, PoseStack pose, MultiBufferSource buffers, int light, int lod, AircraftShadow shadow) {
        if (layout < 0) return;
        if (shadow!=null) shadow.model(pose,DRUM);
        part(stack, DRUM, pose, buffers, light, lod);
        for (int i = 0; i < Drum.SIZE; i++) {
            int source = Drum.slotType(layout, i) - 1;
            if (source < 0) continue;
            // Preserve the original mesh when it already occupies this socket.
            if (i % 3 == source) source = i;
            pose.pushPose();
            pose.translate((Drum.x(i) - Drum.x(source)) / 40, (Drum.y(i) - Drum.y(source)) / 40, 0);
            if (shadow!=null) shadow.model(pose,SLOTS[source]);
            part(stack, SLOTS[source], pose, buffers, light, lod);
            pose.popPose();
        }
    }

    private static final class Aircraft extends EntityRenderer<Mavic> {
        private final ItemStack stack = new ItemStack(KvnMod.MAVIC.get());

        Aircraft(EntityRendererProvider.Context context) {
            super(context);
            shadowRadius = 0;
        }

        @Override
        public void render(Mavic entity, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
            double distance = entityRenderDispatcher.camera.getPosition().distanceToSqr(entity.position());
            // Normalize to 70° vertical FOV. Scoped, zoomed and remote cameras
            // therefore retain the full mesh at proportionately longer ranges.
            double zoom = Math.max(1, RenderSystem.getProjectionMatrix().m11() * .7002);
            int lod = distance < 100 * zoom * zoom ? 0 : distance < 196 * zoom * zoom ? 1 : 2;
            var shadow=AircraftShadow.begin(entity,partial,pose,4.9/40+entity.bodyOffset(),.90f);
            pose.pushPose();
            pose.translate(0, 4.9 / 40 + entity.bodyOffset(), 0);
            Quaternionf body = entity.orientation(partial);
            pose.mulPose(body);
            if (entity.netted()) {
                pose.pushPose();
                pose.translate(0, -entity.bodyOffset()/2, 0);
                ChipaModel.wrap(pose, buffers, light, 0.55f, 0.16f + (float) entity.bodyOffset()/2, 0.56f);
                pose.popPose();
            }
            part(stack, FRAME, pose, buffers, light, lod);
            if (shadow!=null) shadow.model(pose,FRAME);
            Quaternionf view = entity.cameraOrientation(partial), pan = joint(body, view);
            pose.pushPose();
            pose.translate(0, PAN_Y, PAN_Z);
            pose.mulPose(new Quaternionf(body).conjugate().mul(pan));
            pose.translate(0, -PAN_Y, -PAN_Z);
            part(stack, GIMBAL, pose, buffers, light, lod);
            if (shadow!=null) shadow.model(pose,GIMBAL);
            pose.translate(0, TILT_Y, TILT_Z);
            pose.mulPose(pan.conjugate().mul(view));
            pose.translate(0, -TILT_Y, -TILT_Z);
            part(stack, CAMERA, pose, buffers, light, lod);
            if (shadow!=null) shadow.model(pose,CAMERA);
            pose.popPose();
            for (int i=0; i<ROTORS.length; i++) {
                float radius = Airframe.bladeScale(entity, i);
                if (radius == 0) continue;
                var rotor = Airframe.MAVIC_ROTORS.get(i);
                pose.pushPose();
                pose.translate(rotor.x() / 40, 0, rotor.z() / 40);
                pose.mulPose(Axis.YP.rotation(entity.rotorAngle(i, partial) * rotor.sign()));
                if (radius != 1) pose.scale(radius, 1, radius);
                pose.translate(-rotor.x() / 40, 0, -rotor.z() / 40);
                part(stack, ROTORS[i], pose, buffers, light, lod);
                if (shadow!=null) shadow.model(pose,ROTORS[i]);
                pose.popPose();
            }
            rack(stack, entity.layout(), pose, buffers, light, lod, shadow);
            pose.popPose();
            if (shadow!=null) shadow.draw(entity,pose,buffers);
            super.render(entity, yaw, partial, pose, buffers, light);
        }

        @Override
        public ResourceLocation getTextureLocation(Mavic entity) {
            return InventoryMenu.BLOCK_ATLAS;
        }
    }
}
