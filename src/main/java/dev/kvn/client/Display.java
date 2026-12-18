package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.kvn.Drone;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

@Mod.EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class Display {
    private static final DroneCamera CAMERA = new DroneCamera();

    private static final class DroneCamera extends Camera {
        void mount(Drone drone, float partial) {
            // Detached keeps the aircraft visible, including the actual pod under the lens.
            setup(drone.level(), drone, true, false, partial);
            var attitude = drone.orientation(partial);
            // Coordinates relative to the OBJ pivot (0.5, 0.5, 0.5), as in Grip.Aircraft.
            Vector3f offset = attitude.transform(new Vector3f(0.04f, 0.32f, 0.72f)).mul(Drone.SCALE);
            setPosition(drone.getPosition(partial).add(offset.x, 0.5 * Drone.SCALE + offset.y, offset.z));
            Vector3f forward = attitude.transform(new Vector3f(0, 0, 1));
            setRotation((float) Math.toDegrees(Math.atan2(-forward.x, forward.z)),
                    (float) Math.toDegrees(Math.atan2(-forward.y, Math.hypot(forward.x, forward.z))));
            rotation().set(attitude).rotateY((float) Math.PI);
        }
    }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        CAMERA.reset();
    }

    static ItemStack receiver(Minecraft mc) {
        if (mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()
                || !mc.options.getCameraType().isFirstPerson()) return ItemStack.EMPTY;
        ItemStack goggles = mc.player.getItemBySlot(EquipmentSlot.HEAD);
        if (!goggles.is(KvnMod.FPV_GOGGLES.get())) return ItemStack.EMPTY;
        ItemStack hand = mc.player.getMainHandItem();
        if (FlightControl.powered(goggles) && FlightControl.previewHand(hand, goggles)) return goggles;
        if (hand.is(KvnMod.CONTROLLER.get())) {
            Drone drone = FlightControl.find(mc.player.level(), hand);
            if (drone != null && FlightControl.paired(goggles, drone)) return hand;
        }
        return ItemStack.EMPTY;
    }

    @SubscribeEvent
    public static void frame(RenderGuiEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        ItemStack source = receiver(mc);
        if (source.isEmpty()) return;
        Drone drone = FlightControl.find(mc.level, source);
        int ticks = (int) (mc.level.getGameTime() - source.getTag().getLong("PoweredAt"));
        int screen = source.getTag().getInt("Screen");
        GuiGraphics gui = event.getGuiGraphics();
        gui.flush();
        if (drone != null && screen == 0 && ticks >= FpvHud.BOOT_TICKS) {
            renderFeed(mc, drone, event.getPartialTick());
        } else {
            gui.fill(0, 0, gui.guiWidth(), gui.guiHeight(), 0xFF050908);
        }
        FpvHud.draw(gui, drone, ticks, screen);
        gui.flush();
    }

    // Render straight into the window before the HUD, without stretching the former LCD image.
    private static void renderFeed(Minecraft mc, Drone drone, float partial) {
        var main = mc.getMainRenderTarget();
        var view = RenderSystem.getModelViewStack();
        var previousProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var previousRotation = new Matrix3f(RenderSystem.getInverseViewRotationMatrix());
        view.pushPose();
        view.setIdentity();
        RenderSystem.applyModelViewMatrix();
        try {
            main.clear(Minecraft.ON_OSX);
            main.bindWrite(true);
            RenderSystem.enableDepthTest();
            capture(mc, drone, partial);
        } finally {
            view.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setInverseViewRotationMatrix(previousRotation);
            RenderSystem.setProjectionMatrix(previousProjection, VertexSorting.ORTHOGRAPHIC_Z);
            RenderSystem.setShaderColor(1, 1, 1, 1);
            main.bindWrite(true);
            RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        }
    }

    private static void capture(Minecraft mc, Drone drone, float partial) {
        CAMERA.mount(drone, partial);
        PoseStack view = new PoseStack();
        view.mulPose(CAMERA.rotation().conjugate(new org.joml.Quaternionf()));
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(64),
                // Clip the lens housing while keeping the payload in view.
                (float) mc.getMainRenderTarget().width / mc.getMainRenderTarget().height,
                0.29f * Drone.SCALE, Math.max(128, mc.gameRenderer.getRenderDistance() * 4));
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
}
