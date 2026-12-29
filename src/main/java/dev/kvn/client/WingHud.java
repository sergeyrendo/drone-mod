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
    private static final InstrumentPanel STATUS = new InstrumentPanel("wing/status", 124, 42);
    private static final InstrumentPanel POSITION = new InstrumentPanel("wing/position", 140, 84);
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
        if (mode == WingControls.Mode.SEARCH || mode == WingControls.Mode.ATTACK) bars(gui);
        if (!cursor) cross(gui,CX,CY);
        if (focus != null) {
            Point p = HornetHud.project(focus);
            if (onScreen(p)) {
                corners(gui,p.x,p.y,25,WHITE);
                diamond(gui,p.x,p.y);
            }
        }
        if (mode == WingControls.Mode.ACQUIRE && (changed || switching || lastMode != mode)) {
            var aim = HornetHud.aim(craft,vehicle,false);
            preview = aim == null ? null : BlockPos.containing(aim.point());
        } else if (mode != WingControls.Mode.ACQUIRE) preview = null;
        if (focus != null || preview != null) {
            BlockPos pos = focus != null ? BlockPos.containing(focus) : preview;
            coordinates(gui, mark != null && mark.directionOnly() ? null : pos);
        }
        status(gui,mode);
        if (cursor) HornetHud.pointer(gui,mx,my,vehicle>=0 || attackHovered);
        double quality = 1 - craft.distanceTo(Minecraft.getInstance().player)/Hornet.RANGE;
        for (int i=0;i<4;i++) gui.fill(23+i*12, H-38-i*7,31+i*12,H-26,i<quality*4 ? 0xcaffffff : 0x59232323);
        return vehicle;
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

    private static void corners(GuiGraphics g, int x, int y, int r, int color) {
        for (int dx=-1;dx<=1;dx+=2) for (int dy=-1;dy<=1;dy+=2) {
            int a=x+dx*r,b=y+dy*r;
            g.fill(a+dx,b-1,a-dx*12,b+3,DARK);
            g.fill(a-1,b+dy,a+3,b-dy*12,DARK);
            g.fill(a+dx,b,a-dx*11,b+2,color);
            g.fill(a,b+dy,a+2,b-dy*11,color);
        }
    }

    private static void diamond(GuiGraphics g, int x, int y) {
        for (int dx=-1;dx<=1;dx+=2) for (int dy=-1;dy<=1;dy+=2) {
            for (int i=3;i<=7;i++) {
                int a=x+dx*i, b=y+dy*(10-i);
                g.fill(a,b+1,a+2,b+3,DARK);
                g.fill(a,b,a+2,b+2,WHITE);
            }
        }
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
        attackHovered = locked && Math.abs(mx-CX)<=34 && my>=84 && my<100;
        gui.pose().pushPose();
        gui.pose().translate(CX-62,60,0);
        STATUS.draw(gui,mode != lastMode || !key.equals(lastKey),g -> {
            int background = switch(mode) {
                case SEARCH -> 0xd5a7aaab;
                case ACQUIRE -> 0xeff6d933;
                case LOCKED, ATTACK -> 0xdf63b569;
                case LOST -> 0xe4db5043;
            };
            g.setColor(new Color(background,true));
            g.fillRoundRect(5,1,114,20,4,4);
            g.setColor(new Color(0x852c322f,true));
            g.drawRoundRect(5,1,114,20,4,4);
            label(g,locked ? "TARGET LOCKED" : mode.name(),62,11,12,Color.BLACK);
            if (locked) {
                g.setColor(new Color(attack ? 0xcc932628 : DARK,true));
                g.fillRoundRect(28,24,68,16,4,4);
                g.setColor(new Color(0xb0ffffff,true));
                g.drawRoundRect(28,24,68,16,4,4);
                label(g,attack ? "Attack" : "Attack ("+key+")",62,32,11,Color.WHITE);
            }
        });
        lastMode = mode;
        lastKey = key;
        gui.pose().popPose();
    }

    private static void coordinates(GuiGraphics gui, BlockPos pos) {
        gui.pose().pushPose();
        gui.pose().translate(CX-70,424,0);
        POSITION.draw(gui,!java.util.Objects.equals(pos,lastPosition),g -> {
            coordinate(g,2,"X",pos == null ? null : pos.getX(),30);
            coordinate(g,33,"Y",pos == null ? null : pos.getY(),24);
            coordinate(g,58,"Z",pos == null ? null : pos.getZ(),24);
        });
        lastPosition = pos;
        gui.pose().popPose();
    }

    private static void coordinate(Graphics2D g,int y,String axis,Integer value,int h) {
        String digits = value == null ? "--" : value.toString();
        int w = Math.max(h==30?86:76,30+digits.length()*12);
        g.setColor(new Color(0xbd0c1214,true));
        g.fillRoundRect(70-w/2,y,w,h,5,5);
        g.setColor(new Color(0xdfffffff,true));
        g.drawRoundRect(70-w/2,y,w,h,5,5);
        label(g,axis,82-w/2,y+h/2,13,new Color(0xc0cecf));
        label(g,digits,78,y+h/2,h==30 ? 18 : 16,Color.WHITE);
    }
}
