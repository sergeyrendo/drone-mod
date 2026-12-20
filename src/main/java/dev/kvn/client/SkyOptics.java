package dev.kvn.client;

import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Gunner's optical channel. Gate = current contact, diamond = computed
 * aim point, small ring = actual gun line. All share the rendered camera. */
final class SkyOptics {
    private static final int GLASS = 0x9406191c, INK = 0xffb9f1de, DIM = 0xad86bfaf;
    private static final int AMBER = 0xffffc352, GREEN = 0xff7dff8b;
    private static float previous, blend;
    private static Vec3 lastView;
    private static int vehicle;

    static void tick(SkyRanger sky) {
        previous = blend;
        var mc = Minecraft.getInstance();
        if (sky == null || sky.seat(mc.player)!=SkyRanger.GUNNER || !mc.options.getCameraType().isFirstPerson()) {
            previous = blend = 0;
            lastView = null;
            return;
        }
        if (vehicle!=sky.getId()) {
            vehicle = sky.getId();
            previous = blend = 0;
            lastView = null;
        }
        blend = Mth.approach(blend,sky.lockId()>0 ? 1 : 0,0.16f);
    }

    static float amount(float partial) {
        float f = Mth.lerp(partial,previous,blend);
        return f*f*(3-2*f);
    }

    static void stabilize(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles event,
                          SkyRanger sky,Vec3 target,float partial) {
        float t = amount(partial);
        if (target!=null) lastView = target.add(sky.lead(partial).scale(0.45));
        if (lastView==null || t==0) return;
        Vec3 d = lastView.subtract(sky.camera(SkyRanger.GUNNER,partial));
        event.setYaw(Mth.rotLerp(t,event.getYaw(),(float)Math.toDegrees(Math.atan2(-d.x,d.z))));
        event.setPitch(Mth.lerp(t,event.getPitch(),(float)-Math.toDegrees(Math.atan2(d.y,d.horizontalDistance()))));
    }

    private record Point(int x,int y) {}
    private static Point project(GuiGraphics gui,Vec3 pos,float projection) {
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        var local = SkyRangerClient.view.transformInverse(pos.subtract(camera.getPosition()).toVector3f());
        float scale = gui.guiHeight()*0.5f*projection/Math.max(0.01f,local.z);
        int x = Math.round(gui.guiWidth()*0.5f-local.x*scale);
        int y = Math.round(gui.guiHeight()*0.5f-local.y*scale);
        if (local.z<=0) x = local.x<0 ? gui.guiWidth() : 0;
        return new Point(Mth.clamp(x,16,gui.guiWidth()-16),Mth.clamp(y,17,gui.guiHeight()-34));
    }

    private static void corners(GuiGraphics g,int x,int y,int w,int h,int len,int color) {
        for (int dx=-1;dx<=1;dx+=2) for (int dy=-1;dy<=1;dy+=2) {
            int a=x+w*dx,b=y+h*dy;
            g.fill(a,b,a-len*dx,b+1,color);
            g.fill(a,b,a+1,b-len*dy,color);
        }
    }

    static void draw(GuiGraphics g,SkyRanger sky,Vec3 target,float partial,float projection,boolean optics) {
        int w = g.guiWidth(), h = g.guiHeight(), x = w/2, y = h/2;
        int state = sky.sightState();
        boolean ready = state==SkyRanger.READY && sky.ammo()>0 && sky.reload()==0;
        int color = ready ? GREEN : AMBER;
        var muzzle = sky.camera(SkyRanger.GUNNER,partial);
        Vec3 aim = target.add(sky.lead(partial));
        Point gate = project(g,target,projection), lead = project(g,aim,projection);
        Point gun = project(g,muzzle.add(sky.barrelDirection(partial).scale(aim.distanceTo(muzzle))),projection);
        var mc = Minecraft.getInstance();
        if (optics) {
            // Thin display frame and optical elevation scale; keep the sky clear.
            g.fill(0,0,w,h,0x10042d26);
            int reach = Math.min(w/4,h/2-22);
            corners(g,x,y,reach,reach*2/3,14,DIM);
            int scaleX = x-reach+7;
            for (int n=-5;n<=5;n++) {
                int py=y+n*8;
                int size = n==0 ? 9 : n%2==0 ? 5 : 3;
                g.fill(scaleX,py,scaleX+size,py+1,n==0 ? INK : DIM);
            }
            String status = switch (state) {
                case SkyRanger.ACQUIRING -> "acquire";
                case SkyRanger.LIMIT -> "limit";
                case SkyRanger.BLOCKED -> "blocked";
                case SkyRanger.READY -> "ready";
                default -> "follow";
            };
            if (sky.reload()>0 || sky.ammo()==0) status = "reload";
            var message = Component.translatable("kvn.sky.optic."+status);
            int left = Math.max(5,scaleX-77);
            int width = Math.max(52,mc.font.width(message)+10);
            g.fill(left,y-21,left+width,y+21,GLASS);
            g.fill(left,y-21,left+1,y+21,color);
            g.drawString(mc.font,"EO  2.5×",left+5,y-17,INK);
            g.drawString(mc.font,message,left+5,y-5,color);
            g.drawString(mc.font,Component.translatable("kvn.sky.range",Math.round(muzzle.distanceTo(target))),left+5,y+8,INK);
        }
        int radius = state==SkyRanger.ACQUIRING ? 17 : 10;
        corners(g,gate.x,gate.y,radius,radius,5,INK);
        if (!optics) g.drawCenteredString(mc.font,Component.translatable("kvn.sky.range",
                Math.round(muzzle.distanceTo(target))),gate.x,gate.y+radius+3,INK);
        if (state!=SkyRanger.LIMIT) {
            double distance = Math.hypot(lead.x-gate.x,lead.y-gate.y);
            for (double d=3; d<distance-6;d+=3) {
                int px = gate.x+(int)Math.round((lead.x-gate.x)*d/distance);
                int py = gate.y+(int)Math.round((lead.y-gate.y)*d/distance);
                g.fill(px,py,px+1,py+1,DIM);
            }
            for (int i=-5;i<=5;i++) {
                int dy=5-Math.abs(i);
                g.fill(lead.x+i,lead.y+dy,lead.x+i+1,lead.y+dy+1,color);
                g.fill(lead.x+i,lead.y-dy,lead.x+i+1,lead.y-dy+1,color);
            }
        }
        if (sky.seat(mc.player)==SkyRanger.GUNNER) {
            for (int i=0;i<28;i++) {
                double a=i*2*Math.PI/28;
                int px=gun.x+(int)Math.round(3*Math.cos(a)),py=gun.y+(int)Math.round(3*Math.sin(a));
                g.fill(px,py,px+1,py+1,0xfff5ffef);
            }
            g.fill(gun.x-14,gun.y,gun.x-7,gun.y+1,INK);
            g.fill(gun.x+8,gun.y,gun.x+15,gun.y+1,INK);
        }
    }
}
