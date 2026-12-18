package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.HitResult;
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

    private DroneInput(LocalPlayer player, Drone drone) {
        this.drone = drone;
        pilotYaw = player.getYRot();
        pilotPitch = Mth.clamp(player.getXRot(), -75, 75);
    }

    @SubscribeEvent
    public static void useRadio(InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        var hand = mc.player.getMainHandItem();
        var goggles = mc.player.getItemBySlot(EquipmentSlot.HEAD);
        boolean preview = FlightControl.previewHand(hand, goggles)
                && (FlightControl.powered(goggles) || (mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.MISS
                && mc.player.getOffhandItem().isEmpty()));
        if (!preview && !hand.is(KvnMod.CONTROLLER.get())) return;
        if (!event.isUseItem() && !FlightControl.powered(preview ? goggles : hand)) return;
        event.setSwingHand(false);
        event.setCanceled(true);
        if (!event.isUseItem() || event.getHand() != InteractionHand.MAIN_HAND || pressed) return;
        pressed = true;
        new FlightControl.Keys(true, mc.options.keyShift.isDown(), 0, 0, 0, 0).send();
    }

    // Vanilla applies mouse sensitivity, smoothing and inversion before both ticks and frames.
    // Transfer just that rotation to the aircraft before the player sends movement or renders.
    private static void routeLook(Minecraft mc) {
        LocalPlayer player = mc.player;
        Drone drone = player == null || !player.isAlive() || player.isSpectator()
                || !player.getMainHandItem().is(KvnMod.CONTROLLER.get()) ? null
                : FlightControl.find(player.level(), player.getMainHandItem());
        if (drone == null) {
            active = null;
            return;
        }
        if (active == null || active.drone != drone) {
            active = new DroneInput(player, drone);
        } else if (active.live(mc)) {
            active.rollDelta += player.getYRot() - active.pilotYaw;
            active.pitchDelta += active.pilotPitch - player.getXRot();
        }
        player.setYRot(active.pilotYaw);
        player.yRotO = active.pilotYaw;
        player.setXRot(active.pilotPitch);
        player.xRotO = active.pilotPitch;
    }

    private boolean live(Minecraft mc) {
        return mc.screen == null && mc.player.getMainHandItem().getTag().getInt("Screen") == 0;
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
        if (!mc.options.keyUse.isDown()) pressed = false;
        if (active == null || mc.isPaused()) return;
        var keys = mc.options;
        boolean live = active.live(mc);
        new FlightControl.Keys(false, false,
                live ? axis(keys.keyUp.isDown(), keys.keyDown.isDown()) : 0,
                live ? axis(keys.keyRight.isDown(), keys.keyLeft.isDown()) : 0,
                live ? active.pitchDelta : 0, live ? active.rollDelta : 0).send();
        active.pitchDelta = active.rollDelta = 0;
    }

    private static int axis(boolean positive, boolean negative) {
        return Boolean.compare(positive, negative);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void input(MovementInputUpdateEvent event) {
        var player = event.getEntity();
        if (Display.receiver(Minecraft.getInstance()).isEmpty()
                && FlightControl.find(player.level(), player.getMainHandItem()) == null) return;
        var input = event.getInput();
        input.leftImpulse = input.forwardImpulse = 0;
        input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
        player.setSprinting(false);
        player.setDeltaMovement(0, player.getAbilities().flying ? 0 : player.getDeltaMovement().y, 0);
    }
}
