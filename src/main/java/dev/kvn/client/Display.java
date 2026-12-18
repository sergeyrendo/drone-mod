package dev.kvn.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import dev.kvn.Drone;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL30;

@Mod.EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class Display {
    private static final ResourceLocation LCD = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "tx12/live");
    private static final Camera CAMERA = new Camera();
    private static TextureTarget target;
    private static ItemStack current = ItemStack.EMPTY;
    private static long nextFrame;
    private static boolean capturing;

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        CAMERA.reset();
        current = ItemStack.EMPTY;
    }

    @SubscribeEvent
    public static void frame(TickEvent.RenderTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.phase != TickEvent.Phase.START || mc.level == null || mc.player == null || mc.isPaused()
                || mc.getOverlay() != null || !mc.gameRenderer.getMainCamera().isInitialized()) return;

        // Only one extra world pass per frame. Spectators nearby can see the nearest active handset.
        ItemStack radio = mc.player.getMainHandItem();
        if (!FlightControl.powered(radio)) {
            double nearest = 8 * 8;
            for (var player : mc.level.players()) {
                double d = player.distanceToSqr(mc.player);
                if (d < nearest && FlightControl.powered(player.getMainHandItem())) {
                    nearest = d;
                    radio = player.getMainHandItem();
                }
            }
        }
        if (!FlightControl.powered(radio)) {
            current = ItemStack.EMPTY;
            return;
        }
        long now = System.nanoTime();
        if (now < nextFrame && radio == current) return;
        nextFrame = now + 41_666_667L;
        current = radio;
        int ticks = (int) (mc.level.getGameTime() - radio.getTag().getLong("PoweredAt"));
        int screen = radio.getTag().getInt("Screen");
        Drone drone = FlightControl.find(mc.level, radio);
        if (target == null) {
            target = new TextureTarget(960, 484, false, Minecraft.ON_OSX);
            target.setClearColor(0.018f, 0.044f, 0.048f, 1);
            target.setFilterMode(GL30.GL_LINEAR);
            mc.getTextureManager().register(LCD, new AbstractTexture() {
                @Override public int getId() { return target.getColorTextureId(); }
                @Override public void load(ResourceManager resources) {}
            });
        }
        var main = mc.getMainRenderTarget();
        var view = RenderSystem.getModelViewStack();
        var previousProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var previousRotation = new Matrix3f(RenderSystem.getInverseViewRotationMatrix());
        capturing = true;
        view.pushPose();
        view.setIdentity();
        RenderSystem.applyModelViewMatrix();
        try {
            target.clear(Minecraft.ON_OSX);
            if (drone != null && screen == 0 && ticks >= FpvHud.BOOT_TICKS) {
                // Render before the player's world pass, which will clear the main buffer and reset culling.
                main.bindWrite(true);
                capture(mc, drone, event.renderTickTime);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
                GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, target.width, target.height,
                        GL30.GL_COLOR_BUFFER_BIT, GL30.GL_LINEAR);
            }
            target.bindWrite(true);
            RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, 1280, 723, 0, -1000, 1000), VertexSorting.ORTHOGRAPHIC_Z);
            RenderSystem.disableDepthTest();
            var gui = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            FpvHud.draw(gui, drone, ticks, screen);
            gui.flush();
        } finally {
            view.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setInverseViewRotationMatrix(previousRotation);
            RenderSystem.setProjectionMatrix(previousProjection, VertexSorting.DISTANCE_TO_ORIGIN);
            RenderSystem.enableDepthTest();
            RenderSystem.setShaderColor(1, 1, 1, 1);
            main.bindWrite(true);
            capturing = false;
        }
    }

    private static void capture(Minecraft mc, Drone drone, float partial) {
        CAMERA.setup(mc.level, drone, true, false, partial);
        CAMERA.tick();
        PoseStack view = new PoseStack();
        view.mulPose(Axis.XP.rotationDegrees(CAMERA.getXRot()));
        view.mulPose(Axis.YP.rotationDegrees(CAMERA.getYRot() + 180));
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(55),
                (float) target.width / target.height, 0.05f, Math.max(128, mc.gameRenderer.getRenderDistance() * 4));
        mc.gameRenderer.resetProjectionMatrix(projection);
        RenderSystem.setInverseViewRotationMatrix(new Matrix3f(view.last().normal()).invert());
        mc.levelRenderer.prepareCullFrustum(view, CAMERA.getPosition(), projection);
        mc.getProfiler().push("kvn_camera");
        try {
            mc.levelRenderer.renderLevel(view, partial, System.nanoTime(), false, CAMERA, mc.gameRenderer,
                    mc.gameRenderer.lightTexture(), projection);
        } finally {
            mc.getProfiler().pop();
        }
    }

    static boolean active(ItemStack stack) {
        return !capturing && target != null && stack == current && FlightControl.powered(stack);
    }

    static void draw(ItemStack stack, PoseStack pose, MultiBufferSource buffers) {
        if (!active(stack)) return;
        VertexConsumer v = buffers.getBuffer(RenderType.entitySolid(LCD));
        // TX12 LCD coordinates in controller.obj. Framebuffer UVs start at the bottom left.
        vertex(v, pose, 0.37274f, 0.12435f, 0, 0);
        vertex(v, pose, 0.62726f, 0.12435f, 1, 0);
        vertex(v, pose, 0.62726f, 0.25274f, 1, 1);
        vertex(v, pose, 0.37274f, 0.25274f, 0, 1);
    }

    private static void vertex(VertexConsumer v, PoseStack pose, float x, float y, float u, float t) {
        v.vertex(pose.last().pose(), x, y, 0.599f).color(255, 255, 255, 255).uv(u, t)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(pose.last().normal(), 0, 0, 1).endVertex();
    }
}
