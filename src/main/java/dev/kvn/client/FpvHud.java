package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.kvn.Drone;
import dev.kvn.FlightControl;
import dev.kvn.Handheld;
import dev.kvn.KvnMod;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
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
    private static final ResourceLocation BOOT = texture("boot");
    private static final ResourceLocation SPEED = texture("slow_down");
    private static final ResourceLocation NO_RU = texture("no_signal_ru");
    private static final ResourceLocation NO_EN = texture("no_signal_en");
    private static final ResourceLocation VISIBLE = texture("visible");
    private static final ResourceLocation LIGHT = texture("visible_light");
    private static final int WIDTH = 1280, HEIGHT = 723;
    static final int BOOT_TICKS = 30;

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "textures/gui/" + name + ".png");
    }

    private static ItemStack held() {
        var player = Minecraft.getInstance().player;
        return player == null ? ItemStack.EMPTY : player.getMainHandItem();
    }

    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent event) {
        if (event.getItemStack().is(KvnMod.CONTROLLER.get())) {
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
        if (!Display.receiver(Minecraft.getInstance()).isEmpty() && !id.equals(VanillaGuiOverlay.CHAT_PANEL.id()))
            event.setCanceled(true);
    }

    @SubscribeEvent
    public static void hands(RenderHandEvent event) {
        if (!Display.receiver(Minecraft.getInstance()).isEmpty()) {
            event.setCanceled(true);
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

    static void draw(GuiGraphics g, Drone drone, int ticks, int screen) {
        Minecraft mc = Minecraft.getInstance();
        g.pose().pushPose();
        float scale = Math.min((float) g.guiWidth() / WIDTH, (float) g.guiHeight() / HEIGHT);
        int w = Math.round(g.guiWidth() / scale), h = Math.round(g.guiHeight() / scale);
        g.pose().scale(scale, scale, 1);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (ticks < BOOT_TICKS || (screen == 0 && drone != null)) {
            boolean booting = ticks < BOOT_TICKS;
            boolean fast = drone != null && drone.atCrashSpeed();
            // Offset a dark copy for readability against the sky and snow.
            for (int pass = 0; pass < 2; pass++) {
                g.pose().pushPose();
                if (pass == 0) {
                    g.pose().translate(1.5, 1.5, 0);
                    RenderSystem.setShaderColor(0, 0, 0, 0.8f);
                } else {
                    RenderSystem.setShaderColor(1, 1, 1, 1);
                }
                if (booting) {
                    g.blit(BOOT, (w - WIDTH) / 2, (h - HEIGHT) / 2, 0f, 0f, WIDTH, HEIGHT, WIDTH, HEIGHT);
                } else {
                    telemetry(g, drone, ticks, w, h);
                    if (fast) caption(g, SPEED, w / 2, h / 2 + 98);
                }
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

    private static void telemetry(GuiGraphics g, Drone drone, int ticks, int w, int h) {
        int right = w - WIDTH, bottom = h - HEIGHT;
        region(g, 0, 0, 0, 0, 135, 51);                                  // ACRO
        region(g, 535 + right / 2, 10, 535, 10, 285, 60);                 // voltage
        region(g, w / 2 - 31, h / 2 - 31, 608, 330, 63, 63);              // cross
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

        int seconds = (ticks - BOOT_TICKS) / 20;
        number(g, 26, 57, twoDigits(seconds / 60) + ":" + twoDigits(seconds % 60));
        int end = number(g, 26, 101, decimal(drone.getY()));
        region(g, end + 6, 96, 104, 96, 97, 36);                          // alt m
        number(g, 650 + right / 2, 656 + bottom, Integer.toString(Minecraft.getInstance().getFps()));
        number(g, 1162 + right, 549 + bottom, decimal(drone.noseAngle()));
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

