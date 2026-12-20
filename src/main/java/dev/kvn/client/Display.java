package dev.kvn.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.kvn.Drone;
import dev.kvn.Chuyka;
import dev.kvn.Hornet;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import dev.kvn.Mavic;
import dev.kvn.MavicCamera;
import dev.kvn.Handheld;
import dev.kvn.VideoDevice;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraftforge.client.ForgeRenderTypes;
import net.minecraftforge.event.TickEvent;
import org.lwjgl.opengl.GL30;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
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
    private static volatile ChunkPos remoteCenter;

    public static void window(ChunkPos center) {
        remoteCenter = center;
    }

    public static boolean remoteChunk(int x, int z) {
        ChunkPos center = remoteCenter;
        return center != null && Math.abs(x - center.x) <= dev.kvn.DroneView.RADIUS
                && Math.abs(z - center.z) <= dev.kvn.DroneView.RADIUS;
    }

    private static final DroneCamera CAMERA = new DroneCamera();
    private static final ResourceLocation LCD = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "tx12/live");
    private static TextureTarget target;
    private static ItemStack radio = ItemStack.EMPTY;
    // All video passes share a second terrain mesh and culling queue. Never move
    // the local player's meshes to the drone, even when both cameras are close.
    private static LevelRenderer screenRenderer;
    private static ClientLevel screenLevel;
    private static Drone screenCamera;
    private static long lastScreenFrame, lastCapture;

    public static boolean cameraRenderer(LevelRenderer renderer) {
        return renderer == screenRenderer;
    }

    public static boolean cameraDispatcher(ChunkRenderDispatcher dispatcher) {
        return screenRenderer != null && screenRenderer.getChunkRenderDispatcher() == dispatcher;
    }

    // ClientLevel only notifies the main renderer when terrain or lighting changes.
    public static void updateSection(int x, int y, int z) {
        if (screenRenderer == null || screenLevel == null || screenLevel != Minecraft.getInstance().level) return;
        var center = CAMERA.getBlockPosition();
        int radius = dev.kvn.DroneView.RADIUS + 1;
        if (Math.abs(x - (center.getX() >> 4)) <= radius && Math.abs(z - (center.getZ() >> 4)) <= radius)
            screenRenderer.setSectionDirty(x, y, z);
    }

    private static void releaseScreen() {
        if (screenRenderer == null) return;
        screenRenderer.setLevel(null);
        screenRenderer.close();
        screenRenderer = null;
        screenLevel = null;
    }

    private static LevelRenderer screenRenderer(Minecraft mc) {
        lastCapture = mc.level.getGameTime();
        if (screenRenderer == null) {
            screenRenderer = new LevelRenderer(mc, mc.getEntityRenderDispatcher(),
                    mc.getBlockEntityRenderDispatcher(), mc.renderBuffers());
            screenRenderer.onResourceManagerReload(mc.getResourceManager());
            screenLevel = mc.level;
            screenRenderer.setLevel(screenLevel);
        }
        return screenRenderer;
    }
    private static java.util.UUID lastFeed;
    private static long lastSession, lastFrameTime;

    private static final class DroneCamera extends Camera {
        void mount(Drone drone, float partial) {
            // Only the FPV model should be visible in its own camera.
            setup(drone.level(), drone, !(drone instanceof Mavic || drone instanceof Hornet), false, partial);
            var attitude = drone.orientation(partial);
            // Coordinates relative to the OBJ pivot (0.5, 0.5, 0.5), as in Grip.Aircraft.
            if (drone instanceof Hornet hornet) {
                setPosition(hornet.lens(partial));
            } else if (drone instanceof Mavic mavic) {
                var lens = MavicCamera.lens(mavic, partial, attitude);
                setPosition(drone.getPosition(partial).add(lens.x, lens.y, lens.z));
            } else {
                Vector3f offset = attitude.transform(new Vector3f(0.04f, 0.32f, 0.72f)).mul(Drone.SCALE);
                setPosition(drone.getPosition(partial).add(offset.x, 0.5 * Drone.SCALE + offset.y, offset.z));
            }
            Vector3f forward = attitude.transform(new Vector3f(0, 0, 1));
            setRotation((float) Math.toDegrees(Math.atan2(-forward.x, forward.z)),
                    (float) Math.toDegrees(Math.atan2(-forward.y, Math.hypot(forward.x, forward.z))));
            rotation().set(attitude).rotateY((float) Math.PI);
        }
    }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        releaseScreen();
        ChuykaModel.reset();
        remoteCenter = null;
        CAMERA.reset();
        lastFeed = null;
        XaeroDisplay.reset();
        ThermalMask.reset();
        radio = ItemStack.EMPTY;
    }

    static ItemStack receiver(Minecraft mc) {
        if (mc.player != null && mc.player.getVehicle() instanceof dev.kvn.SkyRanger) return ItemStack.EMPTY;
        if (mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()
                || !mc.options.getCameraType().isFirstPerson()) return ItemStack.EMPTY;
        ItemStack goggles = mc.player.getItemBySlot(EquipmentSlot.HEAD);
        if (!goggles.is(KvnMod.FPV_GOGGLES.get())) return ItemStack.EMPTY;
        ItemStack hand = VideoDevice.controls(mc.player);
        if (hand.is(KvnMod.LAPTOP.get())) return ItemStack.EMPTY;
        if (FlightControl.powered(goggles) && FlightControl.previewHand(hand, goggles)) return goggles;
        if (Handheld.isRadio(hand)) {
            if (FlightControl.powered(hand) && hand.is(KvnMod.CONTROLLER.get())
                    && goggles.hasTag() && goggles.getTag().hasUUID("Drone")
                    && hand.getTag().hasUUID("Drone") && hand.getTag().getUUID("Drone").equals(goggles.getTag().getUUID("Drone"))) return hand;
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
        renderFeed(mc, source, event.getPartialTick(), event.getGuiGraphics(), false);
    }

    @SubscribeEvent
    public static void updateRadio(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        var mc = Minecraft.getInstance();
        if (mc.isPaused()) return;
        if (screenLevel != null && (screenLevel != mc.level || mc.getOverlay() != null
                || screenLevel.getGameTime() - lastCapture > 60)) releaseScreen();
        radio = ItemStack.EMPTY;
        if (mc.level == null || mc.player == null || mc.player.getVehicle() instanceof dev.kvn.SkyRanger || mc.getOverlay() != null
                || !mc.gameRenderer.getMainCamera().isInitialized()) return;
        ItemStack stack = VideoDevice.controls(mc.player);
        if (!receiver(mc).isEmpty()) return;
        if (stack.getItem() instanceof Chuyka) {
            long tick = mc.level.getGameTime();
            if (tick != lastScreenFrame || target == null || target.width != ChuykaModel.W) {
                lastScreenFrame = tick;
                ensureTarget(ChuykaModel.W, ChuykaModel.H);
                try {
                    screenCamera = ChuykaModel.camera(mc);
                    renderFeed(mc, stack, event.renderTickTime, new GuiGraphics(mc, mc.renderBuffers().bufferSource()), true);
                } finally {
                    screenCamera = null;
                }
            }
            radio = stack;
            return;
        }
        boolean watching = !Handheld.isRadio(stack) || !FlightControl.powered(stack);
        if (watching) {
            stack = VideoDevice.nearby(mc.player);
            if (stack.isEmpty()) return;
            long tick = mc.level.getGameTime();
            if (tick == lastScreenFrame && stack.getTag().getUUID("Drone").equals(lastFeed)
                    && target != null && target.width == HornetHud.W) {
                radio = stack;
                return;
            }
            lastScreenFrame = tick;
        }
        if (stack.is(KvnMod.CONTROLLER.get()) && mc.player.getItemBySlot(EquipmentSlot.HEAD).is(KvnMod.FPV_GOGGLES.get())) return;
        if (stack.is(KvnMod.LAPTOP.get())) ensureTarget(HornetHud.W, HornetHud.H);
        else ensureTarget(MavicInstruments.W, stack.is(KvnMod.RC_PRO.get()) ? MavicInstruments.H : 484);
        // Keep the LCD out of the camera pass, even when the pilot is in view.
        renderFeed(mc, stack, event.renderTickTime, new GuiGraphics(mc, mc.renderBuffers().bufferSource()), true);
        radio = stack;
    }

    private static void ensureTarget(int width, int height) {
        if (target == null) {
            target = new TextureTarget(width, height, false, Minecraft.ON_OSX);
            target.setFilterMode(GL30.GL_LINEAR);
            Minecraft.getInstance().getTextureManager().register(LCD, new AbstractTexture() {
                @Override public int getId() { return target.getColorTextureId(); }
                @Override public void load(ResourceManager resources) {}
            });
        } else if (target.width != width || target.height != height) {
            target.resize(width, height, Minecraft.ON_OSX);
            target.setFilterMode(GL30.GL_LINEAR);
        }
    }

    static boolean onRadio(ItemStack stack) {
        return !stack.isEmpty() && stack == radio && FlightControl.powered(stack);
    }

    static boolean onReceiver(ItemStack stack) {
        return stack == radio && stack.getItem() instanceof Chuyka;
    }

    static void drawMonitor(PoseStack pose, MultiBufferSource buffers) {
        var v = buffers.getBuffer(ForgeRenderTypes.getUnlitTranslucent(LCD));
        float x = 13.14f / 16, bottom = 5.34f / 16, top = 20.06f / 16;
        pose.pushPose();
        pose.translate(0,0,0.74 / 16 - 0.599);
        vertex(v, pose, -x, bottom, 0, 0);
        vertex(v, pose, x, bottom, 1, 0);
        vertex(v, pose, x, top, 1, 1);
        vertex(v, pose, -x, top, 0, 1);
        pose.popPose();
    }

    static void drawRadio(PoseStack pose, MultiBufferSource buffers) {
        VertexConsumer v = buffers.getBuffer(ForgeRenderTypes.getUnlitTranslucent(LCD));
        if (radio.getItem() instanceof Chuyka) {
            // Both Blockbench variants have the same 4:3 window, centred at y = 2.035.
            float x = 1.84f / 16, bottom = (0.655f - 8) / 16, top = (3.415f - 8) / 16;
            pose.pushPose();
            pose.translate(0, 0, 0.92 / 16 - 0.599);
            vertex(v, pose, -x, bottom, 0, 0);
            vertex(v, pose, x, bottom, 1, 0);
            vertex(v, pose, x, top, 1, 1);
            vertex(v, pose, -x, top, 0, 1);
            pose.popPose();
            return;
        }
        if (radio.is(KvnMod.LAPTOP.get())) {
            // Glass coordinates are relative to the hinge, including the lid animation.
            float x = 6.9085f / 16, bottom = 0.9885f / 16, top = 9.4715f / 16;
            pose.pushPose();
            pose.translate(0, 0, 0.54 / 16 - 0.599);
            vertex(v, pose, -x, bottom, 0, 0);
            vertex(v, pose, x, bottom, 1, 0);
            vertex(v, pose, x, top, 1, 1);
            vertex(v, pose, -x, top, 0, 1);
            pose.popPose();
            return;
        }
        if (radio.is(KvnMod.RC_PRO.get())) {
            // Screen glass of DJI-RC-Pro.bbmodel, centred on the front plane.
            float x = 6.34f / 24, bottom = -5.28f / 24, top = 1.56f / 24;
            pose.pushPose();
            pose.translate(0, 0, -0.597);
            vertex(v, pose, -x, bottom, 0, 0);
            vertex(v, pose, x, bottom, 1, 0);
            vertex(v, pose, x, top, 1, 1);
            vertex(v, pose, -x, top, 0, 1);
            pose.popPose();
            return;
        }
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

    private static void renderFeed(Minecraft mc, ItemStack source, float partial, GuiGraphics gui, boolean lcd) {
        boolean scanning = source.getItem() instanceof Chuyka;
        Drone drone = scanning ? screenCamera : FlightControl.find(mc.level, source);
        int ticks = scanning ? 0 : (int) (mc.level.getGameTime() - source.getTag().getLong("PoweredAt"));
        int screen = scanning ? 0 : source.getTag().getInt("Screen");
        boolean mavic = drone instanceof Mavic;
        boolean thermal = !scanning && (mavic || drone instanceof Hornet) && screen == 0 && DroneInput.thermal();
        gui.flush();
        var main = mc.getMainRenderTarget();
        var link = source.getTag();
        boolean lost = FlightControl.lost(source);
        // The entity removal packet can arrive before the item tag reporting the crash.
        // Never paint a placeholder over the last good frame during that gap.
        boolean frozen = !scanning && drone == null && screen == 0
                && mc.level.getGameTime() - (lost ? link.getLong("LostAt") : lastFrameTime) < 12
                && target != null && link.hasUUID("Drone") && link.getUUID("Drone").equals(lastFeed)
                && link.getLong("PoweredAt") == lastSession;
        if (frozen) {
            if (!lcd) {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, main.frameBufferId);
                GL30.glBlitFramebuffer(0,0,target.width,target.height,0,0,main.width,main.height,
                        GL30.GL_COLOR_BUFFER_BIT, GL30.GL_NEAREST);
                main.bindWrite(true);
            }
            return;
        }
        if (thermal && !lcd) ensureTarget(main.width, main.height);
        int width = lcd ? target.width : gui.guiWidth();
        int height = lcd ? target.height : gui.guiHeight();
        var view = RenderSystem.getModelViewStack();
        var previousProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var previousRotation = new Matrix3f(RenderSystem.getInverseViewRotationMatrix());
        view.pushPose();
        view.setIdentity();
        RenderSystem.applyModelViewMatrix();
        try {
            if (!scanning || drone != null) {
                main.clear(Minecraft.ON_OSX);
                main.bindWrite(true);
                RenderSystem.enableDepthTest();
            }
            int heatMask = 0;
            if (drone != null && screen == 0) {
                heatMask = capture(mc, drone, partial, (float) width / height, thermal);
            }
            if (scanning && drone == null) {
                target.bindWrite(true);
            } else if (thermal) {
                target.bindWrite(true);
                MavicHud.thermal(main.getColorTextureId(), heatMask, (float) width / height);
                if (!lcd) {
                    GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, main.frameBufferId);
                    GL30.glBlitFramebuffer(0, 0, target.width, target.height, 0, 0, main.width, main.height,
                            GL30.GL_COLOR_BUFFER_BIT, GL30.GL_NEAREST);
                    main.bindWrite(true);
                }
            } else if (lcd) {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
                GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, width, height,
                        GL30.GL_COLOR_BUFFER_BIT, GL30.GL_LINEAR);
                target.bindWrite(true);
            }
            if (!lcd) RenderSystem.clear(GL30.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, width, height, 0, -1000, 1000), VertexSorting.ORTHOGRAPHIC_Z);
            RenderSystem.disableDepthTest();
            if (scanning) {
                ChuykaModel.draw(gui, drone != null);
            } else if (lost || (source.is(KvnMod.LAPTOP.get()) && drone == null)) {
                gui.fill(0,0,width,height,0xff050608);
                gui.pose().pushPose();
                gui.pose().translate(width/2f, height/2f, 0);
                float size = Math.min(width/112f,height/60f);
                gui.pose().scale(size,size,1);
                gui.drawCenteredString(mc.font,lost ? "NO IMAGE" : "CONNECTING",0,-4,0xfff1f3f5);
                gui.pose().popPose();
            } else if (drone instanceof Mavic craft) MavicHud.draw(gui, craft, ticks, width, height);
            else if (drone instanceof Hornet craft) HornetHud.draw(gui, craft, CAMERA);
            else FpvHud.draw(gui, drone, ticks, partial, screen, width, height);
            gui.flush();
            if (scanning) lastFeed = null;
            else if (drone != null && !mavic && screen == 0) {
                lastFeed = drone.getUUID();
                lastSession = link.getLong("PoweredAt");
                lastFrameTime = mc.level.getGameTime();
                if (!lcd) {
                    // LCD already keeps its last complete frame. Cache the goggles including their OSD too.
                    ensureTarget(main.width, main.height);
                    GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
                    GL30.glBlitFramebuffer(0,0,main.width,main.height,0,0,target.width,target.height,
                            GL30.GL_COLOR_BUFFER_BIT, GL30.GL_NEAREST);
                    main.bindWrite(true);
                }
            }
            if (lcd) {
                RenderSystem.colorMask(false, false, false, true);
                RenderSystem.clearColor(0, 0, 0, 1);
                RenderSystem.clear(GL30.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
            }
        } finally {
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.enableDepthTest();
            view.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setInverseViewRotationMatrix(previousRotation);
            RenderSystem.setProjectionMatrix(previousProjection, lcd ? VertexSorting.DISTANCE_TO_ORIGIN : VertexSorting.ORTHOGRAPHIC_Z);
            RenderSystem.setShaderColor(1, 1, 1, 1);
            main.bindWrite(true);
            RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        }
    }

    private static int capture(Minecraft mc, Drone drone, float partial, float aspect, boolean thermal) {
        CAMERA.mount(drone, partial);
        PoseStack view = new PoseStack();
        view.mulPose(CAMERA.rotation().conjugate(new org.joml.Quaternionf()));
        boolean optics = drone instanceof Mavic || drone instanceof Hornet;
        float fov = optics ? (float) (2 * Math.atan(Math.tan(Math.toRadians(35)) / DroneInput.zoom()))
                : (float) Math.toRadians(64);
        if (drone instanceof Hornet) HornetHud.setFov(fov);
        Matrix4f projection = new Matrix4f().perspective(fov,
                // Clip the lens housing while keeping the payload in view.
                aspect,
                optics ? 0.04f : 0.29f * Drone.SCALE, Math.max(128, mc.gameRenderer.getRenderDistance() * 4));
        mc.gameRenderer.resetProjectionMatrix(projection);
        RenderSystem.setInverseViewRotationMatrix(new Matrix3f(view.last().normal()).invert());
        LevelRenderer renderer = screenRenderer(mc);
        renderer.prepareCullFrustum(view, CAMERA.getPosition(), projection);
        mc.getProfiler().push("kvn_camera");
        if (thermal) ThermalMask.begin();
        try {
            renderer.renderLevel(view, partial, System.nanoTime(), false, CAMERA, mc.gameRenderer,
                    mc.gameRenderer.lightTexture(), projection);
            return thermal ? ThermalMask.draw(mc, partial, projection) : 0;
        } finally {
            if (thermal) ThermalMask.end();
            mc.getProfiler().pop();
        }
    }
}
