package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.Chuyka;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import dev.kvn.Handheld;
import dev.kvn.Hornet;
import dev.kvn.VideoDevice;
import dev.kvn.Mavic;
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
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class DroneInput {
    private static boolean pressed;
    private static DroneInput active;

    private final Drone drone;
    private final float pilotYaw, pilotPitch;
    private float pitchDelta, rollDelta;
    private boolean drop, attackHeld;
    private boolean thermal;
    private float zoom = 1;
    private float cursorX, cursorY;
    static final KeyMapping THERMAL = new KeyMapping("key.kvn.thermal", GLFW.GLFW_KEY_V, "key.categories.kvn");

    static boolean thermal() {
        return active != null && active.thermal;
    }

    static float zoom() {
        return active == null ? 1 : active.zoom;
    }

    static float cursorX() { return active == null ? 0 : active.cursorX; }
    static float cursorY() { return active == null ? 0 : active.cursorY; }

    private boolean optics() { return drone instanceof Mavic || drone instanceof Hornet; }

    @SubscribeEvent
    public static void wheel(InputEvent.MouseScrollingEvent event) {
        if (ChuykaModel.canTune() && event.getScrollDelta() != 0) {
            event.setCanceled(true);
            FlightControl.tune(event.getScrollDelta() > 0 ? Chuyka.Tuning.NEXT : Chuyka.Tuning.PREVIOUS);
            return;
        }
        if (active == null || !active.optics() || !active.live(Minecraft.getInstance())) return;
        event.setCanceled(true);
        active.zoom = Mth.clamp(active.zoom + (float) event.getScrollDelta() * 0.5f, 1, 8);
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
            if (placing || usingDesk) {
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
        } else if (active.live(mc) && drone instanceof Hornet) {
            // Screen coordinates stay independent of the pilot's orientation and optical zoom.
            active.cursorX = Mth.clamp(active.cursorX + (player.getYRot()-active.pilotYaw) / 58f, -0.97f, 0.97f);
            active.cursorY = Mth.clamp(active.cursorY + (player.getXRot()-active.pilotPitch) / 35f, -0.95f, 0.93f);
        } else if (active.live(mc)) {
            active.rollDelta += (player.getYRot() - active.pilotYaw) / active.zoom;
            active.pitchDelta += (active.pilotPitch - player.getXRot()) / active.zoom;
        }
        player.setYRot(active.pilotYaw);
        player.yRotO = active.pilotYaw;
        player.setXRot(active.pilotPitch);
        player.xRotO = active.pilotPitch;
    }

    private boolean live(Minecraft mc) {
        return mc.screen == null && mc.player != null && (optics() || (mc.player.getMainHandItem().hasTag()
                && mc.player.getMainHandItem().getTag().getInt("Screen") == 0));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) routeLook(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        routeLook(mc);
        if (event.phase != TickEvent.Phase.END) return;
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
                live ? active.pitchDelta : 0, live ? active.rollDelta : 0,
                live ? axis(keys.keyJump.isDown(), keys.keyShift.isDown()) : 0, live && active.drop).send();
        active.drop = false;
        active.pitchDelta = active.rollDelta = 0;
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
