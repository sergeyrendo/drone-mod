package dev.kvn.client;

import com.mojang.math.Axis;
import dev.kvn.Hornet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;

/** Both propeller liveries use the same fixed Acro display. */
final class GeranAcro {
    private static final int X=HornetHud.W/2, Y=HornetHud.H/2;
    private static final InstrumentPanel HORIZON=new InstrumentPanel("geran/horizon",536,8,3);
    private static final InstrumentPanel MODE=new InstrumentPanel("geran/mode",74,28,2);
    private static final InstrumentPanel DATA=new InstrumentPanel("geran/telemetry",154,73,2);
    private static final Font FONT=new Font(Font.SANS_SERIF,Font.BOLD,14);
    private static final Color GREEN=new Color(68,255,49);
    private static int lastAlt, lastSpeed, lastPower;

    static void draw(GuiGraphics gui,Hornet craft) {
        var mc=Minecraft.getInstance();
        float partial=mc.getTimer().getGameTimeDeltaPartialTick(false);
        var horizon=FpvAttitude.horizon(craft.orientation(partial));
        var pose=gui.pose();
        pose.pushPose();
        pose.translate(X,Y,0);
        pose.mulPose(Axis.ZP.rotation(horizon.rotation()));
        pose.translate(-268,94*horizon.offset()-4,0);
        HORIZON.draw(gui,false,g -> {
            for (int side : new int[]{-1,1}) for (int i=0;i<5;i++) {
                int x=268+side*(113+33*i)-(side<0 ? 20 : 0);
                g.setColor(new Color(0,0,0,200));
                g.fillRect(x-1,2,22,4);
                g.setColor(GREEN);
                g.fillRect(x,3,20,2);
            }
        });
        pose.popPose();
        gui.fill(X-6,Y-1,X+7,Y+2,0x85000000);
        gui.fill(X-1,Y-6,X+2,Y+7,0x85000000);
        gui.fill(X-5,Y,X+6,Y+1,0xff78ff57);
        gui.fill(X,Y-5,X+1,Y+6,0xff78ff57);

        int alt=(int)Math.round(craft.getY()-mc.player.getY());
        int speed=WingHud.speedKmh(craft), power=craft.power();
        int signal=Math.clamp(4-(int)(craft.distanceTo(mc.player)*4/Hornet.RANGE),0,4);
        for (int i=0;i<4;i++) {
            int x=24+i*7, y=HornetHud.H-28;
            gui.fill(x-1,y-7-i*5,x+6,y+1,0x98000000);
            gui.fill(x,y-6-i*5,x+5,y,i<signal ? 0xffeeeeee : 0x77585858);
        }
        pose.pushPose();
        pose.translate(48,27,0);
        MODE.draw(gui,false,g -> label(g,"Acro",3,19,16));
        pose.translate(12,HornetHud.H-198,0);
        DATA.draw(gui,alt!=lastAlt || speed!=lastSpeed || power!=lastPower,g -> {
            label(g,"Alt: "+alt+" m",3,19,17);
            label(g,"Spd: "+speed+" km/h",3,41,13);
            label(g,"Throttle: "+power+"%",3,61,11);
        });
        lastAlt=alt;
        lastSpeed=speed;
        lastPower=power;
        pose.popPose();
    }

    private static void label(Graphics2D g,String text,int x,int y,float size) {
        var shape=FONT.deriveFont(size).createGlyphVector(g.getFontRenderContext(),text).getOutline(x,y);
        g.setStroke(new BasicStroke(1.8f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0,0,0,210));
        g.draw(shape);
        g.setColor(Color.WHITE);
        g.fill(shape);
    }
}
