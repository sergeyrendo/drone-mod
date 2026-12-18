package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import dev.kvn.KvnMod;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderHighlightEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Set;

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
    private static final int BOOT_TICKS = 30;
    private static final Set<ResourceLocation> HIDDEN = Set.of(
            VanillaGuiOverlay.CROSSHAIR.id(), VanillaGuiOverlay.HOTBAR.id(),
            VanillaGuiOverlay.ITEM_NAME.id(), VanillaGuiOverlay.EXPERIENCE_BAR.id(),
            VanillaGuiOverlay.PLAYER_HEALTH.id(), VanillaGuiOverlay.ARMOR_LEVEL.id(),
            VanillaGuiOverlay.FOOD_LEVEL.id(), VanillaGuiOverlay.AIR_LEVEL.id(),
            VanillaGuiOverlay.MOUNT_HEALTH.id(), VanillaGuiOverlay.JUMP_BAR.id());

    private enum Mode { OFF, LIVE, NO_SIGNAL, VISIBLE_DARK, VISIBLE_LIGHT }

    private static Mode mode = Mode.OFF;
    private static boolean pressed;
    private static int ticks;

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "textures/gui/" + name + ".png");
    }

    private static boolean holdingRadio(LocalPlayer player) {
        return player != null && player.getMainHandItem().is(KvnMod.CONTROLLER.get());
    }

    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent event) {
        if (event.getItemStack().is(KvnMod.CONTROLLER.get())) {
            event.getToolTip().add(Component.translatable("hint.kvn.use").withStyle(ChatFormatting.GREEN));
            event.getToolTip().add(Component.translatable("hint.kvn.channel").withStyle(ChatFormatting.GRAY));
        } else if (event.getItemStack().is(KvnMod.DRONE_ITEM.get())) {
            event.getToolTip().add(Component.translatable("hint.kvn.pod").withStyle(ChatFormatting.GREEN));
        }
    }

    @SubscribeEvent
    public static void useRadio(InputEvent.InteractionKeyMappingTriggered event) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (!event.isUseItem() || !holdingRadio(player)) return;
        event.setSwingHand(false);
        event.setCanceled(true);
        if (event.getHand() != InteractionHand.MAIN_HAND || pressed) return;
        pressed = true;

        if (player.isShiftKeyDown()) {
            mode = switch (mode) {
                case OFF, LIVE -> Mode.NO_SIGNAL;
                case NO_SIGNAL -> Mode.VISIBLE_DARK;
                case VISIBLE_DARK -> Mode.VISIBLE_LIGHT;
                case VISIBLE_LIGHT -> Mode.LIVE;
            };
        } else {
            mode = mode == Mode.OFF ? Mode.LIVE : Mode.OFF;
        }
        ticks = 0;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (!mc.options.keyUse.isDown()) pressed = false;
        if (!holdingRadio(mc.player)) {
            mode = Mode.OFF;
            pressed = false;
        } else if (mode != Mode.OFF && !mc.isPaused()) {
            ticks++;
        }
    }

    @SubscribeEvent
    public static void hideVanilla(RenderGuiOverlayEvent.Pre event) {
        if (mode != Mode.OFF && HIDDEN.contains(event.getOverlay().id())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void hideHand(RenderHandEvent event) {
        if (mode != Mode.OFF) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void hideOutline(RenderHighlightEvent.Block event) {
        if (mode != Mode.OFF) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void draw(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mode == Mode.OFF || mc.options.hideGui || !holdingRadio(mc.player)) return;
        GuiGraphics g = event.getGuiGraphics();
        // Work in the source PNG's pixels. Keep the four edges and centre
        // anchored independently on screens wider or taller than the reference.
        float scale = Math.min((float) g.guiWidth() / WIDTH, (float) g.guiHeight() / HEIGHT);
        int w = Math.round(g.guiWidth() / scale);
        int h = Math.round(g.guiHeight() / scale);
        g.pose().pushPose();
        g.pose().scale(scale, scale, 1);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (mode == Mode.LIVE) {
            reticle(g, w / 2, h / 2);
            boolean booting = ticks < BOOT_TICKS;
            boolean fast = mc.player.getDeltaMovement().horizontalDistanceSqr() > 0.25;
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
                    telemetry(g, mc.player, w, h);
                    if (fast) caption(g, SPEED, w / 2, h / 2 + 98);
                }
                g.pose().popPose();
            }
        } else {
            g.fill(0, 0, w, h, mode == Mode.VISIBLE_LIGHT ? 0xCC788088 : 0xFF080A0C);
            RenderSystem.enableBlend();
            if (mode == Mode.VISIBLE_LIGHT) {
                g.blit(LIGHT, w / 2 - 138, h / 2 - 57, 276, 115, 0f, 0f, 552, 230, 552, 230);
            } else {
                boolean russian = mc.getLanguageManager().getSelected().startsWith("ru");
                caption(g, mode == Mode.VISIBLE_DARK ? VISIBLE : russian ? NO_RU : NO_EN, w / 2, h / 2);
            }
        }
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.disableBlend();
        g.pose().popPose();
    }

    private static void caption(GuiGraphics g, ResourceLocation texture, int x, int y) {
        g.blit(texture, x - 255, y - 85, 510, 170, 0f, 0f, 1500, 500, 1500, 500);
    }

    private static void reticle(GuiGraphics g, int x, int y) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().pushPose();
        g.pose().mulPose(Axis.ZP.rotationDegrees(45));
        g.fill(-89, -89, 89, 89, 0x2973777A);
        g.pose().popPose();
        g.fill(-3, -126, 3, 126, 0x77212223);
        g.fill(-26, -103, -24, 103, 0x77212223);
        g.fill(23, -103, 25, 103, 0x77212223);
        g.fill(-127, -2, 127, 2, 0x88212223);
        g.pose().popPose();
        RenderSystem.enableBlend();
    }

    private static void telemetry(GuiGraphics g, LocalPlayer player, int w, int h) {
        int right = w - WIDTH, bottom = h - HEIGHT;
        region(g, 0, 0, 0, 0, 135, 51);                                  // ACRO
        region(g, 535 + right / 2, 10, 535, 10, 285, 60);                 // voltage
        region(g, w / 2 - 31, h / 2 - 31, 608, 330, 63, 63);              // cross
        region(g, 0, 425 + bottom, 0, 425, 212, 165);                     // link
        region(g, 1025 + right, 390 + bottom, 1025, 390, 255, 154);       // current, throttle
        region(g, 1025 + right, 544 + bottom, 1025, 544, 130, 42);
        region(g, 0, 642 + bottom, 0, 642, 222, 44);                      // firmware
        region(g, 0, 686 + bottom, 0, 686, 780, 37);                       // status line
        region(g, 984 + right, 644 + bottom, 984, 644, 296, 66);          // serial number
        region(g, 551 + right / 2, 642 + bottom, 551, 642, 95, 44);

        int seconds = (ticks - BOOT_TICKS) / 20;
        number(g, 26, 57, twoDigits(seconds / 60) + ":" + twoDigits(seconds % 60));
        int end = number(g, 26, 101, decimal(player.getY()));
        region(g, end + 6, 96, 104, 96, 97, 36);                          // alt m
        number(g, 650 + right / 2, 656 + bottom, Integer.toString(Minecraft.getInstance().getFps()));
        number(g, 1162 + right, 549 + bottom, decimal(player.getXRot()));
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

