package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.SkyRadar;
import dev.kvn.SkyRadar.Contact;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;

/** Heading-up plan display. Zero is the hull nose on the scope. */
final class SkyScope {
    private static final int GREEN = 0xff57ff43, GRID = 0xaa35d744, ECHO = 0xff80ff48;
    private final GuiGraphics gui;
    private final int x,y,r;
    private final Matrix4f matrix;
    private final VertexConsumer vertices;

    private SkyScope(GuiGraphics gui) {
        this(gui,Mth.clamp(Math.min(gui.guiHeight()/5,gui.guiWidth()/9),32,78));
    }

    private SkyScope(GuiGraphics gui,int radius) {
        this(gui,gui.guiWidth()-radius-26,gui.guiHeight()-radius-34,radius);
    }

    SkyScope(GuiGraphics gui,int cx,int cy,int radius) {
        this.gui = gui;
        r = radius;
        x = cx;
        y = cy;
        matrix = gui.pose().last().pose();
        vertices = gui.bufferSource().getBuffer(RenderType.gui());
    }

    static void boreRing(GuiGraphics gui,int x,int y,int color) {
        var ring = new SkyScope(gui,x,y,8);
        for (int from=0;from<360;from+=90) {
            ring.arc(6.6,9.4,from+4,from+86,0xb80b1715);
            ring.arc(7.35,8.65,from+6,from+84,color);
        }
        gui.flush();
    }

    static void plan(GuiGraphics gui,int cx,int cy,int radius,SkyRanger sky,float partial) {
        var scope = new SkyScope(gui,cx,cy,radius);
        double barrel = sky.heading(partial)+180-sky.traverse(partial);
        double sweep = barrel-sky.radarAngle(partial);
        for (int i=1;i<=4;i++) {
            double d = i*radius/4.0;
            scope.arc(d-(i==4?1.25:1),d,0,360,i==4 ? 0xff39ff22 : 0x713ec733);
        }
        for (int a=0;a<360;a+=90) scope.ray(a,0,radius,0.6,0x99419e2f);
        scope.arc(0,radius,barrel-2,barrel+2,0x5537f327);
        scope.ray(barrel,0,radius,0.85,0xcc5dfe38);
        if (sky.radarOn()) {
            for (int i=0;i<9;i++) scope.arc(0,radius,sweep+i,sweep+i+1,((9-i)*9<<24)|0x2bf622);
            scope.ray(sweep,0,radius,1.1,0xff4aff28);
            scope.ray(sweep+4,0,radius,0.66,0xff3cff2e);
        }
        gui.flush();
    }

    static void draw(GuiGraphics gui,SkyRanger sky,List<Contact> contacts,Contact selected,float partial) {
        float yaw = sky.heading(partial);
        double view = Mth.wrapDegrees(SkyRangerClient.viewYaw-yaw);
        Vec3 origin = sky.radarOrigin(partial);
        Vec3 forward = Vec3.directionFromRotation(0,yaw);
        Vec3 right = new Vec3(-forward.z,0,forward.x);
        SkyScope scope = new SkyScope(gui);
        double sweep = -sky.traverse(partial)-sky.radarAngle(partial);
        scope.face(sweep,view,-sky.traverse(partial));
        gui.flush();
        scope.labels(sky.lockId()>0);
        Contact focus = null;
        for (Contact c : contacts) {
            if (c.id()==sky.lockId() || sky.lockId()<0 && c==selected) focus = c;
        }
        for (Contact c : contacts) {
            if (c!=focus) scope.echo(sky,c,origin,forward,right,partial,false);
        }
        if (focus!=null) scope.echo(sky,focus,origin,forward,right,partial,true);
    }

    private void point(double dx,double dy,int color) {
        vertices.addVertex(matrix,(float)(x+dx),(float)(y+dy),0).setColor(color);
    }

    // A single batch of thin annular sectors avoids an individual draw
    // call for every pixel of a circle. Angles are clockwise from the top.
    void arc(double inner,double outer,double from,double to,int color) {
        int count = Math.max(1,(int)Math.ceil((to-from)/4));
        double a = Math.toRadians(from), sx = Math.sin(a), sy = -Math.cos(a);
        for (int i=1;i<=count;i++) {
            double b = Math.toRadians(from+(to-from)*i/count), tx = Math.sin(b), ty = -Math.cos(b);
            point(inner*sx,inner*sy,color);
            point(inner*tx,inner*ty,color);
            point(outer*tx,outer*ty,color);
            point(outer*sx,outer*sy,color);
            sx = tx;
            sy = ty;
        }
    }

    void ray(double angle,double start,double end,double width,int color) {
        double a = Math.toRadians(angle), dx = Math.sin(a), dy = -Math.cos(a);
        double ox = width*dy*0.5, oy = -width*dx*0.5;
        point(start*dx+ox,start*dy+oy,color);
        point(start*dx-ox,start*dy-oy,color);
        point(end*dx-ox,end*dy-oy,color);
        point(end*dx+ox,end*dy+oy,color);
    }

    private void face(double sweep,double view,double barrel) {
        arc(0,r,0,360,0xcc041311);
        arc(0,r,view-9,view+9,0x4922ec37);
        for (int i=1;i<=4;i++) arc(i*r*0.25-0.55,i*r*0.25+0.13,0,360,i==4 ? GREEN : GRID);
        for (int i=0;i<360;i+=30) ray(i,0,r,0.55,GRID);
        for (int i=0;i<12;i++) arc(0,r,sweep+i*2,sweep+i*2+2,((12-i)*10<<24)|0x30fb43);
        ray(sweep,0,r,1.0,GREEN);
        ray(view,0,r,0.8,0xffb0ffc0);
        ray(barrel,r-5,r+1,1.6,0xfff0ff9c);
    }

    private void label(Component value,int px,int py,float scale) {
        gui.pose().pushPose();
        gui.pose().translate(px,py,0);
        gui.pose().scale(scale,scale,1);
        gui.drawCenteredString(Minecraft.getInstance().font,value,0,0,GREEN);
        gui.pose().popPose();
    }

    private void labels(boolean locked) {
        label(Component.translatable(locked ? "kvn.sky.trk" : "kvn.sky.src"),x,y-r-18,0.9f);
        label(Component.literal("0°"),x,y-r-8,0.78f);
        label(Component.literal("180°"),x,y+r+2,0.78f);
        label(Component.literal("270°"),x-r-12,y-7,0.78f);
        label(Component.literal("90°"),x+r+11,y-7,0.78f);
        label(Component.literal("360°"),x-r-12,y+2,0.73f);
        label(Component.translatable("kvn.sky.range",SkyRadarScreen.range),x+r+13,y+2,0.73f);
    }

    private void echo(SkyRanger sky,Contact c,Vec3 origin,Vec3 forward,Vec3 right,float partial,boolean focus) {
        var delta = c.position(sky.level(),partial).subtract(origin);
        double side = delta.dot(right), ahead = delta.dot(forward);
        if (delta.horizontalDistance()>SkyRadarScreen.range) return;
        int px = x+(int)Math.round(side*r/SkyRadarScreen.range);
        int py = y-(int)Math.round(ahead*r/SkyRadarScreen.range);
        double speed = c.motion().horizontalDistance();
        if (speed>0.02) {
            for (int i=2;i<=7;i++) {
                int tx = px-(int)Math.round(c.motion().dot(right)*i/speed);
                int ty = py+(int)Math.round(c.motion().dot(forward)*i/speed);
                gui.fill(tx,ty,tx+1,ty+1,((9-i)*30<<24)|0x80ff48);
            }
        }
        icon(px,py,c.friendly(),focus,sky.lockId()>0);
    }

    private void icon(int px,int py,boolean ally,boolean focus,boolean locked) {
        gui.fill(px-3,py-1,px+3,py+2,0xba03180e);
        gui.fill(px-2,py,px+2,py+2,ECHO);
        if (ally) gui.fill(px-2,py-2,px+2,py-1,ECHO);
        if (focus && locked) gui.renderOutline(px-4,py-4,8,8,ECHO);
        else if (focus) {
            gui.fill(px-4,py-3,px-3,py+4,ECHO);
            gui.fill(px+3,py-3,px+4,py+4,ECHO);
        }
    }
}
