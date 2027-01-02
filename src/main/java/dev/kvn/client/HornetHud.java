package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.kvn.FlightControl;
import dev.kvn.Hornet;
import dev.kvn.Launcher;
import dev.kvn.SkyRanger;
import dev.kvn.WingVariant;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.awt.*;
import java.util.Locale;

final class HornetHud {
    static final int W = 960, H = 558; // Fieldbook glass, 13.84 × 8.052 model pixels
    private static final int CX = W/2, CY = H/2;
    private static final InstrumentPanel PANEL = new InstrumentPanel("hornet", W, H);
    private static final InstrumentPanel CURSOR = new InstrumentPanel("hornet/cursor", 24, 30, 4);
    private static final InstrumentPanel HOVER = new InstrumentPanel("hornet/hover", 24, 30, 4);
    private static final Color GREEN = new Color(90,255,140), INK = new Color(13,20,24,211);
    private static final Color WHITE = new Color(245,248,251), GOLD = new Color(255,209,94);
    private static final Color SHADOW = new Color(6,22,14,195), RED = new Color(252,94,83);
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.BOLD, 12);
    private static int entity = -1;
    private static int hovered = -1;
    private static long lastTick;
    private static float zoom, focal, mouseX, mouseY;
    private static boolean thermal;
    private static Vec3 eye;
    private static final Quaternionf rotation = new Quaternionf();

    static void setFov(float fov) { focal = (float)(CY / Math.tan(fov/2)); }

    // Use the last displayed image, not the pilot's crosshair or next server tick.
    // The camera looks along -Z. The inverse projection below also accounts for bank.
    record Aim(Vec3 point, int target, Vec3 origin, boolean directionOnly) {
        Aim(Vec3 point, int target) { this(point,target,null,false); }

        // Resolve the original screen ray against newly received chunks around the
        // craft. No remote block requests and no repeated full-range ray casts.
        Aim resolve(Hornet craft) {
            if (origin == null) return this;
            Vec3 ray = point.subtract(origin).normalize();
            double along = Math.max(0,craft.position().subtract(origin).dot(ray));
            Vec3 from = origin.add(ray.scale(Math.max(0,along-96)));
            // Coarse Voxy levels and the depth buffer both lose accuracy with range.
            double range = origin.distanceTo(point);
            Vec3 to = origin.add(ray.scale(Math.min(along+160,range+32+range*range/400_000)));
            var hit = craft.level().clip(new ClipContext(from,to,ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,craft));
            if (hit.getType() == HitResult.Type.MISS) return this;
            return new Aim(hit.getLocation(),-1);
        }

        boolean valid(Hornet craft) {
            return target == -1 || craft.level().getEntity(target) instanceof SkyRanger sky && craft.canLock(sky);
        }

        Vec3 focus(Hornet craft, float partial) {
            if (target == -1) return point;
            if (!(craft.level().getEntity(target) instanceof SkyRanger sky) || !sky.isAlive()) return null;
            return Hornet.targetCenter(sky).add(sky.getPosition(partial).subtract(sky.position()));
        }

        void send(Hornet craft) {
            if (target == -1) FlightControl.designate(craft, point);
            else if (craft.level().getEntity(target) instanceof SkyRanger sky)
                FlightControl.lock(craft, sky);
        }
    }

    static Aim aim(Hornet craft) {
        return aim(craft,hovered,true);
    }

    static Aim aimAt(Hornet craft, float x, float y) {
        // Resolve the centre of a dragged rectangle against the displayed frame.
        return aim(craft,-1,true,x,y);
    }

    // The displayed cursor, lens pose and depth pixel must refer to the same frame.
    static float pointerX() { return mouseX; }
    static float pointerY() { return mouseY; }

    static Vec3 cursorRay() { return ray(mouseX,mouseY); }

    private static Vec3 ray(float mouseX,float mouseY) {
        return new Vec3(rotation.transform(new Vector3f(mouseX*CX, -mouseY*CY, -focal).normalize()));
    }

    static Aim aim(Hornet craft, int hovered, boolean click) {
        return aim(craft,hovered,click,mouseX,mouseY);
    }

    private static Aim aim(Hornet craft, int hovered, boolean click, float mouseX, float mouseY) {
        if (entity != craft.getId() || eye == null) return null;
        Vec3 direction = ray(mouseX,mouseY);
        // At a side stop, part of the picture is behind the wing. Reject the
        // actual pixel before vehicle snapping, terrain tracing or Voxy depth.
        if (craft.hasObservationCamera() && !craft.inObservationArc(direction)) return null;
        if (hovered >= 0 && craft.level().getEntity(hovered) instanceof SkyRanger sky && craft.canLock(sky)) {
            Vec3 centre = Hornet.targetCenter(sky);
            return craft.canMark(centre) ? new Aim(centre, sky.getId()) : null;
        }
        var level = craft.level();
        // A click must reach the corners of every loaded chunk. Hover checks run
        // each frame and keep the short trace, as do entity hits below.
        double reach = !click || !craft.hasObservationCamera() ? 256
                : Math.max(256,Minecraft.getInstance().options.getEffectiveRenderDistance()*16*1.5+32);
        Vec3 end = eye.add(direction.scale(reach));
        var block = level.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,craft));
        if (block.getType() != HitResult.Type.MISS) end = block.getLocation();
        Vec3 point = block.getType() == HitResult.Type.MISS ? eye.add(direction.scale(Hornet.RANGE)) : end;
        SkyRanger vehicle = null;
        if (end.distanceToSqr(eye) > 256 * 256) end = eye.add(direction.scale(256));
        for (var candidate : level.getEntities(craft,new AABB(eye,end).inflate(1),
                e -> e.isPickable() && !e.isSpectator() && !(e instanceof Launcher))) {
            var hit = candidate.getBoundingBox().clip(eye,end);
            if (hit.isPresent() && hit.get().distanceToSqr(eye) < point.distanceToSqr(eye)) {
                point = hit.get();
                vehicle = candidate instanceof SkyRanger sky ? sky : null;
            }
        }
        // Up close, the vehicle can extend beyond its on-screen selection box.
        if (craft.hasObservationCamera() && point.distanceToSqr(eye) > 256 * 256) {
            if (!click) return null;
            boolean solid = block.getType() != HitResult.Type.MISS;
            double distance = WingDepth.distance(craft,mouseX,mouseY);
            if (distance > 0) {
                // Voxy can show a hill in front of the loaded block, or fill a chunk
                // whose blocks have not arrived yet. Use the surface on the screen.
                Vec3 surface = eye.add(direction.scale(distance));
                if (!solid || distance*distance < point.distanceToSqr(eye) && !VoxyView.loaded(
                        (net.minecraft.client.multiplayer.ClientLevel)level,surface.x,surface.z))
                    return new Aim(surface,-1,eye,false);
            }
            if (solid) return craft.canMark(point) ? new Aim(point,-1) : null;
            // Sky above the world's build limit is not missing terrain.
            double border = direction.y > 0 ? level.getMaxBuildHeight() : level.getMinBuildHeight();
            double length = Math.min(Hornet.RANGE-2, direction.y == 0 ? Hornet.RANGE : (border-eye.y)/direction.y);
            if (length <= 0) return null;
            Vec3 far = eye.add(direction.scale(length));
            if (VoxyView.loaded((net.minecraft.client.multiplayer.ClientLevel)level,far.x,far.z)) return null;
            return new Aim(far,-1,eye,true);
        }
        if (vehicle != null && craft.canLock(vehicle)) {
            return craft.canMark(Hornet.targetCenter(vehicle)) ? new Aim(point,vehicle.getId()) : null;
        }
        return !craft.hasObservationCamera() || craft.canMark(point) ? new Aim(point,-1) : null;
    }

    static Point project(Vec3 point) {
        var p = rotation.transformInverse(point.subtract(eye).toVector3f());
        if (p.z >= -0.01f) return null;
        return new Point(Math.round(CX - focal*p.x/p.z), Math.round(CY + focal*p.y/p.z));
    }

    static void draw(GuiGraphics gui, Hornet craft, Camera camera) {
        eye = camera.getPosition();
        rotation.set(camera.rotation());
        mouseX = DroneInput.cursorX();
        mouseY = DroneInput.cursorY();
        long tick = craft.level().getGameTime();
        boolean changed = entity != craft.getId() || lastTick != tick || zoom != DroneInput.zoom() || thermal != DroneInput.thermal();
        lastTick = tick;
        entity = craft.getId();
        zoom = DroneInput.zoom();
        thermal = DroneInput.thermal();

        int x = Math.round(CX*(1+mouseX)), y = Math.round(CY*(1+mouseY));
        if (craft.variant().geran()) {
            hovered = -1;
            GeranHud.draw(gui,craft,x,y);
        } else if (craft.variant().fpvWing()) {
            DartsHud.draw(gui, craft);
            hovered = DroneInput.fpvView(craft) ? -1 : WingHud.draw(gui,craft,changed,x,y);
        } else if (craft.variant() == WingVariant.HORNET) {
            hovered = -1;
            gui.pose().pushPose();
            gui.pose().translate(-9, H-330, 0);
            gui.pose().scale(0.65f,0.65f,1);
            XaeroDisplay.draw(gui,craft);
            gui.pose().popPose();
            PANEL.draw(gui,changed,g -> instruments(g,craft));
            Vec3 point = craft.waypoint();
            Point p = point == null ? null : project(point);
            if (p != null) lock(gui,Mth.clamp(p.x,30,W-30),Mth.clamp(p.y,30,H-30));
        } else {
            hovered = WingHud.draw(gui,craft,changed,x,y);
        }
        if (craft.flightTicks() < 0) {
            var line = craft.awaitingStart()
                    ? net.minecraft.network.chat.Component.translatable("kvn.wing.start", DroneInput.startLabel())
                    : net.minecraft.network.chat.Component.translatable(craft.variant().geran() && !craft.variant().piston() ? "kvn.wing.ignition" : "kvn.wing.starting");
            var font = Minecraft.getInstance().font;
            int half = font.width(line) / 2 + 8;
            gui.pose().pushPose();
            gui.pose().translate(CX, CY + 85, 0);
            gui.pose().scale(1.6f, 1.6f, 1);
            gui.fill(-half, -5, half, 13, 0xd510181d);
            gui.drawCenteredString(font, line, 0, 0, craft.awaitingStart() ? 0xffffd36a : 0xff75ffae);
            gui.pose().popPose();
        }
        if (craft.variant().geran()) {
            var controls=DroneInput.wingControls(craft);
            if (controls!=null && controls.cursor() && (controls.dragging()
                    || !controls.freeLook() && (mouseX!=0 || mouseY!=0))) pointer(gui,false);
        } else if (!DroneInput.fpvView(craft)) {
            if (!craft.hasObservationCamera()) pointer(gui,false);
            else WingHud.drawPointer(gui,hovered);
        }
        RenderSystem.disableBlend();
    }

    static void pointer(GuiGraphics gui,boolean hover) {
        if (Math.abs(mouseX*CX)<2 && Math.abs(mouseY*CY)<2) return;
        gui.pose().pushPose();
        gui.pose().translate(CX*(1+mouseX)-3,CY*(1+mouseY)-3,0);
        (hover ? HOVER : CURSOR).draw(gui,false,g -> {
            var arrow=new java.awt.geom.Path2D.Float();
            arrow.moveTo(3,3);
            arrow.lineTo(3,22);
            arrow.lineTo(8,17.6);
            arrow.lineTo(11.8,26);
            arrow.lineTo(15.8,24.2);
            arrow.lineTo(12,16);
            arrow.lineTo(19,16);
            arrow.closePath();
            g.translate(.6,1.35);
            g.setStroke(new BasicStroke(3f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0,0,0,72));
            g.draw(arrow);
            g.translate(-.6,-1.35);
            g.setColor(hover ? GOLD : Color.WHITE);
            g.fill(arrow);
            g.setColor(new Color(12,17,23));
            g.setStroke(new BasicStroke(1.45f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            g.draw(arrow);
        });
        gui.pose().popPose();
    }

    private static void lock(GuiGraphics gui, int x, int y) {
        for (int i=0; i<2; i++) {
            int color = i==0 ? 0xb3083910 : 0xff44f34c, w = i==0 ? 3 : 1;
            for (int sx=-1; sx<=1; sx+=2) for (int sy=-1; sy<=1; sy+=2) {
                int a = x+sx*27, b = y+sy*27;
                gui.fill(a+sx*w,b-w,a-sx*14,b+w+1,color);
                gui.fill(a-w,b+sy*w,a+w+1,b-sy*14,color);
            }
        }
    }

    private static String fmt(String pattern,Object... args) { return String.format(Locale.ROOT, pattern,args); }

    private static void label(Graphics2D g, String value, int x, int y, int size, Color color) {
        g.setFont(FONT.deriveFont((float)size));
        int left = x - g.getFontMetrics().stringWidth(value)/2;
        g.setColor(SHADOW);
        g.drawString(value,left+1,y+1);
        g.drawString(value,left-1,y+1);
        g.setColor(color);
        g.drawString(value,left,y);
    }

    private static void panel(Graphics2D g,int x,int y,int w,int h, Color fill) {
        g.setColor(fill);
        g.fillRoundRect(x,y,w,h,6,6);
        g.setColor(new Color(210,240,230,75));
        g.drawRoundRect(x,y,w,h,6,6);
    }

    private static void tape(Graphics2D g,int side,String units,double value, int step) {
        int x = CX+side*171;
        label(g,units,x+side*25,CY-124,12,GREEN);
        g.setColor(SHADOW);
        g.drawLine(x+1,CY-110,x+1,CY+110);
        g.setColor(GREEN);
        g.drawLine(x,CY-110,x,CY+110);
        double scaled = value/step;
        for (int n=(int)Math.floor(scaled)-12; n<=scaled+12; n++) {
            int y = CY+(int)Math.round((scaled-n)*9);
            if (Math.abs(y-CY)>110) continue;
            int len = n%5==0 ? 15 : 5;
            g.setColor(SHADOW);
            g.drawLine(x,y+1,x+side*len,y+1);
            g.setColor(GREEN);
            g.drawLine(x,y,x+side*len,y);
            if (n%5==0 && Math.abs(y-CY)>17) label(g,""+(n*step),x+side*33,y+4,11,GREEN);
        }
        int bx = x+side*38;
        panel(g,bx-30,CY-12,60,24,INK);
        g.setColor(GREEN);
        g.drawRoundRect(bx-30,CY-12,60,24,6,6);
        g.fillPolygon(new int[]{x,x+8*side,x+8*side},new int[]{CY,CY-6,CY+6},3);
        label(g,fmt("%.1f",value),bx,CY+5,14,GREEN);
    }

    private static void instruments(Graphics2D g, Hornet craft) {
        var mc = Minecraft.getInstance();
        var t = craft.telemetry();
        var motion = t[29] > 0 ? new Vec3(t[0], t[1], t[2]) : craft.getDeltaMovement().scale(20);
        double airspeed = motion.subtract(t[23], t[24], t[25]).length();
        double distance = craft.distanceTo(mc.player);
        double height = craft.getY()-mc.player.getY();
        int quality = Mth.clamp(100-(int)(distance*100/Hornet.RANGE),0,100);
        int heading = Math.floorMod(Math.round(craft.getYRot())+180,360);
        int time = (int)Math.max(0,craft.flightTicks()/20);
        boolean ready = craft.flightTicks() >= 0;
        boolean lock = craft.waypoint()!=null;

        panel(g,8,8,352,55,INK);
        panel(g,13,13,63,20,craft.damaged()?RED:GREEN);
        g.setColor(INK);
        g.setFont(FONT);
        g.drawString(craft.damaged()?"FAULT":ready?"Flying":"Ready",24,28);
        label(g,lock?"Terminal Guidance":"Course Hold",147,28,12,WHITE);
        label(g,"LINK "+quality+"%",252,28,12,quality<15?RED:GREEN);
        label(g,"MARS",324,28,12,WHITE);
        panel(g,13,38,64,20, new Color(173,57,51));
        label(g,ready?"ARM":"START",45,52,11,WHITE);
        label(g,"HORNET",116,52,12,WHITE);
        label(g,thermal?"IR   VIDEO":"EO   VIDEO",206,52,12,thermal?GOLD:WHITE);
        label(g,lock?"TRACK   ●":"STICK   ●",305,52,12,GREEN);

        panel(g,W-124,8,116,43,INK);
        label(g,"HEADING",W-49,23,11,WHITE);
        label(g,heading+"°",W-49,43,18,WHITE);
        g.setColor(WHITE);
        g.drawOval(W-117,13,32,32);
        var before = g.getTransform();
        g.translate(W-101,29);
        g.rotate(Math.toRadians(heading));
        g.fillPolygon(new int[]{0,6,0,-6},new int[]{-12,9,5,9},4);
        g.setTransform(before);
        panel(g,W-124,56,116,30,INK);
        label(g,"STARLINK",W-81,76,12,WHITE);
        for(int i=0;i<5;i++) {
            g.setColor(i*20 < quality ? GREEN : Color.GRAY);
            g.fillRect(W-40+5*i,76-i*3,3,4+i*3);
        }
        panel(g,W-124,91,116,34,INK);
        label(g,"UAV SYSTEM",W-66,104,10,WHITE);
        int charge = FlightHud.battery(craft);
        label(g,charge < 0 ? "OSD - ACTIVE" : "BAT " + charge + "%",W-66,119,13,charge >= 0 && charge < 15 ? RED : WHITE);

        double wind = craft.crosswind();
        if (Math.abs(wind) >= .05) {
            panel(g,CX-45,54,90,23,INK);
            label(g,fmt("%s  %.1f m/s",wind > 0 ? "→" : "←", Math.abs(wind)),CX,70,14,new Color(106,195,255));
        }
        for (int angle=heading-50;angle<=heading+50;angle++) {
            if (angle%5!=0) continue;
            int x=CX+4*(angle-heading);
            g.setColor(GREEN);
            g.drawLine(x,111,x,angle%15==0?101:107);
            if (angle%15==0) {
                int h=Math.floorMod(angle,360);
                label(g,h%90==0 ? "NESW".substring(h/90,h/90+1) : ""+h,x,95,12,GREEN);
            }
        }
        panel(g,CX-24,120,48,20,INK);
        label(g,heading+"°",CX,135,13,GREEN);
        label(g,fmt("FLT %02d:%02d:%02d",time/3600,time/60%60,time%60),CX-128,150,13,GREEN);
        tape(g,-1,t[29] > 0 ? "AS (m/s)" : "GS (m/s)",airspeed,1);
        tape(g,1,"ALT (m)",height,2);
        for (int i : new int[]{-1,1}) {
            g.setColor(SHADOW);
            g.drawLine(CX+16*i,CY+1,CX+165*i,CY+1);
            g.setColor(GREEN);
            g.drawLine(CX+16*i,CY,CX+165*i,CY);
        }
        g.drawOval(CX-6,CY-6,12,12);
        g.drawLine(CX,CY-13,CX,CY-6);

        panel(g,8,CY-45,105,90,INK);
        label(g,"Health",60,CY-27,12,WHITE);
        label(g,craft.damaged()?"Motor failure":"Vehicle Healthy",60,CY-9,11,craft.damaged()?RED:GREEN);
        label(g,"THRUST",60,CY+12,11,WHITE);
        label(g,craft.power()+"%",60,CY+34,18,GOLD);
        panel(g,W-138,CY-40,53,60,INK);
        label(g,thermal?"IR":"EO",W-112,CY-19,12,WHITE);
        label(g,fmt("%.1fx",zoom),W-112,CY+7,15,WHITE);
        for (int i=0;i<3;i++) {
            int y = CY-70+i*48;
            panel(g,W-78,y,70,43,i==0?RED:GREEN);
            g.setColor(INK);
            g.setFont(FONT.deriveFont(11f));
            g.drawString(new String[]{"ALT  M","THR  %","DIST  M"}[i],W-66,y+15);
            g.setFont(FONT.deriveFont(16f));
            String data = i==0?fmt("%.1f",height):i==1?""+craft.power():fmt("%.0f",distance);
            g.drawString(data,W-43-g.getFontMetrics().stringWidth(data)/2,y+34);
        }
        label(g,fmt("D  %.0f / 15000 m",distance),232,H-43,14,GOLD);
        label(g,fmt("VS  %+.1f m/s",motion.y),223,H-23,13,GREEN);
        label(g,fmt("P  %+.1f°",-craft.noseAngle()),737,H-43,14,GREEN);
        float roll = craft.orientation(1).getEulerAnglesYXZ(new Vector3f()).z*Mth.RAD_TO_DEG;
        label(g,fmt("R  %+.1f°",roll),737,H-23,14,GREEN);
        panel(g,W-124,H-67,116,59,INK);
        label(g,fmt("X  %d",craft.getBlockX()),W-66,H-50,12,WHITE);
        label(g,fmt("Z  %d",craft.getBlockZ()),W-66,H-33,12,WHITE);
        label(g,mc.getFps()+" FPS",W-66,H-16,11,WHITE);
    }
}
