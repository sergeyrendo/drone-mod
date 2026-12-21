package dev.kvn.client;

import dev.kvn.Chipa;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class ChipaInput {
    private static float previous, current;
    private static int pendingSlot = -1;

    private static boolean held(Minecraft mc) {
        return mc.player != null && mc.player.isAlive() && !mc.player.isSpectator()
                && !(mc.player.getVehicle() instanceof SkyRanger)
                && mc.player.getMainHandItem().is(KvnMod.CHIPA.get());
    }

    @SubscribeEvent public static void interact(InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        if (!held(mc) || !(event.isAttack() || event.isUseItem())) return;
        event.setSwingHand(false);
        event.setCanceled(true);
        // Use the item directly, including when aiming at a block with its own interaction.
        if (event.isUseItem() && event.getHand() == InteractionHand.MAIN_HAND) {
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        }
    }

    @SubscribeEvent public static void beforeTick(ClientTickEvent.Pre event) {
        var mc = Minecraft.getInstance();
        if (!held(mc) || mc.isPaused() || mc.screen != null) {
            pendingSlot = -1;
            return;
        }
        var stack = mc.player.getMainHandItem();
        int slot = mc.player.getInventory().selected;
        if (pendingSlot != slot || Chipa.shotTicks(stack, mc.level, 0) >= 0) pendingSlot = -1;
        // Read clicks before vanilla consumes attacks while aiming.
        if (mc.options.keyAttack.consumeClick() && Chipa.shotTicks(stack, mc.level, 0) < 0) pendingSlot = slot;
        if (pendingSlot == slot && Chipa.pinTicks(stack, mc.level, 0) >= Chipa.PIN_TICKS) {
            pendingSlot = -1;
            FlightControl.chipa(Chipa.Action.FIRE);
        }
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (!held(mc)) {
            previous = current = 0;
            return;
        }
        if (mc.isPaused()) return;
        previous = current;
        boolean raised = mc.screen == null && mc.player.getUseItem().is(KvnMod.CHIPA.get())
                && Chipa.pinTicks(mc.player.getMainHandItem(), mc.level, 0) >= Chipa.PIN_TICKS - 4;
        current = Mth.approach(current, raised ? 1f : 0f, 0.2f);
    }

    static float aim(float partial) {
        float t = Mth.lerp(partial, previous, current);
        return t*t*(3-2*t);
    }

    @SubscribeEvent public static void zoom(ViewportEvent.ComputeFov event) {
        if (event.usedConfiguredFov() && Minecraft.getInstance().options.getCameraType().isFirstPerson()) {
            event.setFOV(event.getFOV() * (1 - 0.25 * aim((float)event.getPartialTick())));
        }
    }
}
