package dev.kvn.client;

import com.mojang.math.Axis;
import dev.kvn.KvnMod;
import dev.kvn.Swift;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/** Swift's analog OSD. Only the instrument regions of the reference are displayed. */
final class SwiftHud {
    private static final ResourceLocation PANEL = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "textures/gui/swift.png");
    private static final ResourceLocation DIGITS = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "textures/gui/swift_digits.png");
    private static final int WIDTH = 2048, HEIGHT = 1536, SPACING = 65;
    private static final String GLYPHS = "0123456789-:.";

    private SwiftHud() {}

    static void draw(GuiGraphics g, Swift drone, int ticks, float partial, int width, int height) {
        float scale = Math.min(width / (float) WIDTH, height / (float) HEIGHT);
        int w = Math.round(width / scale), h = Math.round(height / scale);
        // Keep the side groups near the edges on the wide TX12 LCD and in the goggles.
        int left = Math.round((w - WIDTH) * 0.066f), right = Math.round((w - WIDTH) * 0.955f);
        int bottom = h - HEIGHT, middle = bottom / 2;
        g.pose().pushPose();
        g.pose().scale(scale, scale, 1);

        horizon(g, FpvAttitude.horizon(drone.orientation(partial)), w / 2, h / 2);
        // The sight stays fixed above the moving horizon.
        sprite(g, w/2 - 68, h/2 - 50, 948, 720, 136, 100);
        String mode = FlightHud.mode(drone);
        if (mode.equals("ACRO")) sprite(g, left + 130, 185, 130, 185, 268, 68);
        else label(g, left + 130, 185, mode);
        sprite(g, left + 138, middle + 765, 138, 765, 55, 90);
        number(g, left + 366, middle + 811, Integer.toString(drone.power()));
        sprite(g, left + 130, bottom + 1086, 130, 1086, 74, 44); // ALT
        text(g, left + 235, bottom + 1104, Integer.toString((int)Math.round(drone.getPosition(partial).y)));
        sprite(g, left + 132, bottom + 1165, 132, 1165, 78, 76);
        int seconds = Math.max(0, ticks) / 20;
        text(g, left + 235, bottom + 1203, pair(seconds / 60) + ":" + pair(seconds % 60));

        // Radio values are display estimates. They do not impose a new range limit.
        int loss = Mth.clamp(Math.round(drone.distanceTo(Minecraft.getInstance().player) / 24f), 0, 99);
        int quality = 100 - loss;
        int bars = (quality + 19) / 20;
        text(g, left + 235, 315, Integer.toString(-31 - loss));
        sprite(g, right + 1560, 78, 1560, 78, 70, 47); // LQ
        sprite(g, right + 1564, 125, 1564, 125, 10 + 11 * bars, 43);
        text(g, right + 1664, 122, "1:" + quality);
        sprite(g, right + 1563, 291, 1563, 291, 10 + 11 * bars, 54);
        number(g, right + 1794, 319, quality > 80 ? "25" : quality > 50 ? "100" : "250");
        sprite(g, right + 1822, 286, 1822, 286, 149, 66); // mW

        int charge = FlightHud.battery(drone);
        if (charge >= 0) {
            label(g, right + 1650, bottom + 1070, Math.round(drone.telemetry()[28]) + " W");
            label(g, right + 1650, bottom + 1170, charge + "%");
            battery(g, right + 1564, bottom + 1150, charge / 100f);
        }
        g.pose().popPose();
    }

    private static void label(GuiGraphics g, int x, int y, String value) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(7, 7, 1);
        g.drawString(Minecraft.getInstance().font, value, 0, 0, 0xffffffff);
        g.pose().popPose();
    }

    private static void battery(GuiGraphics g, int x, int y, float remaining) {
        int fill = Math.round(76 * remaining);
        sprite(g, x, y, 1564, 1150, 68, 23);
        if (fill < 76) g.blit(PANEL, x, y + 23, 68, 76 - fill, 1564, 1175, 68, 30, WIDTH, HEIGHT);
        g.blit(PANEL, x, y + 99 - fill, 68, fill + 3, 1564, 1214, 68, 37, WIDTH, HEIGHT);
    }

    private static void horizon(GuiGraphics g, FpvAttitude.Horizon line, int cx, int cy) {
        g.pose().pushPose();
        g.pose().translate(cx, cy, 0);
        g.pose().mulPose(Axis.ZP.rotation(line.rotation()));
        // Move perpendicular to the banked line. Both ends fit even at ±90° pitch.
        g.pose().translate(0, 480 * line.offset(), 0);
        for (int i = 0; i < 6; i++) {
            int x = 92 + i * 66;
            dash(g, x);
            dash(g, -x - 48);
        }
        g.pose().popPose();
    }

    private static void dash(GuiGraphics g, int x) {
        g.fill(x, -7, x + 48, 7, 0xff080808);
        g.fill(x + 3, -4, x + 45, 4, 0xffffffff);
    }

    private static void sprite(GuiGraphics g, int x, int y, int u, int v, int width, int height) {
        g.blit(PANEL, x, y, (float)u, (float)v, width, height, WIDTH, HEIGHT);
    }

    private static String pair(int value) {
        return value < 10 ? "0" + value : Integer.toString(value);
    }

    private static void number(GuiGraphics g, int right, int y, String value) {
        text(g, right - (value.length() - 1) * SPACING, y, value);
    }

    private static void text(GuiGraphics g, int x, int y, String value) {
        for (int i = 0; i < value.length(); i++) {
            int u = GLYPHS.indexOf(value.charAt(i)) * 10;
            g.blit(DIGITS, x - 27, y - 33, 55, 66, u, 0, 10, 12, 130, 12);
            x += SPACING;
        }
    }
}
