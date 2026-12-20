package dev.kvn.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

/** Alpha mask used only during the white-hot camera pass. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class ThermalMask {
    private record Subject(LivingEntity entity, PoseStack pose) {}

    private static final List<Subject> subjects = new ArrayList<>();
    private static final MultiBufferSource.BufferSource buffers =
            MultiBufferSource.immediate(new ByteBufferBuilder(256 * 1024));
    private static TextureTarget mask;
    private static boolean collecting, drawing;

    static void begin() {
        collecting = true;
    }

    @SubscribeEvent
    public static void collect(RenderLivingEvent.Post<?, ?> event) {
        if (!collecting) return;
        LivingEntity entity = event.getEntity();
        if (!entity.isAlive() || entity.isSpectator() || entity.isInvisible() || entity instanceof ArmorStand) return;

        // Preserve the camera-relative transform, including interpolation and renderer offsets.
        PoseStack pose = new PoseStack();
        var original = event.getPoseStack().last();
        pose.last().pose().set(original.pose());
        pose.last().normal().set(original.normal());
        subjects.add(new Subject(entity, pose));
    }

    @SubscribeEvent
    public static void hideName(RenderNameTagEvent event) {
        if (drawing) event.setCanRender(TriState.FALSE);
    }

    static int draw(Minecraft mc, float partial, Matrix4f view, Matrix4f projection) {
        collecting = false;
        var scene = mc.getMainRenderTarget();
        if (mask == null || mask.isStencilEnabled() != scene.isStencilEnabled()) {
            if (mask != null) mask.destroyBuffers();
            mask = new TextureTarget(scene.width, scene.height, true, Minecraft.ON_OSX);
            if (scene.isStencilEnabled()) mask.enableStencil();
            mask.setClearColor(0, 0, 0, 0);
        } else if (mask.width != scene.width || mask.height != scene.height) {
            mask.resize(scene.width, scene.height, Minecraft.ON_OSX);
        }
        mask.clear(Minecraft.ON_OSX);
        if (subjects.isEmpty()) return mask.getColorTextureId();

        // Depth-test the models against the finished scene so walls also hide partial silhouettes.
        mask.copyDepthFrom(scene);
        mask.bindWrite(true);
        mc.gameRenderer.resetProjectionMatrix(projection);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        // In 1.21 the event's pose only carries the entity transform. The
        // camera rotation was on LevelRenderer's model-view stack, now popped.
        var modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix().mul(view);
        RenderSystem.applyModelViewMatrix();
        drawing = true;
        try {
            var dispatcher = mc.getEntityRenderDispatcher();
            for (Subject subject : subjects) {
                LivingEntity entity = subject.entity();
                float yaw = Mth.lerp(partial, entity.yRotO, entity.getYRot());
                dispatcher.getRenderer(entity).render(entity, yaw, partial, subject.pose(), buffers, LightTexture.FULL_BRIGHT);
            }
            buffers.endBatch();
        } finally {
            drawing = false;
            modelView.popMatrix();
            RenderSystem.applyModelViewMatrix();
            scene.bindWrite(true);
        }
        return mask.getColorTextureId();
    }

    static void end() {
        collecting = false;
        subjects.clear();
    }

    static void reset() {
        end();
        if (mask != null) {
            mask.destroyBuffers();
            mask = null;
        }
    }
}
