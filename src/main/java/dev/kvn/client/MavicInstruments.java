package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.kvn.KvnMod;
import dev.kvn.Mavic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.IntBuffer;
import java.util.Locale;

/** Transparent camera instruments, in one texture independent of Minecraft's GUI scale. */
final class MavicInstruments {
    static final int W = 960, H = 520;
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "mavic/instruments");
    private static final Color WHITE = Color.WHITE, MINT = new Color(99,244,189), YELLOW = new Color(255,211,74);
    private static final Color INK = new Color(13,17,23,208), SHADOW = new Color(0,0,0,160);
    private static final Color RED = new Color(245,64,67), CYAN = new Color(80,204,255);
    private static final BufferedImage IMAGE = new BufferedImage(W,H,BufferedImage.TYPE_INT_ARGB);
    private static final IntBuffer PIXELS = BufferUtils.createIntBuffer(W*H);
    private static final Font SMALL = new Font(Font.SANS_SERIF, Font.BOLD,12);
    private static DynamicTexture texture;
    private static int lastEntity = -1;
    private static long lastTick;
    private static float lastZoom;
    private static boolean lastIr;

    static void draw(GuiGraphics gui, Mavic craft, int ticks) {
        var mc = Minecraft.getInstance();
        if (texture == null) {
            texture = new DynamicTexture(W,H,true);
            mc.getTextureManager().register(ID,texture);
            texture.setFilter(true,false);
        }
        long tick = craft.level().getGameTime();
        if (lastEntity != craft.getId() || tick != lastTick || lastZoom != DroneInput.zoom() || lastIr != DroneInput.thermal()) {
            lastEntity = craft.getId();
            lastTick = tick;
            lastZoom = DroneInput.zoom();
            lastIr = DroneInput.thermal();
            Graphics2D g = IMAGE.createGraphics();
            try {
                g.setComposite(AlphaComposite.Clear);
                g.fillRect(0,0,W,H);
                g.setComposite(AlphaComposite.SrcOver);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setStroke(new BasicStroke(1.7f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                paint(g,craft,ticks);
            } finally { g.dispose(); }
            PIXELS.clear();
            PIXELS.put(((DataBufferInt)IMAGE.getRaster().getDataBuffer()).getData()).flip();
            RenderSystem.bindTexture(texture.getId());
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH,0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS,0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS,0);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,W,H,GL12.GL_BGRA,GL11.GL_UNSIGNED_BYTE,PIXELS);
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(ID,0,0,0f,0f,W,H,W,H);
    }

    private static void text(Graphics2D g,String value,int x,int y,int size,Color color) {
        g.setFont(SMALL.deriveFont((float)size));
        int left = x - g.getFontMetrics().stringWidth(value)/2;
        g.setColor(SHADOW);
        g.drawString(value,left+1,y+1);
        g.drawString(value,left,y+1);
        g.setColor(color);
        g.drawString(value,left,y);
    }

    private static String fmt(String pattern,Object... args) {
        return String.format(Locale.ROOT, pattern,args);
    }

    private static void paint(Graphics2D g,Mavic m,int ticks) {
        var mc = Minecraft.getInstance();
        boolean ru = mc.getLanguageManager().getSelected().startsWith("ru");
        var delta = mc.player.position().subtract(m.position());
        double distance = delta.length();
        var motion = m.getDeltaMovement();
        int quality = Mth.clamp(100 - (int)(100 * distance / Mavic.RANGE), 1, 100);
        int heading = Math.floorMod(Math.round(m.getYRot())+180,360);

        // Top row, deliberately open in the middle.
        g.setColor(SHADOW);
        g.fillRoundRect(19,15,37,32,12,12);
        g.setColor(WHITE);
        g.drawPolyline(new int[]{29,37,45,44,40,40,34,34,30,30},new int[]{30,23,30,38,38,33,33,38,38,30},10);
        text(g,ru?"Режим N":"Mode N",107,36,16,WHITE);
        g.drawLine(157,24,157,38);
        text(g,m.onGround() ? (ru?"На земле":"On ground") : (ru?"В полёте":"In flight"),215,36,15,WHITE);
        g.setColor(INK);
        g.fillOval(653,14,34,34);
        g.setStroke(new BasicStroke(3));
        g.setColor(quality>35 ? MINT : RED);
        g.drawArc(655,16,30,30,90,-quality*360/100);
        text(g,Integer.toString(quality),670,35,11,WHITE);
        text(g,fmt("%02d:%02d",ticks/1200,ticks/20%60),724,36,16,WHITE);
        for(int i=0;i<5;i++){
            g.setColor(i*20 < quality ? WHITE : SHADOW);
            g.fillRoundRect(765+i*5,36-i*3,3,4+i*3,2,2);
        }
        text(g,"RC",806,36,13,WHITE);
        g.setColor(RED);
        g.fillOval(828,23,16,16);
        text(g,"!",836,36,14,WHITE);
        text(g,"GPS",879,36,14,WHITE);
        for(int i=0;i<3;i++) g.fillOval(915+i*6,29,4,4);

        // Left camera tools and the optical zoom rail.
        g.setStroke(new BasicStroke(2,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        for (int y:new int[]{177,229,281}) {
            g.setColor(new Color(10,16,22,105));
            g.fillRoundRect(19,y-17,37,34,10,10);
        }
        text(g,lastIr?"IR":"RGB",37,182,13,lastIr?YELLOW:WHITE);
        g.drawRoundRect(28,220,18,18,4,4);
        g.drawOval(34,226,6,6);
        g.drawArc(28,278,18,9,180,180);
        g.drawLine(37,271,37,282);
        g.drawLine(33,278,37,282);
        g.drawLine(41,278,37,282);
        int zx=837;
        g.setColor(INK);
        g.fillRoundRect(zx-17,169,34,157,9,9);
        text(g,"+",zx,192,21,WHITE);
        text(g,"−",zx,318,21,WHITE);
        for (int i=0; i<=14; i++) {
            g.setColor(new Color(255,255,255,i%2==0?160:85));
            g.fillRect(zx-10,203+i*6,i%2==0?20:13,1);
        }
        int zy = 287-Math.round((lastZoom-1)*12);
        g.setColor(WHITE);
        g.fillRoundRect(zx-21,zy-14,42,29,5,5);
        g.setColor(Color.DARK_GRAY);
        g.setFont(SMALL.deriveFont(10f));
        g.drawString("Zoom",zx-15,zy-3);
        g.drawString(fmt("%.1fx",lastZoom),zx-12,zy+10);
        int rx=900;
        g.setColor(SHADOW);
        g.fillOval(rx-24,224,48,48);
        g.setColor(WHITE);
        g.drawOval(rx-23,225,46,46);
        g.fillRoundRect(rx-11,187,15,13,3,3);
        g.fillPolygon(new int[]{rx+6,rx+13,rx+13,rx+6},new int[]{191,187,200,196},4);
        g.drawOval(rx-16,293,32,32);
        g.setColor(INK);
        g.drawOval(rx-14,295,28,28);
        g.setColor(RED);
        g.fillRoundRect(rx-10,238,20,20,5,5);

        // Small fine reticle, with an unobstructed aim point.
        g.setColor(new Color(0,0,0,115));
        g.fillOval(W/2-3,H/2-3,6,6);
        g.setColor(new Color(255,255,255,210));
        g.fillOval(W/2-2,H/2-2,4,4);
        for(int s:new int[]{-1,1}){
            g.drawLine(W/2+s*7,H/2,W/2+s*13,H/2);
            g.drawLine(W/2,H/2+s*7,W/2,H/2+s*13);
        }

        int x=473,y=428;
        compass(g,x,y,heading,Math.atan2(delta.x,-delta.z));
        for(int side:new int[]{-1,1}){
            int bx=x+side*79;
            g.setColor(SHADOW);
            g.fillRoundRect(bx-3,y-32,6,65,4,4);
            g.setColor(WHITE);
            g.drawLine(bx-3,y,bx+3,y);
            double marker = side<0 ? m.noseAngle()/90.0 : -motion.y/0.24;
            g.setColor(side<0?CYAN:MINT);
            g.fillRoundRect(bx-5,y+(int)(Mth.clamp(marker,-1,1)*29)-2,10,5,4,4);
        }
        text(g,fmt("CAM  %+.0f°",-m.noseAngle()),331,405,14,WHITE);
        text(g,"SPD",296,429,11,MINT);
        text(g,"m/s",296,441,11,MINT);
        text(g,fmt("%04.1f",motion.horizontalDistance()*20),350,440,28,MINT);
        text(g,fmt("%+.1f  VS",motion.y*20),610,405,14,WHITE);
        text(g,fmt("%05.1f",Math.abs(delta.y)<0.05 ? 0 : -delta.y),606,440,28,MINT);
        text(g,"ALT",672,429,11,MINT);
        text(g,"m",672,441,11,MINT);
        text(g,fmt("Y  %.1f",m.getY()),610,465,13,WHITE);
        text(g,fmt("D %.0f m",distance),392,501,13,WHITE);
        text(g,fmt("H %.0f m",delta.horizontalDistance()),553,501,13,YELLOW);
        text(g,ru?"КАМЕРА":"CAMERA",742,480,12,WHITE);
        text(g,lastIr?"IR":"RGB",742,500,15,WHITE);
        text(g,"FPS",819,480,12,WHITE);
        text(g,Integer.toString(mc.getFps()),819,500,15,WHITE);
        text(g,"EV",874,480,12,YELLOW);
        text(g,"0.0",874,500,15,YELLOW);
        g.setColor(INK);
        g.fillRoundRect(897,478,44,20,4,4);
        text(g,"AUTO",919,492,11,WHITE);
    }

    private static void compass(Graphics2D g,int x,int y,int heading,double home) {
        var base=g.getTransform();
        g.translate(x,y);
        g.setColor(new Color(16,18,22,220));
        g.fillOval(-64,-64,128,128);
        g.setColor(new Color(255,255,255,35));
        g.setStroke(new BasicStroke(1));
        for (int r:new int[]{21,36,50,63}) g.drawOval(-r,-r,r*2,r*2);
        AffineTransform upright=g.getTransform();
        g.rotate(-Math.toRadians(heading));
        for(int i=0;i<72;i++){
            if(i%6==0){
                String v=i%18==0 ? "NESW".substring(i/18,i/18+1) : Integer.toString(i/2);
                text(g,v,0,-51,i%18==0?12:9,WHITE);
            } else {
                g.setColor(new Color(255,255,255,110));
                g.drawLine(0,-62,0,i%3==0?-57:-60);
            }
            g.rotate(Math.PI/36);
        }
        g.setTransform(upright);
        double h=home-Math.toRadians(heading);
        int dx=(int)(45*Math.sin(h)),dy=(int)(-45*Math.cos(h));
        g.setColor(YELLOW);
        g.drawOval(dx-7,dy-7,14,14);
        text(g,"H",dx,dy+4,10,YELLOW);
        g.setColor(WHITE);
        Path2D arrow=new Path2D.Float();
        arrow.moveTo(0,-11); arrow.lineTo(8,7); arrow.lineTo(0,4); arrow.lineTo(-8,7); arrow.closePath();
        g.fill(arrow);
        text(g,"APAS",0,23,10,WHITE);
        text(g,fmt("%03d°",heading),0,-74,15,MINT);
        g.setColor(MINT);
        g.fillRect(-1,-69,3,9);
        g.setTransform(base);
    }
}
