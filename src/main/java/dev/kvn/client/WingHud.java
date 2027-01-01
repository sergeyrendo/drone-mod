package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.kvn.Hornet;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static dev.kvn.client.HornetHud.H;
import static dev.kvn.client.HornetHud.W;

/** Lancet and Bulava laptop. Hit testing uses the same rectangles as the displayed video frame. */
final class WingHud {
    private static final int WHITE = 0xfff4f4f4, DARK = 0xaf131719;
    private static final int CX = W/2, CY = H/2, BOX = 20;
    private static final List<Integer> visible = new ArrayList<>();
    private static WingControls displayed;
    private static final InstrumentPanel STATUS = new InstrumentPanel("wing/status", 140, 48, 3);
    private static final InstrumentPanel SPEED = new InstrumentPanel("wing/speed", 120, 38, 3);
    private static int lastSpeed = -1;
    private static final InstrumentPanel POSITION = new InstrumentPanel("wing/position", 152, 82, 3);
    private static final InstrumentPanel MARK = new InstrumentPanel("wing/mark", 62, 62, 4);
    private static final InstrumentPanel HIGHLIGHT = new InstrumentPanel("wing/hover", 62, 62, 4);
    private static boolean lastHover;
    private static final Font FONT = new Font(Font.SANS_SERIF,Font.BOLD,12);
    private static WingControls.Mode lastMode;
    private static BlockPos lastPosition;
    private static String lastKey;
    private static boolean attackHovered;
    private static int mx, my;
    private static BlockPos preview;

    static boolean attackButton(WingControls controls) {
        return displayed == controls && attackHovered;
    }

    private static boolean onScreen(Point p) {
        return p != null && p.x >= 0 && p.x < W && p.y >= 0 && p.y < H;
    }

    private static void scan(Hornet craft) {
        visible.clear();
        for (var entity : Minecraft.getInstance().level.entitiesForRendering()) {
            if (!(entity instanceof SkyRanger sky) || sky.distanceToSqr(craft) > Hornet.LOCK_RANGE * Hornet.LOCK_RANGE) continue;
            var centre = Hornet.targetCenter(sky);
            if (onScreen(HornetHud.project(centre)) && craft.canMark(centre) && craft.canLock(sky)) visible.add(sky.getId());
        }
    }

    private static int contact(GuiGraphics gui, Hornet craft, float partial, int selected) {
        if (visible.isEmpty() || !craft.inObservationArc(HornetHud.cursorRay())) return -1;
        double nearest = Double.POSITIVE_INFINITY;
        int result = -1;
        Point closest = null;
        for (int id : visible) {
            if (!(craft.level().getEntity(id) instanceof SkyRanger sky) || !sky.isAlive()) continue;
            var p = HornetHud.project(Hornet.targetCenter(sky).add(sky.getPosition(partial).subtract(sky.position())));
            if (!onScreen(p) || Math.abs(mx-p.x)>BOX || Math.abs(my-p.y)>BOX) continue;
            double d = p.distanceSq(mx,my);
            if (d < nearest) {
                nearest = d;
                result = id;
                closest = p;
            }
        }
        if (closest != null && result != selected) corners(gui,closest.x,closest.y,BOX,0xffffdb69);
        return result;
    }

    static int draw(GuiGraphics gui, Hornet craft, boolean changed, int mouseX, int mouseY) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        var controls = DroneInput.wingControls(craft);
        boolean switching = displayed != controls;
        displayed = controls;
        mx = mouseX;
        my = mouseY;
        attackHovered = false;
        boolean cursor = controls != null && controls.cursor();
        var mode = controls == null ? WingControls.Mode.SEARCH : controls.mode();
        var mark = controls == null ? null : controls.marked();
        float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 focus = mark != null ? mark.focus(craft,partial) : controls == null ? craft.waypoint() : null;
        if (controls == null && focus != null) mode = WingControls.Mode.ATTACK;
        if (cursor && (changed || switching)) scan(craft);
        int vehicle = cursor ? contact(gui,craft,partial,mark == null ? -1 : mark.target()) : -1;
        if (focus != null) {
            Point p = HornetHud.project(focus);
            if (onScreen(p)) corners(gui,p.x,p.y,25,WHITE);
        }
        // X adds only the interactive marker over the fixed FPV instruments.
        if (craft.variant().fpvWing()) return vehicle;
        if (mode == WingControls.Mode.SEARCH || mode == WingControls.Mode.ATTACK) bars(gui);
        if (!cursor) cross(gui,CX,CY);
        if (mode == WingControls.Mode.ACQUIRE && (changed || switching || lastMode != mode)) {
            var aim = HornetHud.aim(craft,vehicle,false);
            preview = aim == null ? null : BlockPos.containing(aim.point());
        } else if (mode != WingControls.Mode.ACQUIRE) preview = null;
        if (focus != null || preview != null) {
            BlockPos pos = focus != null ? BlockPos.containing(focus) : preview;
            coordinates(gui, mark != null && mark.directionOnly() ? null : pos);
        }
        status(gui,mode);
        speed(gui,craft);
        double quality = 1 - craft.distanceTo(Minecraft.getInstance().player)/Hornet.RANGE;
        for (int i=0;i<4;i++) gui.fill(23+i*12, H-38-i*7,31+i*12,H-26,i<quality*4 ? 0xcaffffff : 0x59232323);
        return vehicle;
    }

    static int speedKmh(Hornet craft) {
        var t = craft.telemetry();
        double mps = t[29] > 0 ? Math.sqrt(t[0]*t[0]+t[1]*t[1]+t[2]*t[2])
                : craft.getDeltaMovement().length()*20;
        return craft.flightTicks() <= 0 ? 0 : (int)Math.round(mps*3.6);
    }

    private static void speed(GuiGraphics gui,Hornet craft) {
        int kmh = speedKmh(craft);
        gui.pose().pushPose();
        gui.pose().translate(W-148,H-124,0);
        SPEED.draw(gui,kmh!=lastSpeed,g -> {
            g.setColor(new Color(10,18,25,211));
            g.fillRoundRect(2,2,116,34,9,9);
            g.setColor(new Color(0xc9dde9));
            g.drawRoundRect(2,2,116,34,9,9);
            label(g,Integer.toString(kmh),37,18,23,Color.WHITE);
            label(g,"км/ч",88,20,14,new Color(0xc9dde9));
        });
        gui.pose().popPose();
        lastSpeed = kmh;
    }

    static void drawPointer(GuiGraphics gui,int vehicle) {
        if (displayed!=null && displayed.cursor()) HornetHud.pointer(gui,vehicle>=0 || attackHovered);
    }

    private static void bars(GuiGraphics g) {
        for (int i=0;i<2;i++) {
            int s = i==0 ? 2 : 0, c = i==0 ? 0xc3111111 : 0xccececec;
            g.fill(0,CY-s,CX-88,CY+1+s,c);
            g.fill(CX+88,CY-s,W,CY+1+s,c);
            g.fill(CX-s,CY-127,CX+s+1,CY-87,c);
            g.fill(CX-s,CY+87,CX+s+1,H-26,c);
        }
    }

    private static void cross(GuiGraphics g, int x, int y) {
        g.fill(x-8,y-1,x+9,y+2,DARK);
        g.fill(x-1,y-8,x+2,y+9,DARK);
        g.fill(x-7,y,x+8,y+1,WHITE);
        g.fill(x,y-7,x+1,y+8,WHITE);
    }

    private static void corners(GuiGraphics gui,int x,int y,int r,int color) {
        gui.pose().pushPose();
        gui.pose().translate(x-31,y-31,0);
        boolean lock=color==WHITE;
        (lock ? MARK : HIGHLIGHT).draw(gui,false,g -> {
            g.translate(31,31);
            var path=new java.awt.geom.Path2D.Float();
            for (int dx:new int[]{-1,1}) for (int dy:new int[]{-1,1}) {
                path.moveTo(dx*(r-11),dy*r);
                path.lineTo(dx*r,dy*r);
                path.lineTo(dx*r,dy*(r-11));
            }
            if (lock) {
                path.moveTo(0,-7);
                path.lineTo(7,0);
                path.lineTo(0,7);
                path.lineTo(-7,0);
                path.closePath();
            }
            for (int i=1;i>=0;i--) {
                g.setStroke(new java.awt.BasicStroke(i==1?3.1f:1.55f,1,1));
                g.setColor(new Color(i==1 ? 0x9905090c : color,true));
                g.draw(path);
            }
        });
        gui.pose().popPose();
    }

    private static void label(Graphics2D g, String s, int x, int y, int size, Color color) {
        g.setFont(FONT.deriveFont((float)size));
        var metrics = g.getFontMetrics();
        g.setColor(color);
        g.drawString(s,x-metrics.stringWidth(s)/2,y+(metrics.getAscent()-metrics.getDescent())/2);
    }

    private static void status(GuiGraphics gui, WingControls.Mode mode) {
        var binding = DroneInput.ATTACK;
        String key = binding.isDefault() ? "Z" : binding.getTranslatedKeyMessage().getString().toUpperCase(Locale.ROOT);
        boolean attack = mode == WingControls.Mode.ATTACK;
        boolean locked = mode == WingControls.Mode.LOCKED || attack;
        attackHovered = locked && Math.abs(mx-CX)<=39 && my>=84 && my<104;
        gui.pose().pushPose();
        gui.pose().translate(CX-70,58,0);
        STATUS.draw(gui,mode != lastMode || !key.equals(lastKey) || lastHover!=attackHovered,g -> {
            Color accent = new Color(switch(mode) {
                case SEARCH -> 0xc9dde9;
                case ACQUIRE -> 0xffd566;
                case LOCKED, ATTACK -> 0x7ae8a4;
                case LOST -> 0xff8068;
            });
            g.setColor(new Color(0xe4111921,true));
            g.fillRoundRect(3,1,134,22,7,7);
            g.setStroke(new java.awt.BasicStroke(.9f));
            g.setColor(accent);
            g.drawRoundRect(3,1,134,22,7,7);
            g.fillOval(12,9,6,6);
            label(g,locked ? "TARGET LOCKED" : mode.name(),75,12,12,Color.WHITE);
            if (locked) {
                g.setColor(new Color(attack ? 0xf4a92928 : 0xee111921,true));
                g.fillRoundRect(31,26,78,20,6,6);
                g.setColor(attackHovered ? new Color(0xffd566) : Color.WHITE);
                g.drawRoundRect(31,26,78,20,6,6);
                label(g,attack ? "Attack" : "Attack ("+key+")",70,36,11,g.getColor());
            }
        });
        lastHover=attackHovered;
        lastMode = mode;
        lastKey = key;
        gui.pose().popPose();
    }

    private static void coordinates(GuiGraphics gui, BlockPos pos) {
        gui.pose().pushPose();
        gui.pose().translate(CX-76,424,0);
        POSITION.draw(gui,!java.util.Objects.equals(pos,lastPosition),g -> {
            int[] values=pos==null ? null : new int[]{pos.getX(),pos.getY(),pos.getZ()};
            int width=90;
            if (values!=null) for (int value:values)
                width=Math.max(width,34+Integer.toString(value).length()*11);
            int left=76-width/2;
            g.setColor(new Color(0xe3101820,true));
            g.fillRoundRect(left,2,width,78,9,9);
            g.setStroke(new java.awt.BasicStroke(.9f));
            g.setColor(new Color(0xbbf1f7ff,true));
            g.drawRoundRect(left,2,width,78,9,9);
            for (int i=0;i<3;i++) {
                int y=15+26*i;
                if (i>0) {
                    g.setColor(new Color(0x50ffffff,true));
                    g.drawLine(left+7,y-13,left+width-7,y-13);
                }
                label(g,"XYZ".substring(i,i+1),left+14,y,12,new Color(0xb4c8d5));
                label(g,values==null ? "--" : Integer.toString(values[i]),87,y,16,Color.WHITE);
            }
        });
        lastPosition = pos;
        gui.pose().popPose();
    }
}
