package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.kvn.Hornet;
import dev.kvn.KvnMod;
import dev.kvn.SkyRanger;
import dev.kvn.WingVariant;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static dev.kvn.client.HornetHud.H;
import static dev.kvn.client.HornetHud.W;

/** Common laptop selection overlay. Keep Hornet's instrument panel visible. */
final class WingHud {
    private static final ResourceLocation RETICLE = texture("wing_reticle");
    private static final ResourceLocation LOCK = texture("wing_lock");
    private static final ResourceLocation CORNERS = texture("wing_target");
    private static final InstrumentPanel AUTO_LOCK = new InstrumentPanel("wing", 152, 28);
    private static final Font FONT = new Font(Font.MONOSPACED, Font.BOLD, 16);
    private static final List<Integer> visible = new ArrayList<>();
    private static final int BOX = 20;
    // Scale the 224 px square in the 1686 x 933 artwork by height on both axes.
    private static final int FRAME_HALF = Math.round(H * 112f / 933f);

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "textures/gui/" + name + ".png");
    }

    // Keep only IDs between ticks. Reproject moving contacts every frame using the displayed camera.
    private static void scan(Hornet craft) {
        visible.clear();
        for (var entity : Minecraft.getInstance().level.entitiesForRendering()) {
            if (!(entity instanceof SkyRanger sky) || sky.distanceToSqr(craft) > Hornet.LOCK_RANGE * Hornet.LOCK_RANGE) continue;
            Point p = HornetHud.project(Hornet.targetCenter(sky));
            if (onScreen(p) && craft.canLock(sky)) visible.add(sky.getId());
        }
    }

    private static boolean onScreen(Point p) {
        return p != null && p.x >= 0 && p.x < W && p.y >= 0 && p.y < H;
    }

    private static Point marker(SkyRanger sky, float partial) {
        Vec3 center = Hornet.targetCenter(sky).add(sky.getPosition(partial).subtract(sky.position()));
        return HornetHud.project(center);
    }

    private static void drawFrame(GuiGraphics gui, int x, int y) {
        gui.blit(CORNERS, x - FRAME_HALF, y - FRAME_HALF, 2 * FRAME_HALF, 2 * FRAME_HALF,
                726f, 351f, 224, 224, 1686, 933);
    }

    static int draw(GuiGraphics gui, Hornet craft, boolean changed, int mouseX, int mouseY) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        var controls = DroneInput.wingControls(craft);
        boolean observing = controls != null && controls.observing();
        boolean hornet = craft.variant() == WingVariant.HORNET;
        var marked = DroneInput.markedPoint(craft);
        var target = observing ? null : craft.lockedTarget();
        float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        int hovered = -1;
        if (target != null) {
            // Separate the banner so it stays legible on a small laptop display.
            if (!hornet) gui.blit(LOCK,0,41,W,H-41,0f,90f,1918,990,1920,1080);
            gui.blit(LOCK,W/2-92,16,184,36,831f,31f,256,50,1920,1080);
            Point p = marker(target, partial);
            if (onScreen(p)) {
                drawFrame(gui, p.x, p.y);
                if (Math.abs(mouseX-p.x) <= FRAME_HALF && Math.abs(mouseY-p.y) <= FRAME_HALF)
                    hovered = target.getId();
            }
        } else {
            if (!hornet) gui.blit(RETICLE,0,0,W,H,0f,0f,1228,650,1242,672);
            if (!hornet || observing) drawFrame(gui, W/2, H/2);
            Vec3 point = observing ? null : craft.waypoint();
            Point course = point == null ? null : HornetHud.project(point);
            if (onScreen(course)) {
                if (hornet) HornetHud.lock(gui,course.x,course.y);
                gui.renderOutline(course.x-5,course.y-5,11,11,0xdf161616);
                gui.renderOutline(course.x-4,course.y-4,9,9,0xffffffff);
            }
            if (changed) scan(craft);
            double nearest = Double.POSITIVE_INFINITY;
            for (int id : visible) {
                if (!(craft.level().getEntity(id) instanceof SkyRanger sky) || !sky.isAlive()) continue;
                Point p = marker(sky, partial);
                if (!onScreen(p)) continue;
                boolean inside = Math.abs(mouseX-p.x) <= BOX && Math.abs(mouseY-p.y) <= BOX;
                if (inside && p.distanceSq(mouseX,mouseY) < nearest) {
                    nearest = p.distanceSq(mouseX,mouseY);
                    hovered = id;
                }
                gui.renderOutline(p.x-BOX,p.y-BOX,2*BOX+1,2*BOX+1,0xffa40f0f);
                gui.renderOutline(p.x-BOX+1,p.y-BOX+1,2*BOX-1,2*BOX-1,inside ? 0xffffffff : 0xffff2727);
            }
        }
        if (marked != null) {
            Vec3 focus = marked.focus(craft, partial);
            Point p = focus == null ? null : HornetHud.project(focus);
            if (onScreen(p)) {
                gui.renderOutline(p.x-12,p.y-12,25,25,0xff21190a);
                gui.renderOutline(p.x-11,p.y-11,23,23,0xffffd760);
                gui.renderOutline(p.x-10,p.y-10,21,21,0xffffd760);
            }
        }
        gui.pose().pushPose();
        if (hornet) gui.pose().translate(0,50,0);
        status(gui, observing, marked != null, !observing && craft.waypoint() != null);
        gui.pose().popPose();
        if (hornet) return hovered;
        gui.pose().pushPose();
        gui.pose().translate(W-184,H-37,0);
        AUTO_LOCK.draw(gui,false,WingHud::autoLock);
        gui.pose().popPose();
        return hovered;
    }

    private static void status(GuiGraphics gui, boolean observing, boolean marked, boolean attacking) {
        float zoom = DroneInput.zoom();
        if (!observing && !marked && !attacking && !DroneInput.thermal() && zoom == 1) return;
        var line = Component.empty();
        if (observing) line.append(Component.translatable("hud.kvn.wing.observe")).append("   ");
        else if (attacking) line.append(Component.translatable("hud.kvn.wing.attack")).append("   ");
        if (marked) line.append(Component.translatable("hud.kvn.wing.mark", DroneInput.ATTACK.getTranslatedKeyMessage())).append("   ");
        if (DroneInput.thermal()) line.append("IR   ");
        line.append((zoom == (int) zoom ? Integer.toString((int) zoom) : Float.toString(zoom)) + "×");
        gui.pose().pushPose();
        gui.pose().scale(1.7f, 1.7f, 1);
        gui.drawString(Minecraft.getInstance().font, line, 13, 14, marked ? 0xffffd760 : 0xffffffff, true);
        gui.pose().popPose();
    }

    private static void autoLock(Graphics2D g) {
        String text = "АВТОЗАХВАТ";
        g.setFont(FONT);
        g.setColor(new Color(10,14,9,158));
        g.fillRoundRect(1,1,150,26,6,6);
        g.setColor(new Color(255,255,255,172));
        g.drawRoundRect(1,1,150,26,6,6);
        g.setColor(Color.WHITE);
        g.drawString(text,76-g.getFontMetrics().stringWidth(text)/2,20);
    }
}
