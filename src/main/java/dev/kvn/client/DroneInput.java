package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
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
    private float yaw, pitch;

    private DroneInput(LocalPlayer player, Drone drone) {
        this.drone = drone;
        pilotYaw = player.getYRot();
        pilotPitch = Mth.clamp(player.getXRot(), -75, 75);
        yaw = drone.getYRot();
        pitch = drone.getXRot();
    }

    @SubscribeEvent
    public static void useRadio(InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !mc.player.getMainHandItem().is(KvnMod.CONTROLLER.get())) return;
        if (!event.isUseItem() && !FlightControl.powered(mc.player.getMainHandItem())) return;
        event.setSwingHand(false);
        event.setCanceled(true);
        if (!event.isUseItem() || event.getHand() != InteractionHand.MAIN_HAND || pressed) return;
        pressed = true;
        new FlightControl.Keys(true, mc.options.keyShift.isDown(), 0, 0, 0, 0, 0).send();
    }

    // Vanilla applies mouse sensitivity, smoothing and inversion before both ticks and frames.
    // Transfer just that rotation to the aircraft before the player sends movement or renders.
    private static void routeLook(Minecraft mc) {
        LocalPlayer player = mc.player;
        Drone drone = player == null || !player.isAlive() || player.isSpectator() ? null
                : FlightControl.find(player.level(), player.getMainHandItem());
        if (drone == null) {
            active = null;
            return;
        }
        if (active == null || active.drone != drone) {
            active = new DroneInput(player, drone);
        } else if (active.live(mc)) {
            active.yaw = Mth.wrapDegrees(active.yaw + (player.getYRot() - active.pilotYaw));
            active.pitch = Mth.clamp(active.pitch + (player.getXRot() - active.pilotPitch), -55, 75);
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
                live ? axis(keys.keyLeft.isDown(), keys.keyRight.isDown()) : 0,
                live ? axis(keys.keyJump.isDown(), keys.keyShift.isDown()) : 0,
                active.yaw, active.pitch).send();
    }

    private static int axis(boolean positive, boolean negative) {
        return Boolean.compare(positive, negative);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void input(MovementInputUpdateEvent event) {
        var player = event.getEntity();
        if (FlightControl.find(player.level(), player.getMainHandItem()) == null) return;
        var input = event.getInput();
        input.leftImpulse = input.forwardImpulse = 0;
        input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
        player.setSprinting(false);
        player.setDeltaMovement(0, player.getAbilities().flying ? 0 : player.getDeltaMovement().y, 0);
    }
}
