package dev.kvn.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.kvn.Drone;
import dev.kvn.Chuyka;
import dev.kvn.Hornet;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import dev.kvn.StackData;
import dev.kvn.Swift;
import dev.kvn.Mavic;
import dev.kvn.MavicCamera;
import dev.kvn.Handheld;
import dev.kvn.VideoDevice;
import dev.kvn.WingVariant;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.neoforge.client.NeoForgeRenderTypes;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.lwjgl.opengl.GL30;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Matrix4f;
import org.joml.Vector3f;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class Display {
    private static volatile ChunkPos remoteCenter;
    // Side lens on single-motor DARTS leaves the spinning blade at the edge of frame.
    private static final Vec3 DARTS_LENS = new Vec3(.55, .105, 1.05);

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
    private static RenderBuffers screenBuffers;
    private static ClientLevel screenLevel;
    private static Drone screenCamera;
    private static long lastScreenFrame, lastCapture;
    private static boolean raisedJetFeed;

    // Only omit the hidden world behind a fully raised first-person Fieldbook.
    // The remote scene and the actual 3D hands/laptop still render every frame.
    public static boolean coveredByLaptop(LevelRenderer renderer) {
        if (!raisedJetFeed || capturing()) return false;
        var mc=Minecraft.getInstance();
        return renderer==mc.levelRenderer && mc.player!=null && mc.screen==null
                && !mc.options.hideGui && !mc.isPaused() && mc.options.getCameraType().isFirstPerson()
                && DroneInput.perspective()==0 && mc.player.getMainHandItem()==radio
                && FlightControl.powered(radio) && Fieldbook.raised(mc.player);
    }

    private static java.lang.ref.WeakReference<ClientLevel> fireLevel = new java.lang.ref.WeakReference<>(null);

    public static net.minecraft.world.phys.Vec3 fireEye(Minecraft mc) {
        if (mc.level != null && fireLevel.get() == mc.level && CAMERA.isInitialized()
                && mc.level.getGameTime() - lastCapture <= 2) return CAMERA.getPosition();
        return mc.gameRenderer.getMainCamera().getPosition();
    }
    private static int rendererWidth, rendererHeight;
    private static volatile Thread captureThread;
    private static float videoNear;

    public static float videoNear(float normal) {
        return capturing() ? videoNear : normal;
    }

    public static net.minecraft.world.phys.Vec3 streamingEye() {
        var mc = Minecraft.getInstance();
        return !capturing() && mc.level!=null && fireLevel.get()==mc.level && CAMERA.isInitialized()
                && mc.level.getGameTime()-lastCapture<=1 ? CAMERA.getPosition() : null;
    }

    public static boolean capturing() {
        return Thread.currentThread() == captureThread;
    }

    /** The aircraft carrying the camera would fill its own picture with outlines. */
    public static boolean onboard(Entity entity) {
        return capturing() && DroneInput.perspective() == 0 && CAMERA.getEntity() == entity;
    }

    // During the feed pass Minecraft's main camera still points at the operator.
    public static Camera renderCamera() {
        return capturing() ? CAMERA : Minecraft.getInstance().gameRenderer.getMainCamera();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (screenRenderer != null && screenLevel == mc.level && !mc.isPaused()) screenRenderer.tick();
    }

    public static boolean cameraRenderer(LevelRenderer renderer) {
        return renderer == screenRenderer;
    }

    public static boolean cameraDispatcher(SectionRenderDispatcher dispatcher) {
        return screenRenderer != null && screenRenderer.getSectionRenderDispatcher() == dispatcher;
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
        // Vanilla only closes the post chains. The sky and cloud buffers
        // normally live until game exit, but a feed can be opened repeatedly.
        if (screenRenderer.starBuffer != null) screenRenderer.starBuffer.close();
        if (screenRenderer.skyBuffer != null) screenRenderer.skyBuffer.close();
        if (screenRenderer.darkBuffer != null) screenRenderer.darkBuffer.close();
        if (screenRenderer.cloudBuffer != null) screenRenderer.cloudBuffer.close();
        restoreDispatchers(Minecraft.getInstance());
        screenRenderer = null;
        screenLevel = null;
    }

    private static void restoreDispatchers(Minecraft mc) {
        var camera = mc.gameRenderer.getMainCamera();
        if (mc.level == null || !camera.isInitialized()) return;
        mc.getEntityRenderDispatcher().prepare(mc.level, camera, mc.crosshairPickEntity);
        mc.getBlockEntityRenderDispatcher().prepare(mc.level, camera, mc.hitResult);
    }

    private static LevelRenderer screenRenderer(Minecraft mc) {
        lastCapture = mc.level.getGameTime();
        if (fireLevel.get() != mc.level) fireLevel = new java.lang.ref.WeakReference<>(mc.level);
        // Sodium centres its own section manager on the supplied camera.
        // Reuse it without taking ownership of the main renderer's resources.
        if (net.neoforged.fml.ModList.get().isLoaded("sodium")) return mc.levelRenderer;
        var main = mc.getMainRenderTarget();
        if (screenRenderer == null) {
            rendererWidth = main.width;
            rendererHeight = main.height;
            // Each section dispatcher has its own worker mailbox. Sharing Minecraft's
            // pool lets one worker discard a mesh still queued for upload by the other.
            // Native buffers live for the client lifetime, across feed changes.
            if (screenBuffers == null) {
                screenBuffers = new RenderBuffers(3);
                var pool = screenBuffers.sectionBufferPool();
                // A disposed video dispatcher can still return in-flight packs after
                // the next feed opens. Only the video pool needs this handoff.
                pool.freeBuffers = new java.util.concurrent.ConcurrentLinkedQueue<>(pool.freeBuffers);
            }
            screenRenderer = new LevelRenderer(mc, mc.getEntityRenderDispatcher(),
                    mc.getBlockEntityRenderDispatcher(), screenBuffers);
            screenRenderer.onResourceManagerReload(mc.getResourceManager());
            screenLevel = mc.level;
            screenRenderer.setLevel(screenLevel);
        } else if (rendererWidth != main.width || rendererHeight != main.height) {
            rendererWidth = main.width;
            rendererHeight = main.height;
            screenRenderer.resize(rendererWidth, rendererHeight);
        }
        return screenRenderer;
    }
    private static java.util.UUID lastFeed;
    private static long lastSession, lastFrameTime;

    private static final class DroneCamera extends Camera {
        private final float[] angles = new float[4];

        float follow(Drone drone, float partial, boolean front) {
            setup(drone.level(), drone, true, false, partial);
            var forward = drone.orientation(partial).transformPositiveZ(new Vector3f());
            double horizontal = Math.hypot(forward.x, forward.z);
            float yaw = (float)Math.toDegrees(Math.atan2(-forward.x, forward.z));
            float pitch = (float)Math.toDegrees(Math.atan2(-forward.y, horizontal));
            // Stay above the craft on the pad, with a level horizon through banks.
            setRotation(yaw + (front ? 180 : 0), 13 + Math.clamp(pitch * (front ? -.55f : .55f), -12f, 46f), 0);
            double pivot = drone instanceof Hornet wing ? wing.variant().pivot()
                    : drone instanceof Swift swift ? swift.pivot()
                    : drone instanceof Mavic mavic ? mavic.bodyOffset() + 4.9 / 40 : Drone.SCALE / 2;
            var center = drone.getPosition(partial).add(0, pivot + .12, 0);
            setPosition(center);
            float distance = getMaxZoom(drone instanceof Hornet h ? Math.max(4.6f, (float) h.variant().extents().x * 3f) : drone instanceof Swift ? 2.35f : 3f);
            setPosition(center.subtract(new net.minecraft.world.phys.Vec3(getLookVector()).scale(distance)));
            return (float)Math.toRadians(67);
        }

        float mount(Drone drone, float partial, float zoom) {
            // Let a fixed FPV lens see the actual nose and spinning propellers.
            boolean onboard = drone instanceof Hornet h && DroneInput.fpvView(h);
            boolean showProp = onboard && ((Hornet)drone).variant().propellers() == 1;
            setup(drone.level(), drone, showProp || !(drone instanceof Mavic || drone instanceof Hornet), false, partial);
            var attitude = drone instanceof Mavic mavic ? mavic.cameraOrientation(partial) : drone.orientation(partial);
            // Coordinates relative to the OBJ pivot (0.5, 0.5, 0.5), as in Grip.Aircraft.
            if (drone instanceof Hornet hornet) {
                setPosition(hornet.lens(partial));
                var controls = DroneInput.wingControls(hornet);
                if (controls != null) zoom = controls.orient(attitude, hornet, getPosition(), partial, zoom);
                if (onboard) {
                    var pose = hornet.modelPose(partial);
                    attitude = pose.rotation();
                    // Twin has its own forward lens at the nose, ahead of both propellers.
                    var lens = hornet.variant().lens();
                    if (showProp && hornet.variant() != WingVariant.MOLNIYA_1_LITE) {
                        lens = DARTS_LENS;
                        zoom *= .59f; // Wide side lens frames the motor on the right.
                    }
                    setPosition(hornet.getPosition(partial).add(pose.offset()).add(0, hornet.variant().pivot(), 0)
                            .add(new Vec3(attitude.transform(lens.toVector3f()))));
                }
            } else if (drone instanceof Mavic mavic) {
                var lens = MavicCamera.lens(mavic, partial, attitude);
                setPosition(drone.getPosition(partial).add(lens.x, lens.y, lens.z));
            } else if (drone instanceof Swift swift) {
                var lens = attitude.transform(new Vector3f(0, -0.55f, 5.65f)).mul((float)Swift.UNIT);
                setPosition(swift.getPosition(partial).add(lens.x, swift.pivot() + lens.y, lens.z));
            } else {
                Vector3f offset = attitude.transform(new Vector3f(0.04f, 0.32f, 0.72f)).mul(Drone.SCALE);
                setPosition(drone.getPosition(partial).add(offset.x, 0.5 * Drone.SCALE + offset.y, offset.z));
            }
            float fov = 0;
            if (zoom == 0) {
                var settings = DroneInput.settings();
                boolean swift = drone instanceof Swift;
                // Rotate only the optical axis. Keep the mounting point fixed to the frame.
                attitude = new org.joml.Quaternionf(attitude).rotateX(-(swift ? settings.swiftTilt : settings.kvnTilt));
                fov = swift ? settings.swiftFov : settings.kvnFov;
            }
            NativeClient.lens(attitude.x, attitude.y, attitude.z, attitude.w, zoom, angles);
            // Preserve NeoForge's angle getters. Keep the view and culling axes
            // quaternion-based through vertical flight, including full flips.
            setRotation(angles[0], angles[1], angles[2]);
            rotation().set(attitude).rotateY((float) Math.PI).normalize();
            getLookVector().set(0, 0, -1).rotate(rotation());
            getUpVector().set(0, 1, 0).rotate(rotation());
            getLeftVector().set(-1, 0, 0).rotate(rotation());
            return zoom == 0 ? fov : angles[3];
        }
    }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        releaseScreen();
        WingDepth.reset();
        if (target != null) {
            Minecraft.getInstance().getTextureManager().release(LCD);
            target.destroyBuffers();
            target = null;
        }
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
            if (FlightControl.powered(hand) && hand.is(KvnMod.CONTROLLER.get())) {
                var radioLink = StackData.read(hand);
                var paired = StackData.read(goggles);
                if (radioLink.hasUUID("Drone") && paired.hasUUID("Drone")
                        && radioLink.getUUID("Drone").equals(paired.getUUID("Drone"))) return hand;
            }
            Drone drone = FlightControl.find(mc.player.level(), hand);
            if (drone != null && FlightControl.paired(goggles, drone)) return hand;
        }
        return ItemStack.EMPTY;
    }

    @SubscribeEvent
    public static void frame(RenderGuiEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (DroneInput.perspective() != 0 && mc.player != null) {
            renderFeed(mc, VideoDevice.controls(mc.player), event.getPartialTick().getGameTimeDeltaPartialTick(false),
                    event.getGuiGraphics(), false);
            return;
        }
        ItemStack source = receiver(mc);
        if (source.isEmpty()) return;
        renderFeed(mc, source, event.getPartialTick().getGameTimeDeltaPartialTick(false), event.getGuiGraphics(), false);
    }

    @SubscribeEvent
    public static void updateRadio(RenderFrameEvent.Pre event) {
        raisedJetFeed=false;
        var mc = Minecraft.getInstance();
        if (mc.isPaused()) return;
        if (screenLevel != null && (screenLevel != mc.level || mc.getOverlay() != null
                || screenLevel.getGameTime() - lastCapture > 60)) releaseScreen();
        radio = ItemStack.EMPTY;
        if (mc.level == null || mc.player == null || mc.player.getVehicle() instanceof dev.kvn.SkyRanger || mc.getOverlay() != null
                || !mc.gameRenderer.getMainCamera().isInitialized()) return;
        ItemStack stack = VideoDevice.controls(mc.player);
        if (DroneInput.perspective() != 0) return;
        if (!receiver(mc).isEmpty()) return;
        if (stack.getItem() instanceof Chuyka) {
            long tick = mc.level.getGameTime();
            if (tick != lastScreenFrame || target == null || target.width != ChuykaModel.W) {
                lastScreenFrame = tick;
                ensureTarget(ChuykaModel.W, ChuykaModel.H);
                try {
                    screenCamera = ChuykaModel.camera(mc);
                    renderFeed(mc, stack, event.getPartialTick().getGameTimeDeltaPartialTick(false), new GuiGraphics(mc, mc.renderBuffers().bufferSource()), true);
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
            if (tick == lastScreenFrame && StackData.read(stack).getUUID("Drone").equals(lastFeed)
                    && target != null && target.width == laptopWidth(mc)) {
                radio = stack;
                return;
            }
            lastScreenFrame = tick;
        }
        if (stack.is(KvnMod.CONTROLLER.get()) && mc.player.getItemBySlot(EquipmentSlot.HEAD).is(KvnMod.FPV_GOGGLES.get())) return;
        if (stack.is(KvnMod.LAPTOP.get())) {
            int width = laptopWidth(mc);
            ensureTarget(width, width * HornetHud.H / HornetHud.W);
        }
        else ensureTarget(MavicInstruments.W, stack.is(KvnMod.RC_PRO.get()) ? MavicInstruments.H : 484);
        // Keep the LCD out of the camera pass, even when the pilot is in view.
        renderFeed(mc, stack, event.getPartialTick().getGameTimeDeltaPartialTick(false), new GuiGraphics(mc, mc.renderBuffers().bufferSource()), true);
        radio = stack;
    }

    private static int laptopWidth(Minecraft mc) {
        int width = mc.getMainRenderTarget().width;
        return Math.clamp(width / 96 * 96, HornetHud.W, 2 * HornetHud.W);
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
        var v = buffers.getBuffer(NeoForgeRenderTypes.getUnlitTranslucent(LCD));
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
        VertexConsumer v = buffers.getBuffer(NeoForgeRenderTypes.getUnlitTranslucent(LCD));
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
            float x = Fieldbook.HALF_WIDTH, bottom = Fieldbook.BOTTOM, top = Fieldbook.TOP;
            pose.pushPose();
            pose.translate(0, 0, Fieldbook.GLASS_Z - 0.599);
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
        v.addVertex(pose.last().pose(), x, y, 0.599f).setColor(255, 255, 255, 255).setUv(u, t)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose.last(), 0, 0, 1);
    }

    private static void renderFeed(Minecraft mc, ItemStack source, float partial, GuiGraphics gui, boolean lcd) {
        boolean scanning = source.getItem() instanceof Chuyka;
        Drone drone = scanning ? screenCamera : FlightControl.find(mc.level, source);
        int perspective = lcd ? 0 : DroneInput.perspective();
        var link = StackData.read(source);
        int ticks = scanning ? 0 : (int) (mc.level.getGameTime() - link.getLong("PoweredAt"));
        int screen = scanning ? 0 : link.getInt("Screen");
        boolean mavic = drone instanceof Mavic;
        boolean thermal = !scanning && (mavic || drone instanceof Hornet) && screen == 0 && DroneInput.thermal();
        gui.flush();
        var main = mc.getMainRenderTarget();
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
        float loss=!lost && screen==0 && drone instanceof Swift swift ? SwiftHud.reception(swift,partial) : 0;
        boolean analog=SwiftHud.interference(loss);
        if ((thermal || analog) && !lcd) ensureTarget(main.width, main.height);
        int width = lcd ? target.width : gui.guiWidth();
        int height = lcd ? target.height : gui.guiHeight();
        var view = RenderSystem.getModelViewStack();
        var previousProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var previousSorting = RenderSystem.getVertexSorting();
        var previousShader = RenderSystem.getShader();
        var previousColor = RenderSystem.getShaderColor().clone();
        int diffuse = RenderSystem.getShaderTexture(0);
        int overlay = RenderSystem.getShaderTexture(1);
        int lightmap = RenderSystem.getShaderTexture(2);
        view.pushMatrix();
        view.identity();
        RenderSystem.applyModelViewMatrix();
        try {
            if (!scanning || drone != null) {
                main.clear(Minecraft.ON_OSX);
                main.bindWrite(true);
                RenderSystem.enableDepthTest();
            }
            int heatMask = 0;
            if (drone != null && perspective != 0) {
                // The same remote terrain pass works beyond the player's render distance.
                // Do not replace the last valid headset image or the laptop depth buffer.
                capture(mc, drone, partial, (float)main.width / main.height, false, perspective);
                return;
            }
            if (drone != null && screen == 0) {
                heatMask = capture(mc, drone, partial, (float) width / height, thermal, 0);
                raisedJetFeed=lcd && !scanning && drone instanceof Hornet h && h.variant().geran();
            }
            if (scanning && drone == null) {
                target.bindWrite(true);
            } else if (thermal || analog) {
                target.bindWrite(true);
                if (thermal) MavicHud.thermal(main.getColorTextureId(), heatMask, (float) width / height,
                        drone instanceof Hornet wing && wing.hasObservationCamera(),
                        drone instanceof Hornet h && h.variant().geran(), (mc.level.getGameTime()%24000+partial)*.05f);
                else SwiftHud.video(main.getColorTextureId(),loss,(mc.level.getGameTime()%24000+partial)*.05f,
                        (float)width/height);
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
            // Render the scene at display resolution, retaining the original
            // logical HUD coordinates and mouse hit boxes.
            if (lcd && source.is(KvnMod.LAPTOP.get())) {
                width = HornetHud.W;
                height = HornetHud.H;
            }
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
            view.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(previousProjection, previousSorting);
            RenderSystem.setShader(() -> previousShader);
            RenderSystem.setShaderColor(previousColor[0], previousColor[1], previousColor[2], previousColor[3]);
            RenderSystem.setShaderTexture(0, diffuse);
            RenderSystem.setShaderTexture(1, overlay);
            RenderSystem.setShaderTexture(2, lightmap);
            RenderSystem.defaultBlendFunc();
            Lighting.setupFor3DItems();
            main.bindWrite(true);
            RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        }
    }

    // Read the world depth before clouds, particles, thermal processing and HUD.
    @SubscribeEvent
    public static void laptopTerrain(RenderLevelStageEvent event) {
        if (capturing() && DroneInput.perspective() == 0 && event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES
                && event.getCamera() == CAMERA && CAMERA.getEntity() instanceof Hornet wing
                && wing.hasObservationCamera() && !DroneInput.fpvView(wing))
            WingDepth.capture(wing,event.getProjectionMatrix());
    }

    private static int capture(Minecraft mc, Drone drone, float partial, float aspect, boolean thermal, int perspective) {
        WingDepth.invalidate();
        boolean optics = drone instanceof Mavic || drone instanceof Hornet;
        float fov = perspective == 0 ? CAMERA.mount(drone, partial, optics ? DroneInput.zoom() : 0)
                : CAMERA.follow(drone, partial, perspective == 2);
        Matrix4f view = new Matrix4f().rotation(CAMERA.rotation().conjugate(new org.joml.Quaternionf()));
        if (perspective == 0 && drone instanceof Hornet) HornetHud.setFov(fov);
        videoNear = optics || perspective != 0 ? 0.04f : drone instanceof Swift ? 0.069f : 0.45f * Drone.SCALE;
        Matrix4f projection = new Matrix4f().perspective(fov,
                // Clip the lens housing while keeping the payload in view.
                aspect,
                videoNear,
                // The laptop can mark any Voxy terrain within the aircraft's own range.
                Math.max(!VoxyView.active() ? 128 : drone instanceof Hornet h && h.hasObservationCamera()
                        ? Hornet.RANGE * 1.07f : VoxyView.FAR, mc.gameRenderer.getRenderDistance() * 4));
        mc.gameRenderer.resetProjectionMatrix(projection);
        mc.getProfiler().push("kvn_camera");
        double previousViewScale = Entity.getViewScale();
        captureThread = Thread.currentThread();
        try {
            LevelRenderer renderer = screenRenderer(mc);
            renderer.prepareCullFrustum(CAMERA.getPosition(), view, projection);
            if (thermal) ThermalMask.begin();
            renderer.renderLevel(mc.getTimer(), false, CAMERA, mc.gameRenderer, mc.gameRenderer.lightTexture(), view, projection);
            // Some renderers omit individual NeoForge stages in the secondary view.
            if (perspective == 0 && drone instanceof Hornet wing && wing.hasObservationCamera()
                    && !DroneInput.fpvView(wing) && !WingDepth.captured())
                WingDepth.capture(wing,projection);
            return thermal ? ThermalMask.draw(mc, partial, view, projection) : 0;
        } finally {
            captureThread = null;
            Entity.setViewScale(previousViewScale);
            restoreDispatchers(mc);
            if (thermal) ThermalMask.end();
            mc.getProfiler().pop();
        }
    }
}
