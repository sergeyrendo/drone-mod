package dev.kvn.client;

import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

/** Driver overlay only. The LCD in the cab keeps its original texture. */
final class SkyDashboard {
    private static final int DIM=0xff656466, WHITE=0xfff8f8f8;

    static void hud(GuiGraphics g,SkyRanger sky) {
        int speed=sky.speedKmh();
        float scale=Math.max((float)(1/Minecraft.getInstance().getWindow().getGuiScale()),
                Mth.clamp(g.guiHeight()/665f,0.35f,1.1f));
        int right=g.guiWidth()-Math.round(59*scale);
        int bottom=g.guiHeight()-Math.round(45*scale);
        if (right-40*scale<g.guiWidth()/2+93) bottom-=24;
        var pose=g.pose();
        pose.pushPose();
        pose.translate(right,bottom,0);
        pose.scale(scale,scale,1);

        var face=new SkyScope(g,0,0,40);
        face.arc(0,40,0,360,0xca09090a);
        face.arc(38,40,0,360,0x77100f10);
        face.arc(33,36.5,-123,123,0x643c3b3e);
        face.arc(35.5,36.5,-123,123,0x52484547);
        double sweep=Math.min(1.0,Math.abs(speed)/(sky instanceof dev.kvn.Pantsir ? 90.0 : 62.0))*246;
        if (sweep>0) face.arc(33,36.5,-123,-123+sweep,0xffe9e9eb);
        for (int i=-3;i<=3;i++) {
            int angle=i*40;
            face.ray(angle,i%2==0 ? 25 : 28,30,i%2==0 ? 1.5 : 1,angle+123<sweep ? WHITE : DIM);
        }
        boolean parked=sky instanceof dev.kvn.Pantsir p && p.parkingBrake();
        int brake=sky.braking() || parked ? 0xffff5647 : DIM;
        var warning=new SkyScope(g,16,24,5);
        warning.arc(3.3,4.6,0,360,brake);
        warning.ray(0,0.3,2.4,1.4,brake);
        warning.ray(180,1,2.3,1.4,brake);
        g.flush();

        int belt=sky.belted(SkyRanger.DRIVER) ? 0xff83dbab : DIM;
        g.fill(-18,20,-15,23,belt);
        g.fill(-19,24,-14,28,belt);
        for (int i=0;i<8;i++) g.fill(-13-i,21+i,-11-i,22+i,belt);
        String gear=speed==0 ? "N" : speed<0 ? "R" : Integer.toString(SkyEngine.gear(sky));
        if (sky instanceof dev.kvn.Pantsir p)
            gear=parked ? "P" : p.gear()==0 ? "N" : p.gear()<0 ? "R" : Integer.toString(p.gear());
        text(g,Integer.toString(Math.abs(speed)),-11,2,WHITE);
        text(g,"km/h",6,1,0xffc5c3c5);
        text(g,gear,20,1.15f,parked ? brake : 0xffbbbbbf);
        pose.popPose();
    }

    private static void text(GuiGraphics g,String value,int y,float size,int color) {
        var font=Minecraft.getInstance().font;
        var pose=g.pose();
        pose.pushPose();
        pose.translate(-font.width(value)*size/2f,y,0);
        pose.scale(size,size,1);
        g.drawString(font,value,0,0,color,false);
        pose.popPose();
    }
}
