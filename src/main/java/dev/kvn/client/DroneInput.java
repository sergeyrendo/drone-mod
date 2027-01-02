package dev.kvn.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.kvn.Drone;
import dev.kvn.FiberSpool;
import dev.kvn.Chuyka;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import dev.kvn.StackData;
import dev.kvn.Handheld;
import dev.kvn.Hornet;
import dev.kvn.VideoDevice;
import dev.kvn.Mavic;
import dev.kvn.Swift;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWGamepadState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.core.Direction;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class DroneInput {
    private static boolean pressed;
    private static DroneInput active;
    private static PilotSettings preferences;

    private Drone drone;
    private final int droneId;
    private final boolean pilot, mavic, hornet;
    private final float pilotYaw, pilotPitch;
    private static final int PITCH = 0, ROLL = 1;
    static final int CURSOR_X = 2, CURSOR_Y = 3;
    private final float[] look = new float[4];
    private final float[] sticks = new float[4];
    private final GLFWGamepadState pad = GLFWGamepadState.create();
    private boolean debug, analog;
    private int mode;
    private boolean drop, attackHeld, startPressed, startHeld = true;
    private int selectionButton = -1;
    private boolean thermal;
    private int perspective;
    private float zoom = 1;
    private WingControls wing;
    static final KeyMapping OBSERVE = key("wing.observe", GLFW.GLFW_KEY_X);
    static final KeyMapping START = key("wing.start", GLFW.GLFW_KEY_Y);
    static final KeyMapping ATTACK = key("wing.attack", GLFW.GLFW_KEY_Z);
    static final KeyMapping IR = key("wing.thermal", GLFW.GLFW_KEY_R);
    static final KeyMapping CAMERA = key("wing.camera", GLFW.GLFW_KEY_C);
    static final KeyMapping DETONATE = key("wing.detonate", GLFW.GLFW_KEY_F);
    static final KeyMapping THERMAL = key("thermal", GLFW.GLFW_KEY_V);
    static final KeyMapping MODE = key("mode", GLFW.GLFW_KEY_F6);
    static final KeyMapping TELEMETRY = key("telemetry", GLFW.GLFW_KEY_F7);
    static final KeyMapping INVERT = key("invert_pitch", GLFW.GLFW_KEY_F8);
    private static final KeyMapping FORWARD = key("forward", GLFW.GLFW_KEY_UP);
    private static final KeyMapping BACK = key("back", GLFW.GLFW_KEY_DOWN);
    private static final KeyMapping RIGHT = key("right", GLFW.GLFW_KEY_RIGHT);
    private static final KeyMapping LEFT = key("left", GLFW.GLFW_KEY_LEFT);

    private static KeyMapping key(String action, int code) {
        return new KeyMapping("key.kvn." + action, code, "key.categories.kvn");
    }

    static void registerKeys(RegisterKeyMappingsEvent event) {
        START.setKeyConflictContext(new IKeyConflictContext() {
            public boolean isActive() { return canStart(); }
            public boolean conflicts(IKeyConflictContext other) { return this == other; }
        });
        event.register(START);
        IKeyConflictContext laptop = new IKeyConflictContext() {
            public boolean isActive() { return wingPilot(); }
            public boolean conflicts(IKeyConflictContext other) { return this == other; }
        };
        ATTACK.setKeyConflictContext(new IKeyConflictContext() {
            public boolean isActive() { return wingPilot() && !active.wing.geran; }
            public boolean conflicts(IKeyConflictContext other) { return this == other || other == laptop; }
        });
        event.register(ATTACK);
        for (var key : new KeyMapping[]{OBSERVE, IR, CAMERA, DETONATE}) {
            key.setKeyConflictContext(laptop);
            event.register(key);
        }
        for (var key : new KeyMapping[]{THERMAL, MODE, TELEMETRY, INVERT, FORWARD, BACK, RIGHT, LEFT})
            event.register(key);
    }

    static PilotSettings settings() {
        if (preferences == null) preferences = PilotSettings.load();
        return preferences;
    }

    static float stick(int axis, float fallback) {
        return active != null && active.analog ? active.sticks[axis] : fallback;
    }

    static boolean thermal() {
        return active != null && active.thermal;
    }

    static float zoom() {
        return active == null ? 1 : active.zoom;
    }

    static float cursorX() { return active == null ? 0 : active.look[CURSOR_X]; }
    static float cursorY() { return active == null ? 0 : active.look[CURSOR_Y]; }

    static WingControls wingControls(Hornet craft) {
        return active != null && active.drone == craft ? active.wing : null;
    }

    static boolean fpvView(Hornet craft) {
        var controls = wingControls(craft);
        return craft.variant().fpvWing() && (controls == null || controls.manualFpv());
    }

    static HornetHud.Aim markedPoint(Hornet craft) {
        var controls = wingControls(craft);
        return controls == null ? null : controls.marked();
    }

    private static boolean wingPilot() {
        return active != null && active.wing != null && active.pilot && active.drone instanceof Hornet
                && active.live(Minecraft.getInstance());
    }

    static Component startLabel() {
        var name = START.getTranslatedKeyMessage();
        if (START.matches(GLFW.GLFW_KEY_Y, 0) && !name.getString().equalsIgnoreCase("Y"))
            return Component.literal("Y / ").append(name);
        return name;
    }

    private static boolean canStart() {
        return active != null && active.pilot && active.drone instanceof Hornet craft
                && craft.awaitingStart() && active.live(Minecraft.getInstance());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void laptopKey(InputEvent.Key event) {
        if (event.getAction() == GLFW.GLFW_RELEASE) return;
        int code = event.getKey(), scan = event.getScanCode();
        // A second mod can own the same mapping and consume its queued click.
        // Latch a real key press on the current link only, never a GLFW repeat.
        boolean start = START.isActiveAndMatches(InputConstants.getKey(code, scan));
        if (start && event.getAction() == GLFW.GLFW_PRESS) active.startPressed = true;
        if (!start && !(wingPilot() && (!active.wing.geran && ATTACK.matches(code, scan)
                || IR.matches(code, scan) || DETONATE.matches(code, scan)
                || CAMERA.matches(code, scan) || OBSERVE.matches(code, scan)))) return;
        for (var key : Minecraft.getInstance().options.keyMappings) {
            if (key.getName().startsWith("key.kvn.") || !key.matches(code, scan)) continue;
            key.setDown(false);
            while (key.consumeClick()) {}
        }
    }

    // A release and the next press can both arrive before the next client tick.
    // Keep the edges of each mouse gesture, including taps shorter than a frame.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void selectionMouse(InputEvent.MouseButton.Pre event) {
        var input = active;
        if (input == null || input.wing == null || !input.wing.geran) return;
        var mc = Minecraft.getInstance();
        int button = event.getButton();
        if (event.getAction() == GLFW.GLFW_RELEASE && input.selectionButton == button) {
            input.selectionButton = -1;
            if (input.drone instanceof Hornet craft && input.wing.dragging()) {
                boolean valid = input.pilot && input.perspective == 0 && input.live(mc);
                input.wing.releaseBox(craft, HornetHud.pointerX(), HornetHud.pointerY(), valid);
                if (valid) event.setCanceled(true);
            }
            return;
        }
        if (event.getAction() != GLFW.GLFW_PRESS || !mc.options.keyAttack.matchesMouse(button)
                || !wingPilot() || input.perspective != 0 || !input.wing.canSelect()) return;
        input.selectionButton = button;
        input.wing.beginBox(HornetHud.pointerX(), HornetHud.pointerY());
        event.setCanceled(true);
    }

    private void select(Hornet craft) {
        if (!pilot || perspective != 0) return;
        if (!craft.hasObservationCamera()) {
            var aim = HornetHud.aim(craft);
            if (aim != null) aim.send(craft);
            return;
        }
        if (wing == null || !wing.canSelect()) return;
        if (wing.geran) wing.beginBox(HornetHud.pointerX(),HornetHud.pointerY());
        else if (WingHud.attackButton(wing)) wing.confirm(craft);
        else wing.select(HornetHud.aim(craft));
    }

    private boolean cursor() {
        return hornet && (wing == null || wing.cursor());
    }

    private void adjustZoom(float steps) { zoom = Mth.clamp(zoom + steps * .5f, 1, wing == null ? 8 : 10); }

    private boolean optics() { return mavic || hornet; }

    @SubscribeEvent
    public static void wheel(InputEvent.MouseScrollingEvent event) {
        if (ChuykaModel.canTune() && event.getScrollDeltaY() != 0) {
            event.setCanceled(true);
            FlightControl.tune(event.getScrollDeltaY() > 0 ? Chuyka.Tuning.NEXT : Chuyka.Tuning.PREVIOUS);
            return;
        }
        if (active == null || !active.optics() || !active.live(Minecraft.getInstance())) return;
        event.setCanceled(true);
        active.adjustZoom((float) event.getScrollDeltaY());
    }

    private DroneInput(LocalPlayer player, Drone drone, int id, boolean pilot) {
        this.drone = drone;
        this.droneId = id;
        this.pilot = pilot;
        var radio = VideoDevice.controls(player);
        mavic = drone instanceof Mavic || drone == null && radio.is(KvnMod.RC_PRO.get());
        hornet = drone instanceof Hornet || drone == null && radio.is(KvnMod.LAPTOP.get());
        if (drone instanceof Hornet h && h.hasObservationCamera()) wing = new WingControls(h.variant());
        mode = drone == null ? -1 : drone.defaultFlightMode();
        pilotYaw = player.getYRot();
        pilotPitch = Mth.clamp(player.getXRot(), -75, 75);
    }

    @SubscribeEvent
    public static void useRadio(InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        var hand = VideoDevice.controls(mc.player);
        if (hand.getItem() instanceof Chuyka && event.isUseItem()) {
            event.setSwingHand(false);
            event.setCanceled(true);
            if (event.getHand() == InteractionHand.MAIN_HAND && !pressed) {
                pressed = true;
                ChuykaModel.use(mc.options.keyShift.isDown());
            }
            return;
        }
        if (event.isUseItem() && !FlightControl.powered(hand)) {
            boolean placing = (hand.is(KvnMod.MONITOR.get()) || hand.is(KvnMod.LAPTOP.get()) && mc.player.isShiftKeyDown())
                    && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                    && hit.getDirection() == Direction.UP;
            boolean usingDesk = (hand.isEmpty() || hand.is(KvnMod.VIDEO_CABLE.get()))
                    && mc.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof VideoDevice;
            boolean usingFiber = hand.is(KvnMod.MODEM_ITEM.get()) || hand.getItem() instanceof FiberSpool
                    || hand.isEmpty() && mc.hitResult instanceof BlockHitResult block && mc.level != null
                    && mc.level.getBlockState(block.getBlockPos()).is(KvnMod.FIBER_MODEM.get());
            boolean usingSwift = hand.is(KvnMod.SWIFT.get()) || hand.is(KvnMod.SWIFT_BATTERY.get())
                    || hand.getItem() instanceof Swift.Pod
                    || hand.isEmpty() && mc.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof Swift;
            if (placing || usingDesk || usingFiber || usingSwift) {
                // Holding use through a placement, plug-in or exit must not immediately undo it.
                if (pressed) {
                    event.setSwingHand(false);
                    event.setCanceled(true);
                }
                pressed = true;
                return;
            }
        }
        var goggles = mc.player.getItemBySlot(EquipmentSlot.HEAD);
        boolean preview = FlightControl.previewHand(hand, goggles)
                && (FlightControl.powered(goggles) || (mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.MISS
                && mc.player.getOffhandItem().isEmpty()));
        if (!preview && !Handheld.isRadio(hand)) return;
        if (!event.isUseItem() && !FlightControl.powered(preview ? goggles : hand)) return;
        event.setSwingHand(false);
        event.setCanceled(true);
        if (event.isAttack() && active != null && active.drone != null && active.optics() && active.live(mc) && !active.attackHeld) {
            active.attackHeld = true;
            if (active.drone instanceof Hornet craft) active.select(craft);
            else active.drop = true;
        }
        if (!event.isUseItem() || event.getHand() != InteractionHand.MAIN_HAND || pressed) return;
        pressed = true;
        new FlightControl.Keys(true, mc.options.keyShift.isDown(), 0, 0, 0, 0, 0, false).send();
    }

    // Vanilla applies mouse sensitivity, smoothing and inversion before both ticks and frames.
    // Transfer just that rotation to the aircraft before the player sends movement or renders.
    private static void routeLook(Minecraft mc) {
        LocalPlayer player = mc.player;
        Drone drone = null;
        boolean radioLink = false;
        if (player != null && player.isAlive() && !player.isSpectator() && !(player.getVehicle() instanceof dev.kvn.SkyRanger)) {
            var radio = VideoDevice.controls(player);
            if (Handheld.isRadio(radio)) {
                drone = FlightControl.find(player.level(), radio);
                radioLink = FlightControl.powered(radio) && !FlightControl.lost(radio);
            } else if (FlightControl.find(player.level(), Display.receiver(mc)) instanceof Mavic preview) {
                drone = preview;
            }
        }
        // Keep sending controls during a tracking gap, until the server ends the link.
        if (drone == null && !radioLink) {
            active = null;
            return;
        }
        int id = drone != null ? drone.getId() : StackData.read(VideoDevice.controls(player)).getInt("DroneId");
        if (active == null || active.droneId != id || active.pilot != radioLink) {
            active = new DroneInput(player, drone, id, radioLink);
        } else {
            active.drone = drone;
            if (active.wing == null && drone instanceof Hornet h && h.hasObservationCamera())
                active.wing = new WingControls(h.variant());
            if (active.mode < 0 && drone != null) active.mode = drone.defaultFlightMode();
            if (active.live(mc)) {
                float dx = player.getYRot() - active.pilotYaw, dy = player.getXRot() - active.pilotPitch;
                // Invert manual deltas before integration. Do not flip an existing
                // trim value or the laptop cursor when toggling during a flight.
                if (active.pilot && !active.cursor()) dy *= settings().pitchSign();
                if (active.wing != null)
                    active.wing.mouse(active.look, dx, dy, active.zoom);
                else NativeClient.routeLook(active.look, dx, dy, active.zoom, active.hornet);
            }
        }
        player.setYRot(active.pilotYaw);
        player.yRotO = active.pilotYaw;
        player.setXRot(active.pilotPitch);
        player.xRotO = active.pilotPitch;
    }

    private boolean live(Minecraft mc) {
        return mc.screen == null && mc.isWindowActive() && mc.player != null && (optics() || (StackData.has(mc.player.getMainHandItem())
                && StackData.read(mc.player.getMainHandItem()).getInt("Screen") == 0));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void frame(RenderFrameEvent.Pre event) {
        routeLook(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void beforeTick(ClientTickEvent.Pre event) {
        var mc = Minecraft.getInstance();
        routeLook(mc);
        // Keep the player's own camera setting intact. The new view belongs to this link.
        if (active != null && active.pilot && mc.screen == null && mc.getOverlay() == null) {
            while (mc.options.keyTogglePerspective.consumeClick())
                active.perspective = (active.perspective + 1) % 3;
        }
    }

    static int perspective() {
        return active != null && active.pilot && active.drone != null && !active.drone.isRemoved()
                ? active.perspective : 0;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        routeLook(mc);
        ChuykaModel.tick(mc);
        if (!mc.options.keyUse.isDown()) pressed = false;
        boolean start = active != null && active.startPressed;
        if (active != null) {
            active.startPressed = false;
            // Some overlays intercept both the key event and the click queue.
            // Only accept an up-to-down transition while this link has focus.
            var key = START.getKey();
            boolean watch = key.getType() == InputConstants.Type.KEYSYM && key.getValue() >= GLFW.GLFW_KEY_SPACE
                    && START.isActiveAndMatches(key);
            boolean down = watch && InputConstants.isKeyDown(mc.getWindow().getWindow(), key.getValue());
            start |= down && !active.startHeld;
            active.startHeld = !watch || down;
        }
        while (START.consumeClick()) start = true;
        while (INVERT.consumeClick()) {
            if (active == null || !active.pilot || !active.live(mc)) continue;
            var tuning = settings();
            var key = !tuning.togglePitch() ? "kvn.pitch.error" :
                    tuning.pitchSign() < 0 ? "kvn.pitch.inverted" : "kvn.pitch.normal";
            mc.player.displayClientMessage(Component.translatable(key), true);
        }
        if (start && canStart()) new FlightControl.StartWing(active.droneId).send();
        while (OBSERVE.consumeClick()) {
            if (wingPilot()) {
                if (active.wing.direct()) active.wing.clearMark(((Hornet)active.drone).waypoint() != null);
                else active.wing.toggleLook();
                if (active.wing.geran && active.wing.freeLook()) {
                    active.perspective = 0;
                    active.look[CURSOR_X] = active.look[CURSOR_Y] = 0;
                }
            }
        }
        while (ATTACK.consumeClick()) {
            if (wingPilot() && !active.wing.geran) active.wing.confirm((Hornet) active.drone);
        }
        while (IR.consumeClick()) {
            if (wingPilot()) active.thermal = !active.thermal;
        }
        while (CAMERA.consumeClick()) {
            if (wingPilot()) {
                if (active.wing.manualFpv() || active.wing.geran) active.perspective = active.perspective == 0 ? 1 : 0;
                else active.wing.changeCamera();
            }
        }
        while (DETONATE.consumeClick()) {
            if (wingPilot() && ((Hornet)active.drone).flightTicks() >= 7) active.drop = true;
        }
        while (THERMAL.consumeClick()) {
            if (active != null && active.optics() && active.live(mc)) active.thermal = !active.thermal;
        }
        while (TELEMETRY.consumeClick()) {
            if (active != null && active.pilot && active.live(mc)) active.debug = !active.debug;
        }
        while (MODE.consumeClick()) {
            if (active != null && active.drone != null && active.pilot && !active.hornet && active.live(mc)) {
                active.mode = active.mavic ? 3 + (active.mode - 2) % 3 : (active.mode + 1) % 2;
                mc.player.displayClientMessage(Component.literal(FlightHud.mode(active.mode)), true);
            }
        }
        if (active == null || mc.isPaused()) return;
        if (active.wing != null && active.drone instanceof Hornet h) active.wing.update(h);
        active.sendControls(mc);
    }

    private void sendControls(Minecraft mc) {
        var keys = mc.options;
        boolean live = live(mc);
        if (!keys.keyAttack.isDown()) attackHeld = false;
        if (wing != null && wing.geran) {
            boolean selecting = live && pilot && perspective == 0 && wing.canSelect() && drone instanceof Hornet;
            if (!selecting) {
                selectionButton = -1;
                wing.cancelBox();
            } else if (selectionButton < 0 && !keys.keyAttack.isDown()) {
                // Fallback for a keyboard binding or an injected interaction.
                wing.releaseBox((Hornet)drone, HornetHud.pointerX(), HornetHud.pointerY(), true);
            }
        }
        var tuning = settings();
        analog = live && pilot && tuning.poll(pad, sticks);
        int forward = live ? axis(FORWARD.isDown(), BACK.isDown()) : 0;
        if (!mavic) forward *= tuning.pitchSign();
        int right = live ? axis(RIGHT.isDown(), LEFT.isDown()) : 0;
        float yaw = analog ? sticks[1] : 0;
        float pitch = analog ? sticks[2] * (mavic ? 1 : tuning.pitchSign()) : 0;
        float roll = analog ? sticks[3] : 0;
        if (mavic) {
            if (right != 0) yaw = right;
        } else if (!hornet) {
            if (forward != 0) pitch = forward;
            if (right != 0) roll = right;
        }
        int throttle = live ? axis(keys.keyUp.isDown(), keys.keyDown.isDown()) : 0;
        // The Gerans are steered with the mouse. The keyboard only sets thrust and modes.
        boolean mouseOnly = wing != null && wing.geran;
        if (mouseOnly) forward = right = 0;
        if (wing != null && !mouseOnly) {
            if (wing.mode() == WingControls.Mode.ATTACK && live && (forward != 0 || right != 0
                    || keys.keyLeft.isDown() || keys.keyRight.isDown())) wing.observe(false);
        }
        boolean observing = wing != null && wing.holdHeading();
        float pitchInput = hornet ? forward : live ? look[PITCH] : 0;
        float rollInput = hornet ? right : live ? look[ROLL] : 0;
        if (observing) {
            pitchInput = rollInput = yaw = pitch = roll = 0;
        } else if (wing != null && wing.manualFpv()) {
            boolean flying = live && drone instanceof Hornet h && h.flightTicks() >= 7;
            wing.sampleFpv(flying, forward, right, keys.keyJump.isDown());
            pitchInput = wing.elevator();
            rollInput = wing.bank();
            yaw = Mth.clamp(yaw + .55f * rollInput, -1, 1);
        } else if (wing != null && live && !cursor()) {
            if (forward == 0) pitchInput = wing.elevator();
            if (right == 0) {
                rollInput = wing.bank();
                yaw = Mth.clamp(yaw + (mouseOnly ? 1 : .6f) * rollInput, -1, 1);
                if (mouseOnly) rollInput *= .68f;
            }
        }
        int turn = live && !observing && !mouseOnly ? axis(keys.keyRight.isDown(), keys.keyLeft.isDown()) : 0;
        var sample = new FlightControl.Keys(false, false,
                throttle, turn,
                pitchInput, rollInput,
                live ? axis(keys.keyJump.isDown(), keys.keyShift.isDown()) : 0, live && drop,
                wing != null && drop ? Hornet.DETONATE_MODE :
                        observing ? Hornet.OBSERVE_MODE : mode >= 0 ? mode : (mavic ? 4 : 0),
                analog ? sticks[0] : -2, yaw, pitch, roll, tuning.deadzone, tuning.expo,
                tuning.ratePitch, tuning.rateYaw, tuning.rateRoll);
        if (pilot && drone != null) drone.predict(sample);
        sample.send();
        if (wing != null) {
            wing.tick();
            if (pilot && wing.geran) wing.syncOptics(mc.getConnection(), droneId);
        }
        drop = false;
        look[PITCH] = look[ROLL] = 0;
    }

    @SubscribeEvent
    public static void instruments(RenderGuiEvent.Post event) {
        if (active != null && active.debug && active.drone != null && active.live(Minecraft.getInstance()))
            FlightHud.draw(event.getGuiGraphics(), active.drone, active.analog);
    }

    private static int axis(boolean positive, boolean negative) {
        return Boolean.compare(positive, negative);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void input(MovementInputUpdateEvent event) {
        var player = event.getEntity();
        if (player.getVehicle() instanceof dev.kvn.SkyRanger) return;
        var radio = VideoDevice.controls(player);
        if (FlightControl.lost(radio)) return;
        if (Display.receiver(Minecraft.getInstance()).isEmpty()
                && !FlightControl.powered(radio)) return;
        var input = event.getInput();
        input.leftImpulse = input.forwardImpulse = 0;
        input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
        player.setSprinting(false);
        player.setDeltaMovement(0, player.getAbilities().flying ? 0 : player.getDeltaMovement().y, 0);
    }
}
