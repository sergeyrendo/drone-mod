package dev.kvn.client;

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
import net.minecraft.client.player.LocalPlayer;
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
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class DroneInput {
    private static boolean pressed;
    private static DroneInput active;

    private final Drone drone;
    private final float pilotYaw, pilotPitch;
    private static final int PITCH = 0, ROLL = 1, CURSOR_X = 2, CURSOR_Y = 3;
    private final float[] look = new float[4];
    private boolean drop, attackHeld;
    private boolean thermal;
    private float zoom = 1;
    static final KeyMapping THERMAL = new KeyMapping("key.kvn.thermal", GLFW.GLFW_KEY_V, "key.categories.kvn");

    static boolean thermal() {
        return active != null && active.thermal;
    }

    static float zoom() {
        return active == null ? 1 : active.zoom;
    }

    static float cursorX() { return active == null ? 0 : active.look[CURSOR_X]; }
    static float cursorY() { return active == null ? 0 : active.look[CURSOR_Y]; }

    private boolean optics() { return drone instanceof Mavic || drone instanceof Hornet; }

    @SubscribeEvent
    public static void wheel(InputEvent.MouseScrollingEvent event) {
        if (ChuykaModel.canTune() && event.getScrollDeltaY() != 0) {
            event.setCanceled(true);
            FlightControl.tune(event.getScrollDeltaY() > 0 ? Chuyka.Tuning.NEXT : Chuyka.Tuning.PREVIOUS);
            return;
        }
        if (active == null || !active.optics() || !active.live(Minecraft.getInstance())) return;
        event.setCanceled(true);
        active.zoom = Mth.clamp(active.zoom + (float) event.getScrollDeltaY() * 0.5f, 1, 8);
    }

    private DroneInput(LocalPlayer player, Drone drone) {
        this.drone = drone;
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
        if (event.isAttack() && active != null && active.optics() && active.live(mc) && !active.attackHeld) {
            active.attackHeld = true;
            if (active.drone instanceof Hornet craft) HornetHud.click(craft);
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
        if (active == null || active.drone != drone) {
            active = new DroneInput(player, drone);
        } else if (active.live(mc)) {
            NativeClient.routeLook(active.look, player.getYRot() - active.pilotYaw, player.getXRot() - active.pilotPitch,
                    active.zoom, drone instanceof Hornet);
        }
        player.setYRot(active.pilotYaw);
        player.yRotO = active.pilotYaw;
        player.setXRot(active.pilotPitch);
        player.xRotO = active.pilotPitch;
    }

    private boolean live(Minecraft mc) {
        return mc.screen == null && mc.player != null && (optics() || (StackData.has(mc.player.getMainHandItem())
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
        while (THERMAL.consumeClick()) {
            if (active != null && active.optics() && active.live(mc)) active.thermal = !active.thermal;
        }
        if (active == null || mc.isPaused()) return;
        var keys = mc.options;
        if (!keys.keyAttack.isDown()) active.attackHeld = false;
        boolean live = active.live(mc);
        new FlightControl.Keys(false, false,
                live ? axis(keys.keyUp.isDown(), keys.keyDown.isDown()) : 0,
                live ? axis(keys.keyRight.isDown(), keys.keyLeft.isDown()) : 0,
                live ? active.look[PITCH] : 0, live ? active.look[ROLL] : 0,
                live ? axis(keys.keyJump.isDown(), keys.keyShift.isDown()) : 0, live && active.drop).send();
        active.drop = false;
        active.look[PITCH] = active.look[ROLL] = 0;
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
