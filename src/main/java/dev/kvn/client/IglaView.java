package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.FlightControl;
import dev.kvn.Igla;
import dev.kvn.IglaMissile;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class IglaView {
    private static float lastRaise, raise;
    private static double fov;
    private static SoundInstance tone;
    private static int tracking;
    private static boolean lockedTone;

    @SubscribeEvent
    public static void restoreArms(RenderPlayerEvent.Post event) {
        var held = event.getEntity().getMainHandItem();
        if (!held.is(KvnMod.IGLA.get()) && !held.is(KvnMod.CHIPA.get())) return;
        var model = event.getRenderer().getModel();
        model.leftArm.yScale = model.rightArm.yScale = model.leftSleeve.yScale = model.rightSleeve.yScale = 1;
    }

    static float raise(float partial) {
        float t = Mth.lerp(partial, lastRaise, raise);
        return t * t * (3 - 2 * t);
    }

    private static ItemStack aiming(Minecraft mc) {
        if (mc.player == null || !mc.player.isAlive() || mc.player.isSpectator() || mc.screen != null) return ItemStack.EMPTY;
        var stack = mc.player.getMainHandItem();
        return stack.is(KvnMod.IGLA.get()) && mc.player.getUseItem().is(KvnMod.IGLA.get()) ? stack : ItemStack.EMPTY;
    }

    @SubscribeEvent
    public static void beforeTick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        ItemStack stack = aiming(mc);
        // Vanilla consumes attacks while an item is in use. Read the bound key before that.
        if (!stack.isEmpty() && mc.options.keyUse.isDown() && mc.options.keyAttack.consumeClick() && Igla.locked(stack)) {
            // Silence this lock immediately, even before the server clears it on a slow connection.
            stopTone(mc);
            FlightControl.fireIgla(Igla.targetId(stack));
        }
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ItemStack stack = aiming(mc);
        if (mc.isPaused()) return;
        lastRaise = raise;
        if (mc.player == null || !mc.player.getMainHandItem().is(KvnMod.IGLA.get())) {
            lastRaise = raise = 0;
        } else {
            float shot = Igla.shotTicks(stack, mc.level, 0);
            boolean up = !stack.isEmpty() && (Igla.reloadTicks(stack, mc.level, 0) >= Igla.RELOAD_TICKS
                    || shot < IglaMissile.EXIT_TICKS);
            raise = Mth.clamp(raise + (up ? 0.16f : -0.16f), 0, 1);
        }
        updateTone(mc, Igla.targetId(stack), Igla.locked(stack));
    }

    private static void stopTone(Minecraft mc) {
        if (tone != null) mc.getSoundManager().stop(tone);
        tone = null;
    }

    private static void updateTone(Minecraft mc, int id, boolean locked) {
        if (id == tracking && locked == lockedTone) return;
        stopTone(mc);
        tracking = id;
        lockedTone = locked;
        if (id == 0) return;
        var sound = locked ? KvnMod.IGLA_LOCKED.get() : KvnMod.IGLA_SEARCH.get();
        tone = new SimpleSoundInstance(sound.getLocation(), SoundSource.PLAYERS,
                0.65f, 1f, SoundInstance.createUnseededRandom(), locked, 0,
                SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        mc.getSoundManager().play(tone);
    }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        updateTone(Minecraft.getInstance(), 0, false);
    }

    @SubscribeEvent
    public static void zoom(ViewportEvent.ComputeFov event) {
        if ((raise == 0 && lastRaise == 0) || !event.usedConfiguredFov()
                || !Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        double up = raise((float)event.getPartialTick());
        fov = event.getFOV() * (1 - 0.38 * up);
        event.setFOV(fov);
    }

    @SubscribeEvent
    public static void sight(RenderGuiLayerEvent.Pre event) {
        if (!event.getName().equals(VanillaGuiLayers.CROSSHAIR)) return;
        Minecraft mc = Minecraft.getInstance();
        ItemStack stack = aiming(mc);
        if (stack.isEmpty() || !mc.options.getCameraType().isFirstPerson() || mc.options.hideGui) return;
        event.setCanceled(true);
        var g = event.getGuiGraphics();
        int cx = g.guiWidth() / 2, cy = g.guiHeight() / 2;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float shot = Igla.reloadTicks(stack, mc.level, partial);
        boolean locked = Igla.locked(stack);
        boolean hasTarget = Igla.targetId(stack) != 0;
        boolean reload = shot < Igla.RELOAD_TICKS && !Igla.emptyTube(stack);
        boolean empty = !Igla.hasAmmo(mc.player);
        String status = empty ? "empty" : reload ? "reload" : locked ? "locked" : hasTarget ? "tracking" : "search";
        int color = empty ? 0xffff7764 : locked ? 0xff7fff8e : hasTarget ? 0xffffcf55 : 0xffe6edf2;
        float progress = reload ? shot / Igla.RELOAD_TICKS : locked ? 1 :
                Mth.clamp(Igla.trackingTicks(stack, mc.level, partial) / Igla.LOCK_TICKS, 0, 1);
        if (hasTarget && mc.level.getEntity(Igla.targetId(stack)) instanceof Drone drone) {
            var camera = mc.gameRenderer.getMainCamera();
            var pos = Igla.center(drone, partial).subtract(camera.getPosition()).toVector3f();
            float depth = pos.dot(camera.getLookVector());
            if (depth > 0 && fov > 0) {
                double scale = cy / (depth * Math.tan(Math.toRadians(fov * 0.5)));
                brackets(g, cx - (int)Math.round(pos.dot(camera.getLeftVector()) * scale),
                        cy - (int)Math.round(pos.dot(camera.getUpVector()) * scale),
                        Math.max(12, Math.round(cy * (0.15f - 0.04f * progress))), color);
            }
        }
        int y = cy + Math.max(26, cy / 4);
        var label = Component.translatable("kvn.igla." + status);
        int width = Math.max(42, mc.font.width(label) / 2 + 6);
        g.fill(cx - width, y - 3, cx + width, y + 13, 0x990c1215);
        g.drawCenteredString(mc.font, label, cx, y, color);
        if (!empty && (hasTarget || reload)) {
            g.fill(cx - width, y + 10, cx + width, y + 12, 0x884a545c);
            g.fill(cx - width, y + 10, cx - width + Math.round(2 * width * progress), y + 12, color);
        }
    }

    private static void brackets(GuiGraphics g, int x, int y, int radius, int color) {
        for (int dx = -1; dx <= 1; dx += 2) {
            for (int dy = -1; dy <= 1; dy += 2) {
                int px = x + dx * radius, py = y + dy * radius;
                g.fill(px + dx, py + dy, px - dx * 7, py - dy * 3, 0x990c1215);
                g.fill(px + dx, py + dy, px - dx * 3, py - dy * 7, 0x990c1215);
                g.fill(px, py, px - dx * 6, py - dy * 2, color);
                g.fill(px, py, px - dx * 2, py - dy * 6, color);
            }
        }
    }
}
