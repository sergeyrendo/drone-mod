package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.FiberSpool;
import dev.kvn.Chuyka;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import dev.kvn.StackData;
import dev.kvn.Handheld;
import dev.kvn.Hornet;
import dev.kvn.WingVariant;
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
    private static final int PITCH = 0, ROLL = 1, CURSOR_X = 2, CURSOR_Y = 3;
    private final float[] look = new float[4];
    private final float[] sticks = new float[4];
    private final GLFWGamepadState pad = GLFWGamepadState.create();
    private boolean debug, analog;
    private int mode;
    private boolean drop, attackHeld;
    private boolean thermal;
    private float zoom = 1;
    private WingControls wing;
    private HornetHud.Aim marked;
    static final KeyMapping OBSERVE = key("wing.observe", GLFW.GLFW_KEY_X);
    static final KeyMapping ATTACK = key("wing.attack", GLFW.GLFW_KEY_Z);
    static final KeyMapping THERMAL = key("thermal", GLFW.GLFW_KEY_V);
    static final KeyMapping MODE = key("mode", GLFW.GLFW_KEY_F6);
    static final KeyMapping TELEMETRY = key("telemetry", GLFW.GLFW_KEY_F7);
    private static final KeyMapping FORWARD = key("forward", GLFW.GLFW_KEY_UP);
    private static final KeyMapping BACK = key("back", GLFW.GLFW_KEY_DOWN);
    private static final KeyMapping RIGHT = key("right", GLFW.GLFW_KEY_RIGHT);
    private static final KeyMapping LEFT = key("left", GLFW.GLFW_KEY_LEFT);

    private static KeyMapping key(String action, int code) {
        return new KeyMapping("key.kvn." + action, code, "key.categories.kvn");
    }

    static void registerKeys(RegisterKeyMappingsEvent event) {
        IKeyConflictContext laptop = new IKeyConflictContext() {
            public boolean isActive() { return wingPilot(); }
            public boolean conflicts(IKeyConflictContext other) { return this == other; }
        };
        OBSERVE.setKeyConflictContext(laptop);
        ATTACK.setKeyConflictContext(laptop);
        for (var key : new KeyMapping[]{THERMAL, MODE, TELEMETRY, FORWARD, BACK, RIGHT, LEFT, OBSERVE, ATTACK})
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

    static HornetHud.Aim markedPoint(Hornet craft) {
        return wingControls(craft) == null ? null : active.marked;
    }

    private static boolean wingPilot() {
        return active != null && active.wing != null && active.pilot && active.drone instanceof Hornet
                && active.live(Minecraft.getInstance());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void laptopKey(InputEvent.Key event) {
        if (event.getAction() == GLFW.GLFW_RELEASE || !wingPilot()
                || !ATTACK.matches(event.getKey(), event.getScanCode())) return;
        for (var key : Minecraft.getInstance().options.keyMappings) {
            if (key.getName().equals("justzoom.keybinds.keybind.zoom")
                    && key.matches(event.getKey(), event.getScanCode())) {
                key.setDown(false);
                while (key.consumeClick()) {}
            }
        }
    }

    private void select(Hornet craft, boolean attack) {
        if (!pilot || wing == null) return;
        if (!attack) {
            marked = HornetHud.aim(craft);
            if (wing.observing()) look[CURSOR_X] = look[CURSOR_Y] = 0;
            return;
        }
        var aim = marked;
        if (aim == null) return;
        marked = null;
        if (!aim.valid(craft)) return;
        wing.observe(false);
        look[CURSOR_X] = look[CURSOR_Y] = 0;
        aim.send(craft);
    }

    private boolean cursor() {
        return drone instanceof Hornet h && (h.variant() == WingVariant.HORNET || wing != null && wing.observing());
    }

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
        int max = active.drone instanceof Hornet h && h.variant() != WingVariant.HORNET ? 10 : 8;
        active.zoom = Mth.clamp(active.zoom + (float) event.getScrollDeltaY() * 0.5f, 1, max);
    }

    private DroneInput(LocalPlayer player, Drone drone, int id, boolean pilot) {
        this.drone = drone;
        this.droneId = id;
        this.pilot = pilot;
        var radio = VideoDevice.controls(player);
        mavic = drone instanceof Mavic || drone == null && radio.is(KvnMod.RC_PRO.get());
        hornet = drone instanceof Hornet || drone == null && radio.is(KvnMod.LAPTOP.get());
        if (drone instanceof Hornet) wing = new WingControls();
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
            if (active.drone instanceof Hornet craft) active.select(craft, false);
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
            if (active.wing == null && drone instanceof Hornet) active.wing = new WingControls();
            if (active.mode < 0 && drone != null) active.mode = drone.defaultFlightMode();
            if (active.live(mc)) {
                float dx = player.getYRot() - active.pilotYaw, dy = player.getXRot() - active.pilotPitch;
                if (active.wing != null && !active.cursor()) active.wing.move(dx, dy, active.zoom);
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
        routeLook(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        routeLook(mc);
        ChuykaModel.tick(mc);
        if (!mc.options.keyUse.isDown()) pressed = false;
        while (OBSERVE.consumeClick()) {
            if (wingPilot()) {
                active.wing.observe(!active.wing.observing());
                active.marked = null;
                active.look[CURSOR_X] = active.look[CURSOR_Y] = 0;
            }
        }
        while (ATTACK.consumeClick()) {
            if (wingPilot()) active.select((Hornet) active.drone, true);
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
        if (active.marked != null && active.drone instanceof Hornet h && !active.marked.valid(h)) active.marked = null;
        active.sendControls(mc);
    }

    private void sendControls(Minecraft mc) {
        var keys = mc.options;
        if (!keys.keyAttack.isDown()) attackHeld = false;
        boolean live = live(mc);
        var tuning = settings();
        analog = live && pilot && tuning.poll(pad, sticks);
        int forward = live ? axis(FORWARD.isDown(), BACK.isDown()) : 0;
        int right = live ? axis(RIGHT.isDown(), LEFT.isDown()) : 0;
        float yaw = analog ? sticks[1] : 0;
        float pitch = analog ? sticks[2] : 0;
        float roll = analog ? sticks[3] : 0;
        if (mavic) {
            if (right != 0) yaw = right;
        } else if (!hornet) {
            if (forward != 0) pitch = forward;
            if (right != 0) roll = right;
        }
        boolean observing = wing != null && wing.observing();
        float pitchInput = hornet ? forward : live ? look[PITCH] : 0;
        float rollInput = hornet ? right : live ? look[ROLL] : 0;
        if (observing) {
            pitchInput = rollInput = yaw = pitch = roll = 0;
        } else if (wing != null && live && !cursor()) {
            if (forward == 0) pitchInput = wing.elevator();
            if (right == 0) {
                rollInput = wing.bank();
                yaw = Mth.clamp(yaw + .6f * rollInput, -1, 1);
            }
        }
        var sample = new FlightControl.Keys(false, false,
                live ? axis(keys.keyUp.isDown(), keys.keyDown.isDown()) : 0,
                live && !observing ? axis(keys.keyRight.isDown(), keys.keyLeft.isDown()) : 0,
                pitchInput, rollInput,
                live ? axis(keys.keyJump.isDown(), keys.keyShift.isDown()) : 0, live && drop,
                observing ? Hornet.OBSERVE_MODE : mode >= 0 ? mode : (mavic ? 4 : 0),
                analog ? sticks[0] : -2, yaw, pitch, roll, tuning.deadzone, tuning.expo,
                tuning.ratePitch, tuning.rateYaw, tuning.rateRoll);
        if (pilot && drone != null) drone.predict(sample);
        sample.send();
        if (wing != null) wing.tick();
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
