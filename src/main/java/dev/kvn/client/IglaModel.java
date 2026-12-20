package dev.kvn.client;

import com.google.gson.Gson;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kvn.AnimationTrack;
import dev.kvn.IglaMissile;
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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

@Mod.EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class IglaModel implements IClientItemExtensions {
    public static final IglaModel INSTANCE = new IglaModel();
    private static final ResourceLocation ANIMATION = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "animations/igla.json");
    private static final HumanoidModel.ArmPose HOLD = HumanoidModel.ArmPose.create("KVN_IGLA", true,
            (model, player, arm) -> {
                if (player instanceof Player user) IglaPose.arms(model, user, arm);
            });
    private static Bone[] bones;
    private static Bone cap;
    private static BakedModel cached;
    private static final List<List<BakedQuad>> parts = new ArrayList<>();

    @Override
    public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
        return hand == InteractionHand.MAIN_HAND ? HOLD : null;
    }

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            try (var reader = resources.openAsReader(ANIMATION)) {
                bones = new Gson().fromJson(reader, Bone[].class);
                for (Bone bone : bones) {
                    if (bone.part == Part.SLING) IglaSling.bind(bone.link, bone.pivot);
                    if (bone.part == Part.COVER) cap = bone;
                }
                cached = null;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(KvnMod.FLYING_MISSILE.get(), MissileRenderer::new);
    }

    private enum Part { BODY, TRIGGER, ROUND, COVER, SLING, TAIL }
    private record Clips(AnimationTrack prepare, AnimationTrack fire, AnimationTrack sling_jiggle) {}

    private record Bone(Part part, int link, int parent, float[] pivot, Clips clips) {
        void animate(Matrix4f pose, AnimationTrack track, float time) {
            pose.translate(pivot[0], pivot[1], pivot[2]);
            track.apply(pose, time);
            pose.translate(-pivot[0], -pivot[1], -pivot[2]);
        }

        void cover(Matrix4f pose, float time) {
            if (parent > 0) bones[parent].cover(pose, time);
            animate(pose, clips.prepare, time);
        }
    }

    static Vector3f capCenter(float time) {
        var matrix = new Matrix4f();
        cap.cover(matrix, time);
        return matrix.transformPosition(new Vector3f(-1.078f, 0, 0.025f));
    }

    private static void draw(Player player, PoseStack pose, MultiBufferSource buffers, int light, float partial,
                             IglaPose frame, boolean first) {
        var stack = player.getMainHandItem();
        var renderer = Minecraft.getInstance().getItemRenderer();
        var model = renderer.getModel(stack, player.level(), player, 0);
        if (model != cached) {
            parts.clear();
            for (var bone : bones) parts.add(new ArrayList<>());
            for (var quad : model.getQuads(null, null, RandomSource.create(42))) {
                int index = quad.getTintIndex();
                parts.get(index < 0 || index >= bones.length ? 0 : index).add(quad);
            }
            cached = model;
        }
        var sling = IglaSling.sample(player, frame, first);
        var vertices = buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
        var transform = new Matrix4f();
        var normal = new Matrix3f();
        for (int i = 0; i < bones.length; i++) {
            Bone bone = bones[i];
            transform.set(frame.launcher);
            switch (bone.part) {
                case SLING -> sling.transform(transform, bone.link, partial);
                case TAIL -> {
                    sling.transform(transform, bones[bone.parent].link, partial);
                    bone.animate(transform, bone.clips.sling_jiggle, frame.idle);
                }
                case TRIGGER -> {
                    if (frame.shot < IglaMissile.EXIT_TICKS) bone.animate(transform, bone.clips.fire, frame.shot / 20);
                    else bone.animate(transform, bone.clips.prepare, frame.prepare);
                }
                case ROUND -> {
                    if (!frame.loaded) continue;
                    transform.set(frame.round);
                    if (frame.shot < IglaMissile.EXIT_TICKS) bone.animate(transform, bone.clips.fire, frame.shot / 20);
                }
                case COVER -> bone.cover(transform, frame.cover);
            }
            pose.pushPose();
            pose.last().pose().mul(transform);
            pose.last().normal().mul(normal.set(transform));
            pose.translate(-0.5, -0.5, -0.5);
            renderer.renderQuadList(pose, vertices, parts.get(i), ItemStack.EMPTY, light, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
    }

    static void firstPerson(RenderHandEvent event) {
        var player = Minecraft.getInstance().player;
        var pose = event.getPoseStack();
        var buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();
        float partial = event.getPartialTick();
        var frame = new IglaPose(player, partial, true, 0, 0);
        boolean right = player.getMainArm() == HumanoidArm.RIGHT;
        pose.pushPose();
        if (!right) pose.scale(-1, 1, 1);
        draw(player, pose, buffers, light, partial, frame, true);
        pose.popPose();
        float side = right ? 1 : -1;
        Grip.arm(pose, buffers, light, right, frame.trigger.mul(side, 1, 1));
        Grip.arm(pose, buffers, light, !right, frame.support.mul(side, 1, 1));
    }

    static void shoulder(Player player, PoseStack pose, MultiBufferSource buffers, int light, float partial,
                         float yaw, float pitch) {
        float side = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        var frame = new IglaPose(player, partial, false, yaw * side, pitch);
        pose.pushPose();
        pose.mulPose(Axis.ZP.rotationDegrees(180));
        if (side < 0) pose.scale(-1, 1, 1);
        draw(player, pose, buffers, light, partial, frame, false);
        pose.popPose();
    }

    private static final class MissileRenderer extends EntityRenderer<IglaMissile> {
        private final ItemStack stack = new ItemStack(KvnMod.IGLA_MISSILE.get());

        MissileRenderer(EntityRendererProvider.Context context) {
            super(context);
        }

        @Override
        public void render(IglaMissile missile, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
            var motion = missile.getDeltaMovement();
            if (missile.isInvisible() || motion.lengthSqr() < 1e-6) return;
            pose.pushPose();
            pose.mulPose(Axis.YP.rotation((float) Math.atan2(motion.z, -motion.x)));
            pose.mulPose(Axis.ZP.rotation((float) -Math.atan2(motion.y, motion.horizontalDistance())));
            Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.NONE, light,
                    OverlayTexture.NO_OVERLAY, pose, buffers, missile.level(), missile.getId());
            pose.popPose();
        }

        @Override
        public ResourceLocation getTextureLocation(IglaMissile missile) {
            return TextureAtlas.LOCATION_BLOCKS;
        }
    }
}
