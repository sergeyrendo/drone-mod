package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.Hornet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.util.Locale;

/** Optional diagnostic overlay shared by goggles, radio screens and the laptop. */
final class FlightHud {
    private static final String[] ROWS = new String[13];
    private static int entity = -1, tick = -1, width;

    private FlightHud() {}

    static String mode(int index) {
        return switch (index) {
            case 0 -> "ACRO";
            case 1 -> "ANGLE";
            case 3 -> "ALT HOLD";
            case 4 -> "POS HOLD";
            case 5 -> "SPORT";
            default -> "–";
        };
    }

    static String mode(Drone craft) {
        if (craft instanceof Hornet) return "FIXED WING";
        var data = craft.telemetry();
        return mode(data[29] > 0 ? (int) data[30] : craft.defaultFlightMode());
    }

    static int battery(Drone drone) {
        var data = drone.telemetry();
        return data[29] > 0 ? (int) Math.round(100 * Math.clamp(data[27], 0, 1)) : -1;
    }

    private static String format(String pattern, Object... args) {
        return String.format(Locale.ROOT, pattern, args);
    }

    private static boolean jet(Drone craft) { return craft instanceof Hornet wing && wing.variant().jet(); }

    private static void update(Drone craft, boolean analog) {
        var t = craft.telemetry();
        double speed = Math.sqrt(t[0] * t[0] + t[1] * t[1] + t[2] * t[2]);
        ROWS[0] = format("%s    %s    %.0f Hz    %.1f µs/tick", mode(craft), analog ? "USB" : "KB", t[29], t[26]);
        ROWS[1] = format("%.2f m/s    %.1f km/h    %d%%    %.0f W", speed, speed * 3.6, battery(craft), t[28]);
        ROWS[2] = format("Y  %.1f m    VS  %+.2f m/s", craft.getY(), t[1]);
        ROWS[3] = format("P %+.1f°    R %+.1f°    Y %+.1f°", t[9], t[11], t[10]);
        ROWS[4] = format("ω xyz   %+.2f  %+.2f  %+.2f rad/s", t[6], t[7], t[8]);
        ROWS[5] = format("a xyz   %+.2f  %+.2f  %+.2f m/s²", t[3], t[4], t[5]);
        ROWS[6] = format("F xyz   %+.2f  %+.2f  %+.2f N", t[20], t[21], t[22]);
        ROWS[7] = format("Wind    %+.2f  %+.2f  %+.2f m/s", t[23], t[24], t[25]);
        ROWS[8] = "Motor       RPM         N";
        for (int i = 0; i < (craft instanceof Hornet ? 1 : 4); i++)
            ROWS[9 + i] = format("M%d          %.0f        %.2f", i + 1, t[12 + i], t[16 + i]);
        if (jet(craft)) ROWS[10] = format("Fuel %.0f%%    Flame %.0f%%", ((Hornet)craft).jetFuel() * 100, ((Hornet)craft).jetFlame() * 100);
        entity = craft.getId();
        tick = craft.tickCount;
    }

    static void draw(GuiGraphics gui, Drone craft, boolean analog) {
        if (craft.telemetry()[29] <= 0) return;
        var font = Minecraft.getInstance().font;
        int rows = jet(craft) ? 11 : craft instanceof Hornet ? 10 : ROWS.length;
        if (entity != craft.getId() || tick != craft.tickCount) {
            update(craft, analog);
            width = 0;
            for (int i = 0; i < rows; i++) width = Math.max(width, font.width(ROWS[i]) + 12);
        }
        int height = rows * 11 + 9;
        float scale = Math.min(1, Math.min(gui.guiWidth() * 0.46f / width, gui.guiHeight() * 0.8f / height));
        gui.pose().pushPose();
        gui.pose().translate(4, 4, 300);
        gui.pose().scale(scale, scale, 1);
        gui.fill(0, 0, width, height, 0xd00a1118);
        gui.fill(0, 0, 2, height, 0xff63e8c1);
        for (int i = 0; i < rows; i++) {
            int color = i == 0 || i == 8 ? 0xff63e8c1 : i == 1 && battery(craft) < 15 ? 0xffffb053 : 0xffeff6ff;
            gui.drawString(font, ROWS[i], 7, 5 + 11 * i, color, false);
        }
        gui.pose().popPose();
    }
}
