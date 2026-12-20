package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.kvn.Drone;
import dev.kvn.Chuyka;
import dev.kvn.ChuykaScan;
import dev.kvn.Drum;
import dev.kvn.Grenade;
import dev.kvn.FlightControl;
import dev.kvn.Handheld;
import dev.kvn.KvnMod;
import dev.kvn.VideoDevice;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderHighlightEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class FpvHud {
    private static final ResourceLocation FPV = texture("fpv");
    private static final ResourceLocation SPEED = texture("slow_down");
    private static final ResourceLocation NO_RU = texture("no_signal_ru");
    private static final ResourceLocation NO_EN = texture("no_signal_en");
    private static final ResourceLocation VISIBLE = texture("visible");
    private static final ResourceLocation LIGHT = texture("visible_light");
    private static final int WIDTH = 1280, HEIGHT = 723;
    private static final int HUD_FADE_TICKS = 14;

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "textures/gui/" + name + ".png");
    }

    private static ItemStack held() {
        var player = Minecraft.getInstance().player;
        return player == null ? ItemStack.EMPTY : VideoDevice.controls(player);
    }

    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent event) {
        var stack = event.getItemStack();
        if (stack.getItem() instanceof Chuyka) {
            var use = Minecraft.getInstance().options.keyUse.getTranslatedKeyMessage();
            event.getToolTip().add(Component.translatable("hint.kvn.chuyka", ChuykaScan.RANGE,
                    ChuykaScan.BAND_TICKS * ChuykaScan.BANDS / 20).withStyle(ChatFormatting.GREEN));
            event.getToolTip().add(Component.translatable("hint.kvn.chuyka.excluded").withStyle(ChatFormatting.GRAY));
            event.getToolTip().add(Component.translatable("hint.kvn.chuyka.mode", use,
                    Minecraft.getInstance().options.keyShift.getTranslatedKeyMessage()).withStyle(ChatFormatting.AQUA));
            event.getToolTip().add(Component.translatable("hint.kvn.chuyka.tune").withStyle(ChatFormatting.GRAY));
            return;
        }
        if (stack.is(KvnMod.CHIPA.get())) {
            var use = Minecraft.getInstance().options.keyUse.getTranslatedKeyMessage();
            event.getToolTip().add(Component.translatable("hint.kvn.chipa",
                    Minecraft.getInstance().options.keyAttack.getTranslatedKeyMessage(), use,
                    SkyRangerClient.RELOAD.getTranslatedKeyMessage()).withStyle(ChatFormatting.GREEN));
            event.getToolTip().add(Component.translatable(dev.kvn.Chipa.loaded(stack)
                    ? "kvn.chipa.loaded" : "hint.kvn.chipa_ammo").withStyle(ChatFormatting.GRAY));
        } else if (stack.is(KvnMod.IGLA.get())) {
            var keys = Minecraft.getInstance().options;
            event.getToolTip().add(Component.translatable("hint.kvn.igla", keys.keyUse.getTranslatedKeyMessage(),
                    keys.keyAttack.getTranslatedKeyMessage()).withStyle(ChatFormatting.GREEN));
            event.getToolTip().add(Component.translatable("hint.kvn.igla_ammo").withStyle(ChatFormatting.GRAY));
        } else if (stack.is(KvnMod.MONITOR.get()) || stack.is(KvnMod.VIDEO_CABLE.get())) {
            if (stack.is(KvnMod.MONITOR.get()))
                event.getToolTip().add(Component.translatable("hint.kvn.video.monitor").withStyle(ChatFormatting.GREEN));
            event.getToolTip().add(Component.translatable("hint.kvn.video.cable").withStyle(ChatFormatting.AQUA));
        } else if (stack.is(KvnMod.HORNET.get()) || stack.is(KvnMod.LAUNCHER.get()) || stack.is(KvnMod.LAPTOP.get())) {
            event.getToolTip().add(Component.translatable("hint.kvn.hornet.setup").withStyle(ChatFormatting.GREEN));
            if (stack.is(KvnMod.LAPTOP.get())) {
                event.getToolTip().add(Component.translatable("hint.kvn.video.place").withStyle(ChatFormatting.AQUA));
                event.getToolTip().add(Component.translatable("hint.kvn.video.launch").withStyle(ChatFormatting.GRAY));
                event.getToolTip().add(Component.translatable("hint.kvn.hornet.control").withStyle(ChatFormatting.GRAY));
                event.getToolTip().add(Component.translatable("hint.kvn.hornet.glide").withStyle(ChatFormatting.GRAY));
                event.getToolTip().add(Component.translatable("hint.kvn.hornet.optics",
                        DroneInput.THERMAL.getTranslatedKeyMessage()).withStyle(ChatFormatting.AQUA));
            } else {
                event.getToolTip().add(Component.translatable("hint.kvn.hornet.frame").withStyle(ChatFormatting.GRAY));
            }
        } else if (stack.is(KvnMod.RC_PRO.get())) {
            event.getToolTip().add(Component.translatable("hint.kvn.rc").withStyle(ChatFormatting.GREEN));
            event.getToolTip().add(Component.translatable("hint.kvn.move").withStyle(ChatFormatting.GRAY));
            event.getToolTip().add(Component.translatable("hint.kvn.thermal", DroneInput.THERMAL.getTranslatedKeyMessage()).withStyle(ChatFormatting.AQUA));
            event.getToolTip().add(Component.translatable("hint.kvn.drop").withStyle(ChatFormatting.GOLD));
        } else if (stack.is(KvnMod.MAVIC.get()) || stack.is(KvnMod.MAVIC_PROMO.get()) || Drum.type(stack) != 0) {
            if (Drum.type(stack) != 0) {
                var kind = Grenade.Kind.of(stack);
                event.getToolTip().add(Component.translatable("hint.kvn.charge", kind.grams).withStyle(ChatFormatting.GOLD));
                event.getToolTip().add(Component.translatable("hint." + stack.getDescriptionId()).withStyle(ChatFormatting.GRAY));
            }
            if (stack.is(KvnMod.MAVIC_PROMO.get())) {
                int count = Drum.count(Drum.itemLayout(stack));
                event.getToolTip().add(Component.translatable("kvn.mavic.load", count, Drum.SIZE).withStyle(ChatFormatting.GOLD));
            }
            event.getToolTip().add(Component.translatable("hint.kvn.mavic").withStyle(ChatFormatting.GREEN));
        } else if (event.getItemStack().is(KvnMod.CONTROLLER.get())) {
            event.getToolTip().add(Component.translatable("hint.kvn.use").withStyle(ChatFormatting.GREEN));
            event.getToolTip().add(Component.translatable("hint.kvn.fly").withStyle(ChatFormatting.GRAY));
            event.getToolTip().add(Component.translatable("hint.kvn.channel").withStyle(ChatFormatting.GRAY));
        } else if (event.getItemStack().is(KvnMod.FPV_GOGGLES.get())) {
            event.getToolTip().add(Component.translatable("hint.kvn.goggles").withStyle(ChatFormatting.GREEN));
            event.getToolTip().add(Component.translatable("hint.kvn.preview").withStyle(ChatFormatting.GRAY));
        } else if (event.getItemStack().is(KvnMod.DRONE_ITEM.get())) {
            event.getToolTip().add(Component.translatable("hint.kvn.pod").withStyle(ChatFormatting.GREEN));
        }
    }

    @SubscribeEvent
    public static void hideVanilla(RenderGuiOverlayEvent.Pre event) {
        var id = event.getOverlay().id();
        if (held().getItem() instanceof Chuyka && id.equals(VanillaGuiOverlay.CROSSHAIR.id())) event.setCanceled(true);
        if ((!Display.receiver(Minecraft.getInstance()).isEmpty() || Display.onRadio(held()) || ChuykaModel.raised())
                && !id.equals(VanillaGuiOverlay.CHAT_PANEL.id()))
            event.setCanceled(true);
    }

    @SubscribeEvent
    public static void hands(RenderHandEvent event) {
        if (!Display.receiver(Minecraft.getInstance()).isEmpty()) {
            event.setCanceled(true);
            return;
        }
        if (held().is(KvnMod.CHIPA.get())) {
            event.setCanceled(true);
            if (event.getHand() == InteractionHand.MAIN_HAND) ChipaModel.firstPerson(event);
            return;
        }
        if (held().is(KvnMod.IGLA.get())) {
            event.setCanceled(true);
            if (event.getHand() == InteractionHand.MAIN_HAND) IglaModel.firstPerson(event);
            return;
        }
        if (!Handheld.supported(held())) return;
        event.setCanceled(true);
        if (event.getHand() == InteractionHand.MAIN_HAND) Grip.firstPerson(event, held());
    }

    @SubscribeEvent
    public static void hideOutline(RenderHighlightEvent.Block event) {
        if (FlightControl.powered(held())) event.setCanceled(true);
    }

    static void draw(GuiGraphics g, Drone drone, int ticks, float partial, int screen, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        g.pose().pushPose();
        float scale = Math.min((float) width / WIDTH, (float) height / HEIGHT);
        int w = Math.round(width / scale), h = Math.round(height / scale);
        g.pose().scale(scale, scale, 1);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (screen == 0 && drone != null) {
            // The camera is live immediately. Fade in just the instruments as the radio rises.
            float opacity = Mth.clamp((ticks + partial) / HUD_FADE_TICKS, 0f, 1f);
            float pitch = Math.round(drone.noseAngle() * 10) / 10f;
            int color = crosshairColor(pitch);
            // Offset a dark copy for readability against the sky and snow.
            for (int pass = 0; pass < 2; pass++) {
                g.pose().pushPose();
                if (pass == 0) {
                    g.pose().translate(1.5, 1.5, 0);
                    RenderSystem.setShaderColor(0, 0, 0, 0.8f * opacity);
                } else {
                    RenderSystem.setShaderColor(1, 1, 1, opacity);
                }
                telemetry(g, drone, ticks, pitch, w, h);
                if (drone.power() >= 100) caption(g, SPEED, w / 2, h / 2 + 98);
                if (pass == 1) {
                    RenderSystem.setShaderColor((color >> 16) / 255f, (color >> 8 & 255) / 255f, (color & 255) / 255f, opacity);
                }
                region(g, w / 2 - 31, h / 2 - 31, 608, 330, 63, 63);
                g.pose().popPose();
            }
            if (Math.abs(drone.winding()) >= 360) {
                RenderSystem.setShaderColor(1, 1, 1, 1);
                g.pose().pushPose();
                g.pose().translate(w / 2f, h / 2f - 105, 0);
                g.pose().scale(2.5f, 2.5f, 1);
                Component warning = drone.tangled() ? Component.translatable("kvn.fiber.jam")
                        : Component.translatable("kvn.fiber.twist", Math.abs(drone.winding()) * 100 / Drone.JAM_DEGREES);
                g.drawCenteredString(mc.font, warning, 0, 0, drone.tangled() ? 0xffff483b : 0xffffc648);
                g.pose().popPose();
            }
        } else {
            g.fill(0, 0, w, h, screen == 3 ? 0xCC788088 : 0xFF080A0C);
            RenderSystem.enableBlend();
            if (screen == 3) {
                g.blit(LIGHT, w / 2 - 138, h / 2 - 57, 276, 115, 0f, 0f, 552, 230, 552, 230);
            } else {
                boolean russian = mc.getLanguageManager().getSelected().startsWith("ru");
                caption(g, screen == 2 ? VISIBLE : russian ? NO_RU : NO_EN, w / 2, h / 2);
            }
        }
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.disableBlend();
        g.pose().popPose();
    }

    private static void caption(GuiGraphics g, ResourceLocation texture, int x, int y) {
        g.blit(texture, x - 255, y - 85, 510, 170, 0f, 0f, 1500, 500, 1500, 500);
    }

    private static int crosshairColor(float pitch) {
        // Positive pitch is nose-down, in degrees.
        if (pitch >= 60) return 0xFF3535;
        if (pitch >= 30) return 0xFFDF21;
        if (pitch >= 10) return 0x36FF5E;
        return 0xFFFFFF;
    }

    private static void telemetry(GuiGraphics g, Drone drone, int ticks, float pitch, int w, int h) {
        int right = w - WIDTH, bottom = h - HEIGHT;
        region(g, 0, 0, 0, 0, 135, 51);                                  // ACRO
        region(g, 535 + right / 2, 10, 535, 10, 285, 60);                 // voltage
        region(g, 0, 425 + bottom, 0, 425, 212, 165);                     // link
        region(g, 1025 + right, 390 + bottom, 1025, 390, 255, 117);
        region(g, 1025 + right, 507 + bottom, 1025, 507, 96, 37);
        int percent = number(g, 1130 + right, 513 + bottom, Integer.toString(drone.power()));
        region(g, percent + 8, 507 + bottom, 1179, 507, 27, 37);
        region(g, 1025 + right, 544 + bottom, 1025, 544, 130, 42);
        region(g, 0, 642 + bottom, 0, 642, 222, 44);                      // firmware
        region(g, 0, 686 + bottom, 0, 686, 780, 37);                       // status line
        region(g, 984 + right, 644 + bottom, 984, 644, 296, 66);          // serial number
        region(g, 551 + right / 2, 642 + bottom, 551, 642, 95, 44);

        int seconds = Math.max(0, ticks) / 20;
        number(g, 26, 57, twoDigits(seconds / 60) + ":" + twoDigits(seconds % 60));
        int end = number(g, 26, 101, decimal(drone.getY()));
        region(g, end + 6, 96, 104, 96, 97, 36);                          // alt m
        number(g, 650 + right / 2, 656 + bottom, Integer.toString(Minecraft.getInstance().getFps()));
        number(g, 1162 + right, 549 + bottom, decimal(pitch));
    }

    private static String twoDigits(int n) {
        return n < 10 ? "0" + n : Integer.toString(n);
    }

    private static String decimal(double value) {
        long tenths = Math.round(value * 10);
        return (tenths < 0 ? "-" : "") + Math.abs(tenths) / 10 + "." + Math.abs(tenths) % 10;
    }

    private static void region(GuiGraphics g, int x, int y, int u, int v, int width, int height) {
        g.blit(FPV, x, y, (float) u, (float) v, width, height, WIDTH, HEIGHT);
    }

    // Glyph bounds inside fpv.png. The reference contains no 9, so turn the 6 upside down.
    private record Glyph(int u, int v, int width) {}
    private static final Glyph[] DIGITS = {
            new Glyph(1050, 475, 20), new Glyph(1089, 439, 20), new Glyph(26, 57, 20),
            new Glyph(1070, 404, 20), new Glyph(46, 57, 20), new Glyph(1050, 404, 20),
            new Glyph(141, 505, 20), new Glyph(46, 101, 20), new Glyph(1129, 439, 20)
    };
    private static final Glyph POINT = new Glyph(66, 101, 10);
    private static final Glyph COLON = new Glyph(66, 57, 10);
    private static final Glyph MINUS = new Glyph(113, 549, 21);

    private static int number(GuiGraphics g, int x, int y, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            Glyph glyph = switch (c) {
                case '.' -> POINT;
                case ':' -> COLON;
                case '-' -> MINUS;
                case '9' -> DIGITS[6];
                default -> DIGITS[c - '0'];
            };
            if (c == '9') {
                g.pose().pushPose();
                g.pose().translate(x + glyph.width, y + 23, 0);
                g.pose().scale(-1, -1, 1);
                region(g, 0, -2, glyph.u, glyph.v - 2, glyph.width, 27);
                g.pose().popPose();
            } else {
                region(g, x, y - 2, glyph.u, glyph.v - 2, glyph.width, 27);
            }
            x += glyph.width;
        }
        return x;
    }
}

