package dev.kvn.client;

import dev.kvn.Hornet;
import dev.kvn.WingVariant;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;

/** Fieldbook overlay for the Geran onboard view and drag selection. */
final class GeranHud {
    private static final int X=HornetHud.W/2, Y=HornetHud.H/2;
    private static final InstrumentPanel CROSS=new InstrumentPanel("geran/cross",84,84,3);
    private static final InstrumentPanel DATA=new InstrumentPanel("geran/data",144,92,2);
    private static final Font FONT=new Font(Font.SANS_SERIF,Font.BOLD,17);
    private static int lastSpeed=-1, lastPower=-1;

    static void draw(GuiGraphics gui,Hornet craft,int x,int y) {
        if (craft.variant()==WingVariant.GERAN_4) jet(gui,craft);
        else GeranAcro.draw(gui,craft);
        selection(gui,craft,x,y);
    }

    private static void jet(GuiGraphics gui,Hornet craft) {
        gui.pose().pushPose();
        gui.pose().translate(X-42,Y-42,0);
        CROSS.draw(gui,false,g -> {
            g.translate(42,42);
            for (int i=0;i<4;i++) {
                g.setStroke(new BasicStroke(2.6f,BasicStroke.CAP_BUTT,BasicStroke.JOIN_MITER));
                g.setColor(new Color(0,0,0,132));
                g.drawLine(11,0,38,0);
                g.setStroke(new BasicStroke(1.2f,BasicStroke.CAP_BUTT,BasicStroke.JOIN_MITER));
                g.setColor(new Color(244,248,242,218));
                g.drawLine(11,0,38,0);
                g.rotate(Math.PI*.5);
            }
        });
        int speed=WingHud.speedKmh(craft), power=craft.power();
        gui.pose().translate(-30,152,0);
        DATA.draw(gui,speed!=lastSpeed || power!=lastPower,g -> {
            label(g,"SPEED: "+speed,14);
            label(g,"THR: "+power+"%",79);
        });
        lastSpeed=speed;
        lastPower=power;
        gui.pose().popPose();

    }

    private static void selection(GuiGraphics gui,Hornet craft,int x,int y) {
        WingControls control=DroneInput.wingControls(craft);
        if (control!=null && control.dragging()) {
            control.boxDisplayed();
            int x0=control.boxX(), y0=control.boxY();
            box(gui,Math.min(x0,x),Math.min(y0,y),Math.abs(x-x0),Math.abs(y-y0));
            return;
        }
        float partial=Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        var mark=control==null ? null : control.marked();
        var focus=mark!=null ? mark.focus(craft,partial) : craft.waypoint();
        var p=focus==null ? null : HornetHud.project(focus);
        if (p!=null) {
            int w=control==null ? 24 : control.boxWidth(), h=control==null ? 18 : control.boxHeight();
            box(gui,p.x-w/2,p.y-h/2,w,h);
        }
    }

    private static void label(Graphics2D g,String text,int y) {
        var shape=FONT.createGlyphVector(g.getFontRenderContext(),text).getOutline();
        var bounds=shape.getBounds2D();
        var old=g.getTransform();
        g.translate(Math.round(72-bounds.getCenterX()),Math.round(y-bounds.getCenterY()));
        g.setStroke(new BasicStroke(2.15f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0,0,0,211));
        g.draw(shape);
        g.setColor(Color.WHITE);
        g.fill(shape);
        g.setTransform(old);
    }

    private static void box(GuiGraphics gui,int x,int y,int width,int height) {
        if (width<2 || height<2) return;
        gui.renderOutline(x-1,y-1,width+2,height+2,0x8a07351a);
        gui.renderOutline(x,y,width,height,0xff48dc39);
    }
}
