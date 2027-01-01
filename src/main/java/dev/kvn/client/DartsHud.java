package dev.kvn.client;

import dev.kvn.Hornet;
import dev.kvn.KvnMod;
import dev.kvn.WingVariant;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.Locale;

/** The 4:3 camera image is a centre crop of the Fieldbook feed. One upload per telemetry tick. */
final class DartsHud {
    private static final int H = HornetHud.H, W = H * 4 / 3, SIDE = (HornetHud.W - W) / 2;
    private static final InstrumentPanel PANEL = new InstrumentPanel("darts", W, H);
    private static int lastId = -1;
    private static long lastTick = -1;
    static final float CURSOR_LIMIT = (W - 36f) / HornetHud.W;
    private static final ResourceLocation AIR = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "textures/gui/molniya_osd.png");

    static void draw(GuiGraphics gui, Hornet craft) {
        gui.fill(0, 0, SIDE, H, 0xff030305);
        gui.fill(SIDE + W, 0, HornetHud.W, H, 0xff030305);
        gui.pose().pushPose();
        gui.pose().translate(SIDE, 0, 0);
        long tick = craft.level().getGameTime();
        boolean refresh = lastTick != tick || lastId != craft.getId();
        PANEL.draw(gui, refresh, g -> paint(g, craft));
        lastId = craft.getId();
        lastTick = tick;
        if (craft.variant() == WingVariant.MOLNIYA_1_LITE) {
            // Use only the source artwork. All readings and compass marks are live.
            gui.pose().scale(W/2008f, H/1535f, 1);
            // Space for three live digits instead of the reference's empty dash.
            gui.blit(AIR, 1495, 134, 1574f, 134f, 63, 42, 2008, 1535);
            gui.blit(AIR, 1780, 121, 1708f, 121f, 56, 76, 2008, 1535);
            sprite(gui, 1385, 236, 62, 36);
            sprite(gui, 1453, 312, 57, 61);
            sprite(gui, 149, 1348, 155, 56);
            sprite(gui, 1510, 1242, 60, 84);
            sprite(gui, 1510, 1341, 60, 39);
            gui.blit(AIR, 951, 731, 951f, 768f, 106, 74, 2008, 1535);
        }
        gui.pose().popPose();
    }

    private static void sprite(GuiGraphics gui, int x, int y, int width, int height) {
        gui.blit(AIR, x, y, (float)x, (float)y, width, height, 2008, 1535);
    }

    private static void paint(Graphics2D g, Hornet craft) {
        Vec3 pilot = Minecraft.getInstance().player.position();
        var t = craft.telemetry();
        boolean feed = t[29] > 0;
        double distance = craft.position().distanceTo(pilot);
        long alt = Math.round(craft.getY() - pilot.y);
        double speed = feed ? Math.sqrt(t[0]*t[0] + t[1]*t[1] + t[2]*t[2])
                : craft.getDeltaMovement().length() * 20;
        String kmh = Long.toString(craft.flightTicks() <= 0 ? 0 : Math.round(speed * 3.6));
        long seconds = Math.max(0, craft.flightTicks()) / 20;
        String timer = fmt("%02d:%02d", seconds/60, seconds%60);
        int quality = (int)Math.round(100 * Math.clamp(1 - distance/Hornet.RANGE, 0, 1));
        // Both native presets have a 355 Wh pack. Show the engine's voltage
        // factor on a six-cell display, without feeding it back into physics.
        double charge = feed ? Math.clamp(t[27], 0, 1) : 1;
        double cell = 4.2 * (1 - .16 * Math.pow(1-charge, 3));
        String one = fmt("%.2fV", cell), pack = fmt("%.1fV", cell * 6);
        if (craft.variant() != WingVariant.MOLNIYA_1_LITE) {
            text(g, 14, 21, "-" + (63 + (100-quality)/2), 3);
            text(g, 42, 53, "3:" + quality, 3);
            text(g, 42, 85, Math.round(charge * 100) + "%", 3);
            centre(g, W/2, 94, craft.power() + "%", 2);
            icon(g, SPEED, 44, 263);
            text(g, 78, 263, kmh, 3);
            text(g, 42, 301, "ALT", 2);
            text(g, 88, 301, alt + "M", 3);
            int x = W - 194;
            text(g, x, 242, "FT " + timer, 2);
            long used = Math.round((1-charge)*355000 / 22.2);
            text(g, x, 272, "USED " + used + "MAH", 2);
            text(g, x, 302, fmt("DIST %.2fKM", distance / 1000), 2);
            text(g, 34, H-71, pack, 3);
            battery(g, 18, H-31, charge);
            text(g, 44, H-31, one, 3);
            centre(g, W/2, H-121, "ALIGN", 2);
            String name = Minecraft.getInstance().player.getGameProfile().getName().toUpperCase(Locale.ROOT);
            centre(g, W/2, H-80, name, 2);
            icon(g, CROSS, W/2-CROSS.getWidth()/2, H/2);
            return;
        }
        var forward = craft.orientation(1).transformPositiveZ(new Vector3f());
        compass(g, Math.toDegrees(Math.atan2(forward.x, -forward.z)));
        text(g, 618 - length(kmh,3)/2, 57, kmh, 3);
        text(g, 545, 92, alt + "M", 3);
        text(g, 567, 125, timer, 3);
        battery(g, 328, 466, charge);
        text(g, 355, 466, one, 3);
        battery(g, 328, 502, charge);
        text(g, 355, 502, pack, 3);
        String home = distance < 1000 ? Math.round(distance) + "M" : fmt("%.2fKM", distance/1000);
        text(g, 588, 466, home, 2);
        for (int i = 0; i < 5; i++) {
            int height = 3+i*3;
            if (quality > 20*i) bar(g, 559 + i*5, 516-height, 3, height);
        }
        text(g, 590, 502, "3:" + quality, 3);
    }

    private static void compass(Graphics2D g, double heading) {
        // Twelve divisions per quadrant. Keep the strip continuous through north.
        double mark = heading / 7.5;
        int first = (int)Math.ceil(mark - 12.5);
        for (int i = first; i <= mark + 12.5; i++) {
            int x = W/2 + (int)Math.round((i - mark) * 7.75);
            bar(g, x-1, 143, 2, i%4 == 0 ? 9 : i%2 == 0 ? 6 : 3);
            if (i%12 == 0) centre(g, x, 160, String.valueOf("NESW".charAt(Math.floorMod(i/12,4))), 2);
        }
        bar(g, W/2-4, 137, 8, 2);
        bar(g, W/2-2, 139, 4, 2);
    }

    private static void battery(Graphics2D g, int x, int y, double charge) {
        bar(g, x+5, y-15, 8, 3);
        bar(g, x, y-12, 18, 26);
        g.setColor(Color.BLACK);
        g.fillRect(x+2, y-10, 14, 22);
        int fill = (int)Math.round(charge*18);
        g.setColor(Color.WHITE);
        g.fillRect(x+4, y+10-fill, 10, fill);
    }

    private static void bar(Graphics2D g, int x, int y, int w, int h) {
        g.setColor(Color.BLACK);
        g.fillRect(x-1, y-1, w+2, h+2);
        g.setColor(Color.WHITE);
        g.fillRect(x, y, w, h);
    }

    private static String fmt(String format, Object... args) { return String.format(Locale.ROOT, format, args); }

    private static int length(String s, int size) { return (s.length()*7 - 2)*size; }
    private static void centre(Graphics2D g, int x, int y, String s, int size) {
        text(g, x-length(s,size)/2, y, s, size);
    }

    // Bitmap glyphs share an opaque edge, including inside the counters of digits.
    private static void text(Graphics2D g, int x, int y, String s, int size) {
        for (int i=0; i<s.length(); i++,x+=7*size) {
            int index = CHARS.indexOf(s.charAt(i));
            if (index >= 0) icon(g, FONT[size-2][index], x-1, y);
        }
    }

    private static void icon(Graphics2D g, BufferedImage icon, int x, int y) {
        g.drawImage(icon, x, y-icon.getHeight()/2, null);
    }

    private static BufferedImage bitmap(int size, int width, int... rows) {
        var image = new BufferedImage(width*size+2, rows.length*size+2, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        for (int border=1; border>=0; border--) {
            g.setColor(border == 1 ? Color.BLACK : Color.WHITE);
            for (int y=0; y<rows.length; y++) for (int x=0; x<width; x++)
                if ((rows[y] & (1 << (width-1-x))) != 0)
                    g.fillRect(1+x*size-border, 1+y*size-border, size+2*border, size+2*border);
        }
        g.dispose();
        return image;
    }

    private static final BufferedImage CROSS = bitmap(1, 21,
            0x4040,0x4040,0x4040,0x4040,0x4040,0x4040,0x1fc07f,0,0,0x400,0x1f00,0x400,0,0,0x1fc07f,0x4040,0x4040,0x4040,0x4040,0x4040);
    private static final BufferedImage SPEED = bitmap(2, 8,
            0x08,0x1c,0x32,0x60,0x46,0x39,0x61,0x06,0x4c,0x38,0x10);
    private static final String CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ.:%-_";
    private static final BufferedImage[][] FONT = new BufferedImage[2][CHARS.length()];
    static {
        int[][] rows = {
                {14,17,17,17,17,17,14},{4,12,4,4,4,4,14},{30,1,1,14,16,16,31},{30,1,1,14,1,1,30},
                {2,6,10,18,31,2,2},{31,16,16,30,1,1,30},{14,16,16,30,17,17,14},{31,1,2,4,8,8,8},
                {14,17,17,14,17,17,14},{14,17,17,15,1,1,14},
                {14,17,17,31,17,17,17},{30,17,17,30,17,17,30},{15,16,16,16,16,16,15},{30,17,17,17,17,17,30},
                {31,16,16,30,16,16,31},{31,16,16,30,16,16,16},{15,16,16,23,17,17,15},{17,17,17,31,17,17,17},
                {14,4,4,4,4,4,14},{7,2,2,2,2,18,12},{17,18,20,24,20,18,17},{16,16,16,16,16,16,31},
                {17,27,21,21,17,17,17},{17,25,25,21,19,19,17},{14,17,17,17,17,17,14},{30,17,17,30,16,16,16},
                {14,17,17,17,21,18,13},{30,17,17,30,20,18,17},{15,16,16,14,1,1,30},{31,4,4,4,4,4,4},
                {17,17,17,17,17,17,14},{17,17,17,17,17,10,4},{17,17,17,21,21,21,10},{17,17,10,4,10,17,17},
                {17,17,10,4,4,4,4},{31,1,2,4,8,16,31},{0,0,0,0,0,4,4},{0,4,4,0,4,4,0},
                {17,2,2,4,8,8,17},{0,0,0,31,0,0,0},{0,0,0,0,0,0,31}
        };
        for (int i=0; i<rows.length; i++) for (int s=2; s<=3; s++) FONT[s-2][i] = bitmap(s,5,rows[i]);
    }
}
