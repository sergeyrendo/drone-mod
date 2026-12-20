package dev.kvn.client;

import dev.kvn.SkyRanger;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Driver overlay only. The LCD in the cab keeps its original texture. */
final class SkyDashboard {
    private static final Component UNITS=Component.translatable("kvn.sky.kmh");
    private static final int WHITE=0xfffafbfc, RED=0xffff4058, GREEN=0xff70edb2;
    private static final int AMBER=0xffffbf43, MUTED=0xffa1a7aa;

    static void hud(GuiGraphics g,SkyRanger sky) {
        int speed=sky.speedKmh();
        var font=Minecraft.getInstance().font;
        var pose=g.pose();
        pose.pushPose();
        pose.translate(g.guiWidth()-75,g.guiHeight()-(g.guiWidth()<338 ? 68 : 46),0);
        pose.scale(0.75f,0.75f,1);
        String gear=speed==0 ? "N" : speed<0 ? "R" : Integer.toString(SkyEngine.gear(sky));
        var digits=Component.literal(Integer.toString(Math.abs(speed))).withStyle(ChatFormatting.BOLD);
        int left=87-3*font.width(digits);
        g.drawString(font,UNITS,84-font.width(UNITS),0,WHITE,true);
        pose.pushPose();
        pose.translate(left,10,0);
        pose.scale(3,3,1);
        g.drawString(font,digits,0,0,WHITE,true);
        pose.popPose();
        int badge=left-23;
        g.fill(badge,13,badge+18,30,WHITE);
        g.fill(badge+1,12,badge+17,31,WHITE);
        pose.pushPose();
        pose.translate(badge+5,16,0);
        pose.scale(1.35f,1.35f,1);
        g.drawString(font,Component.literal(gear).withStyle(ChatFormatting.BOLD),0,0,0xff17191e,false);
        pose.popPose();

        // Brake, seat belt, engine load and remaining rounds in the magazine.
        pose.translate(1,37,0);
        g.fill(-2,-2,87,12,0x71090d12);
        g.drawString(font,"(!)",0,1,sky.braking() ? RED : MUTED,false);
        int belt=sky.belted(SkyRanger.DRIVER) ? GREEN : RED;
        g.fill(18,0,21,3,belt);
        g.fill(17,4,22,8,belt);
        g.fill(18,8,21,10,belt);
        for (int i=0;i<9;i++) g.fill(23-i,i,25-i,i+2,belt);
        g.fill(28,3,38,9,sky.engineLoad()>0 ? WHITE : MUTED);
        g.fill(30,1,35,3,MUTED);
        g.fill(39,4,41,8,MUTED);
        g.fill(44,0,45,10,MUTED);
        g.fill(50,0,52,2,AMBER);
        g.fill(49,2,53,8,AMBER);
        g.fill(48,9,54,10,AMBER);
        g.drawString(font,sky.ammo()+"/"+SkyRanger.CAPACITY,57,1,WHITE,false);
        pose.popPose();
    }
}
