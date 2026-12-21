package dev.kvn.client;

import com.google.gson.Gson;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kvn.AnimationTrack;
import dev.kvn.Chipa;
import dev.kvn.FlyingNet;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class ChipaModel implements IClientItemExtensions {
    public static final ChipaModel INSTANCE = new ChipaModel();
    private static final ResourceLocation ANIMATION = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "animations/chipa.json");
    private static final ModelResourceLocation WRAP = ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "chipa/wrap"));
    private static final int BODY = 0, CASSETTE = 1, RING = 3;
    private static Bone[] bones;
    private static BakedModel cached;
    private static final List<List<BakedQuad>> parts = new ArrayList<>();

    static void poseArms(HumanoidModel<?> model, LivingEntity entity, HumanoidArm arm) {
        if (!(entity instanceof Player player) || bones == null) return;
        float side = arm == HumanoidArm.RIGHT ? 1 : -1;
        var frame = new Frame(player, Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false), false,
                model.head.yRot * side, model.head.xRot);
        Grip.reach(model, model.rightArm, side > 0 ? frame.grip : frame.support, side, 1);
        Grip.reach(model, model.leftArm, side > 0 ? frame.support : frame.grip, side, -1);
    }

    @Override public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
        return hand == InteractionHand.MAIN_HAND ? ArmPoses.CHIPA.getValue() : null;
    }

    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            try (var reader = resources.openAsReader(ANIMATION)) {
                bones = new Gson().fromJson(reader, Bone[].class);
                cached = null;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @SubscribeEvent public static void models(ModelEvent.RegisterAdditional event) {
        event.register(WRAP);
    }

    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(KvnMod.FLYING_NET.get(), NetRenderer::new);
    }

    private record Bone(float[] pivot, AnimationTrack shoot) {
        void animate(Matrix4f matrix, float time) {
            matrix.translate(pivot[0], pivot[1], pivot[2]);
            shoot.apply(matrix, time);
            matrix.translate(-pivot[0], -pivot[1], -pivot[2]);
        }
    }

    private static float smooth(float t) {
        t = Mth.clamp(t, 0, 1);
        return t*t*(3-2*t);
    }

    private static final class Frame {
        final Matrix4f[] matrices = new Matrix4f[bones.length];
        final Vector3f grip, support;

        Frame(Player player, float partial, boolean first, float yaw, float pitch) {
            var stack = player.getMainHandItem();
            float shot = Chipa.shotTicks(stack, player.level(), partial);
            float pin = Chipa.pinTicks(stack, player.level(), partial);
            float reach = smooth(pin/5) * smooth((Chipa.PIN_TICKS-pin)/4);
            float pull = smooth((pin-5)/4);
            float release = smooth((pin-9)/3);
            float aim = first ? ChipaInput.aim(partial) :
                    player.getUseItem() == stack ? smooth((pin-10)/4) : 0;
            float t = Math.max(0, shot)/20;
            var body = new Matrix4f();
            if (first) {
                body.translation(0.235f*(1-aim), -0.265f+0.01f*aim, -0.60f+0.13f*aim)
                        .rotateY(-Mth.HALF_PI + 0.095f*(1-aim) + 0.20f*reach).scale(0.77f);
            } else {
                body.translation(0.08f, player.isCrouching() ? -0.36f : -0.16f, 0)
                        .rotateY(-yaw).rotateX(-pitch)
                        .translate(0.08f-0.12f*aim, -0.045f+0.12f*aim, -0.51f)
                        .rotateY(-Mth.HALF_PI + 0.20f*reach).scale(0.69f);
            }
            // The OBJ's origin is four model pixels above the base of the grip. -X points forward.
            body.translate(-5.85f/16, (first ? 1.15f : 1.8f)/16, 0);
            bones[BODY].animate(body, t);
            matrices[BODY] = body;
            for (int i = 1; i < bones.length; i++) {
                if (i == CASSETTE && t >= 0.119f || i == RING && pin >= 12) continue;
                matrices[i] = new Matrix4f(body);
                if (i == RING) {
                    var pivot = new Vector3f(bones[RING].pivot);
                    matrices[i].translate(pivot).translate(-0.04f*pull, 0.085f*pull-0.55f*release,
                                    0.37f*pull+0.14f*release)
                            .rotateY(1.24f*pull).rotateX(3f*release).rotateZ(-0.55f*pull).translate(pivot.negate());
                } else bones[i].animate(matrices[i], t);
            }
            grip = body.transformPosition(new Vector3f(5.85f/16, (first ? -1.15f : -2.05f)/16, 0));
            support = body.transformPosition(new Vector3f((first ? -0.3f : 0.85f)/16, (first ? -0.4f : -1.85f)/16, 0.8f/16));
            if (reach > 0) {
                // Reach the eyelet, pull sideways, then let the ring fall away from the hand.
                var hand = new Vector3f(bones[RING].pivot)
                        .add(-0.045f-0.04f*pull, (first ? -0.184f : -0.192f)+0.085f*pull, 0.045f+0.37f*pull);
                support.lerp(body.transformPosition(hand), reach);
            }
        }
    }

    private static void draw(Player player, Frame frame, PoseStack pose, MultiBufferSource buffers, int light) {
        var renderer = Minecraft.getInstance().getItemRenderer();
        var model = renderer.getModel(player.getMainHandItem(), player.level(), player, 0);
        if (cached != model) {
            parts.clear();
            for (var bone : bones) parts.add(new ArrayList<>());
            for (var quad : model.getQuads(null, null, RandomSource.create(42))) {
                int i = quad.getTintIndex();
                parts.get(i >= 0 && i < bones.length ? i : BODY).add(quad);
            }
            cached = model;
        }
        var vertices = buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
        for (int i = 0; i < bones.length; i++) {
            var matrix = frame.matrices[i];
            if (matrix == null) continue;
            pose.pushPose();
            pose.last().pose().mul(matrix);
            pose.last().normal().mul(matrix.normalize3x3(new Matrix3f()));
            pose.translate(-0.5,-0.5,-0.5);
            renderer.renderQuadList(pose, vertices, parts.get(i), ItemStack.EMPTY, light, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
    }

    static void firstPerson(RenderHandEvent event) {
        var player = Minecraft.getInstance().player;
        var pose = event.getPoseStack();
        var buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();
        var frame = new Frame(player, event.getPartialTick(), true, 0, 0);
        boolean right = player.getMainArm() == HumanoidArm.RIGHT;
        float side = right ? 1 : -1;
        pose.pushPose();
        if (!right) pose.scale(-1,1,1);
        draw(player, frame, pose, buffers, light);
        pose.popPose();
        Grip.arm(pose, buffers, light, right, frame.grip.mul(side,1,1));
        Grip.arm(pose, buffers, light, !right, frame.support.mul(side,1,1));
    }

    static void thirdPerson(Player player, PoseStack pose, MultiBufferSource buffers, int light,
                            float partial, float yaw, float pitch) {
        float side = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        var frame = new Frame(player, partial, false, yaw * side * Mth.DEG_TO_RAD, pitch * Mth.DEG_TO_RAD);
        pose.pushPose();
        pose.mulPose(Axis.ZP.rotationDegrees(180));
        if (side < 0) pose.scale(-1,1,1);
        draw(player, frame, pose, buffers, light);
        pose.popPose();
    }

    private static void mesh(BakedModel model, PoseStack pose, MultiBufferSource buffers, int light) {
        var vertices = buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
        pose.pushPose();
        pose.translate(-0.5,-0.5,-0.5);
        Minecraft.getInstance().getItemRenderer().renderQuadList(pose, vertices,
                model.getQuads(null,null,RandomSource.create(42)), ItemStack.EMPTY, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();
    }

    static void wrap(PoseStack pose, MultiBufferSource buffers, int light, float x, float y, float z) {
        var model = Minecraft.getInstance().getModelManager().getModel(WRAP);
        pose.pushPose();
        pose.scale(x,y,z);
        mesh(model, pose, buffers, light);
        pose.mulPose(Axis.XP.rotationDegrees(180));
        mesh(model, pose, buffers, light);
        pose.popPose();
    }

    private static final class NetRenderer extends EntityRenderer<FlyingNet> {
        private final ItemStack net = new ItemStack(KvnMod.NET.get());

        NetRenderer(EntityRendererProvider.Context context) { super(context); }

        @Override public void render(FlyingNet entity, float yaw, float partial, PoseStack pose,
                                     MultiBufferSource buffers, int light) {
            float t = entity.time(partial);
            if (t <= 0.10f || entity.getDeltaMovement().lengthSqr() < 1e-8) return;
            pose.pushPose();
            pose.mulPose(entity.orientation(t));
            var size = entity.size(t);
            pose.scale(size.x, size.y, size.z);
            mesh(Minecraft.getInstance().getItemRenderer().getModel(net, entity.level(), null, 0), pose, buffers, light);
            pose.popPose();
        }

        @Override public ResourceLocation getTextureLocation(FlyingNet entity) {
            return TextureAtlas.LOCATION_BLOCKS;
        }
    }
}
