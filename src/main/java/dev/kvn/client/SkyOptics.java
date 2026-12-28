package dev.kvn.client;

import dev.kvn.SkyRanger;
import dev.kvn.SkyBallistics;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Gunner's optical channel. Gate = current contact, diamond = computed
 * aim point, small ring = actual gun line. All share the rendered camera. */
final class SkyOptics {
    private static final int GLASS = 0x9406191c, INK = 0xffb9f1de, DIM = 0xad86bfaf;
    private static final int AMBER = 0xffffc352, GREEN = 0xff7dff8b;
    private static float previous, blend;
    private static float desiredZoom=1, previousZoom=1, manualZoom=1;
    private static boolean manualSight;
    private static double range;
    private static Vec3 lastView;
    private static int vehicle;

    static boolean active() { return manualSight; }
    static void adjust(float steps) { desiredZoom=Mth.clamp(desiredZoom+steps*0.5f,1,4); }
    static float zoom(float partial) {
        return manualSight ? Mth.lerp(amount(partial),Mth.lerp(partial,previousZoom,manualZoom),2.5f) : 1;
    }

    static void tick(SkyRanger sky) {
        previous = blend;
        var mc = Minecraft.getInstance();
        manualSight=sky!=null && !SkyRangerClient.inside(sky) && sky.seat(mc.player)==SkyRanger.GUNNER && mc.options.getCameraType().isFirstPerson()
                && mc.getCameraEntity()==mc.player;
        if (sky instanceof dev.kvn.Pantsir truck) {
            range=truck.lockId()<=0 && truck.seat(mc.player)==SkyRanger.GUNNER && !SkyRangerClient.inside(truck)
                    ? truck.gunRange() : 0;
        }
        if (!manualSight) {
            previous = blend = 0;
            if (!(sky instanceof dev.kvn.Pantsir)) range=0;
            lastView = null;
            return;
        }
        if (vehicle!=sky.getId()) {
            vehicle = sky.getId();
            desiredZoom=previousZoom=manualZoom=1;
            previous = blend = 0;
            lastView = null;
        }
        blend = Mth.approach(blend,sky.lockId()>0 ? 1 : 0,0.16f);
        if (sky instanceof dev.kvn.Pantsir && sky.lockId()<=0) {
            // Manual control resumes on the same tick as the radar release.
            previous=blend=0;
            lastView=null;
        }
        previousZoom=manualZoom;
        manualZoom=Mth.approach(manualZoom,desiredZoom,0.35f);
        if (!(sky instanceof dev.kvn.Pantsir) && sky.lockId()<=0 && mc.screen==null && sky.tickCount%2==0) {
            var start=sky.camera(SkyRanger.GUNNER,1);
            var end=start.add(sky.barrelDirection(1).scale(SkyBallistics.RANGE));
            var hit=sky.level().clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,sky));
            range=hit.getType()==HitResult.Type.MISS ? 0 : (int)Math.round(start.distanceTo(hit.getLocation()));
        }
    }

    static float amount(float partial) {
        float f = Mth.lerp(partial,previous,blend);
        return f*f*(3-2*f);
    }

    static void stabilize(net.neoforged.neoforge.client.event.ViewportEvent.ComputeCameraAngles event,
                          SkyRanger sky,Vec3 target,float partial) {
        float t = amount(partial);
        if (target!=null) lastView = target.add(sky.lead(partial).scale(0.45));
        if (lastView==null || t==0) return;
        Vec3 d = lastView.subtract(sky.gunnerEye(partial));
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

    static Vec3 gunPoint(SkyRanger sky,float partial) {
        return sky.camera(SkyRanger.GUNNER,partial).add(sky.barrelDirection(partial).scale(range>0 ? range : SkyBallistics.RANGE));
    }

    private static void chevron(GuiGraphics g,int cx,int cy) {
        for (int i=-4;i<=4;i++) {
            int y=cy+Math.abs(i);
            g.fill(cx+i-1,y,cx+i+2,y+3,0xcc081412);
        }
        for (int i=-4;i<=4;i++) {
            int y=cy+Math.abs(i)+1;
            g.fill(cx+i,y,cx+i+1,y+1,0xffd1ffe9);
        }
    }

    // Open center for small aircraft. The fixed chevron is the requested
    // direction, the moving circle follows the barrel during traverse.
    static void manual(GuiGraphics g,SkyRanger sky,float partial,float projection) {
        var font=Minecraft.getInstance().font;
        int cx=g.guiWidth()/2, cy=g.guiHeight()/2;
        int span=Math.min(65,Math.min(cx/2,cy-28));
        var direction=sky.barrelDirection(partial);
        var request=SkyRangerClient.view.transformInverse(direction.toVector3f());
        // Project a point on the bore at the measured depth, not a line
        // parallel to it through the offset lens.
        var bore=SkyRangerClient.view.transformInverse(gunPoint(sky,partial).subtract(sky.gunnerEye(partial)).toVector3f());
        float focal=cy*projection/Math.max(0.001f,bore.z);
        int dx=Math.round(-bore.x*focal), dy=Math.round(-bore.y*focal);
        boolean aligned=request.z>0 && Math.hypot(request.x,request.y)*cy*projection<2.5;
        boolean loaded=sky.canFire();
        int color=aligned && loaded ? GREEN : AMBER;
        int line=0xffd1ffe9, shade=0xcc081412;
        for (int sign=-1;sign<=1;sign+=2) {
            int a=cx+sign*13,b=cx+sign*span;
            g.fill(a,cy-1,b,cy+2,shade);
            g.fill(a,cy,b,cy+1,line);
            for (int i=1;i<=4;i++) {
                int x=cx+sign*(12+i*(span-13)/4), size=i%2==0 ? 4 : 2;
                g.fill(x-1,cy-size-1,x+2,cy+size+2,shade);
                g.fill(x,cy-size,x+1,cy+size+1,line);
            }
        }
        chevron(g,cx,cy);
        for (int i=1;i<=3;i++) {
            int y=cy+10+i*7,k=5-i;
            g.fill(cx-k-1,y-1,cx+k+2,y+2,shade);
            g.fill(cx-k,y,cx+k+1,y+1,line);
        }
        int bx=Mth.clamp(cx+dx,12,g.guiWidth()-13),by=Mth.clamp(cy+dy,12,g.guiHeight()-13);
        if (bore.z<=0) bx=bore.x<0?g.guiWidth()-13:12;
        // Two-tone ring remains visible against white clouds and dark ground.
        SkyScope.boreRing(g,bx,by,color);
        g.fill(bx-1,by-1,bx+2,by+2,shade);
        g.fill(bx,by,bx+1,by+1,color);
        int y=cy+38;
        int el=Math.round(sky.elevation(partial));
        String angle=(el>0?"+":"")+el+"°";
        String ammo=sky.reload()>0 ? Component.translatable("kvn.sky.optic.reload").getString()
                : sky.ammo()+" / "+sky.capacity();
        String power=(Math.round(zoom(partial)*10)/10f)+"×";
        g.drawString(font,power,cx-span,cy-17,line);
        g.drawString(font,angle,cx+span-font.width(angle),cy-17,line);
        if (range>0) g.drawString(font,Component.translatable("kvn.sky.range",Math.round(range)),cx-span,cy+10,line);
        g.drawCenteredString(font,ammo,cx,y,loaded?INK:AMBER);
        int fill=sky.reload()>0 ? 44*(SkyRanger.RELOAD_TICKS-sky.reload())/SkyRanger.RELOAD_TICKS
                : 44*sky.ammo()/sky.capacity();
        g.fill(cx-23,y+10,cx+23,y+14,shade);
        g.fill(cx-22,y+11,cx-22+fill,y+13,loaded?GREEN:AMBER);
        if (sky instanceof dev.kvn.Pantsir truck && truck.heat()>0) {
            g.fill(cx-23,y+15,cx+23,y+19,shade);
            g.fill(cx-22,y+16,cx-22+Math.round(44*truck.heat()),y+18,truck.overheated()?0xffff4527:AMBER);
            if (truck.overheated()) g.drawCenteredString(font,Component.translatable("kvn.sky.optic.overheat"),cx,y+21,AMBER);
        }
    }

    static void draw(GuiGraphics g,SkyRanger sky,Vec3 target,float partial,float projection,boolean optics) {
        int w = g.guiWidth(), h = g.guiHeight(), x = w/2, y = h/2;
        int state = sky.sightState();
        boolean ready = state==SkyRanger.READY && sky.canFire();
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
            if (sky instanceof dev.kvn.Pantsir truck && truck.overheated()) status="overheat";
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
