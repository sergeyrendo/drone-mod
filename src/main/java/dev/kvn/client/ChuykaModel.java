package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.Chuyka;
import dev.kvn.ChuykaScan;
import dev.kvn.Drone;
import dev.kvn.FlightControl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

public final class ChuykaModel {
    static final int W = 640, H = 480;
    private static final int CYAN = 0xff4ce3ec, GOLD = 0xffffc45c, GREEN = 0xff68f3a5;
    private static final String[] BANDS = {"1.2", "3.3", "5.8"};
    private static Chuyka.Reading signal;
    private static boolean close;
    private static int lift, previousLift, pulses, delay;

    public static void receive(Chuyka.Reading reading) {
        signal = reading;
        if (reading.pulses() > 0) {
            pulses = reading.pulses();
            delay = 0;
        }
    }

    static void reset() {
        signal = null;
        close = false;
        lift = previousLift = pulses = delay = 0;
    }

    static void use(boolean toggleMode) {
        if (toggleMode) {
            FlightControl.tune(Chuyka.Tuning.TOGGLE);
            close = true;
        } else close = !close;
    }

    static boolean raised() {
        var mc = Minecraft.getInstance();
        return close && mc.options.getCameraType().isFirstPerson() && mc.player != null
                && mc.player.getMainHandItem().getItem() instanceof Chuyka;
    }

    static boolean canTune() { return raised() && signal != null && signal.manual(); }

    static void tick(Minecraft mc) {
        if (mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()
                || !(mc.player.getMainHandItem().getItem() instanceof Chuyka)
                || mc.player.getVehicle() instanceof dev.kvn.SkyRanger) {
            reset();
            return;
        }
        if (mc.isPaused()) return;
        previousLift = lift;
        lift = Mth.clamp(lift + (close ? 1 : -1), 0, 6);
        if (delay > 0) delay--;
        if (pulses > 0 && delay == 0) {
            mc.player.playSound(SoundEvents.NOTE_BLOCK_BIT.value(), 0.55f, 1.7f);
            pulses--;
            delay = 5;
        }
    }

    static Drone camera(Minecraft mc) {
        if (signal == null || signal.target() < 0) return null;
        return mc.level.getEntity(signal.target()) instanceof Drone drone && drone.analogVideo() ? drone : null;
    }

    static void firstPerson(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light, float partial) {
        float t = Mth.lerp(partial, previousLift, lift) / 6f;
        t = t * t * (3 - 2 * t);
        var projection = RenderSystem.getProjectionMatrix();
        float depth = 0.76f, x = depth / projection.m00(), y = depth / projection.m11();
        float normal = Math.min(1.5f * y, 2.1f * x);
        float zoom = Math.min(1.76f * x / (3.68f/16), 1.55f * y / (2.76f/16));
        float size = Mth.lerp(t, normal, zoom);
        // Keep the glass on the same depth plane while bringing the lower screen to eye level.
        pose.translate(0, Mth.lerp(t, 0.025f*y, zoom*(8-2.035f)/16),
                -depth - size*0.92f/16);
        pose.scale(size, size, size);
        render(stack, pose, buffers, light);
        float grip = Mth.lerp(t, 0.182f, 0.22f);
        Grip.arm(pose, buffers, light, false, -grip, -0.27f, -0.025f);
        Grip.arm(pose, buffers, light, true, grip, -0.27f, -0.025f);
    }

    static void render(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light) {
        var mc = Minecraft.getInstance();
        mc.getItemRenderer().renderStatic(stack, ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY,
                pose, buffers, mc.level, 0);
        if (!Display.onReceiver(stack)) return;
        Display.drawRadio(pose, buffers);
        pose.pushPose();
        pose.translate(0, -0.5, 0);
        pose.scale(1f/16, 1f/16, 1f/16);
        var v = buffers.getBuffer(RenderType.textBackground());
        var matrix = pose.last().pose();
        rect(v, matrix, -0.68f, 6.405f, 0.68f, 7.07f, 0.906f, 0xff06141d);
        int cursor = cursor();
        for (int i = 0; i < ChuykaScan.CHANNELS; i++) {
            float left = -0.643f + i*0.047f;
            float height = strength(i) * 0.0047f;
            int color = i == cursor ? GOLD : height > 0 ? CYAN : 0xff20505a;
            rect(v, matrix, left, 6.48f, left+0.037f, 6.51f+height, 0.912f, color);
        }
        for (int i = 0; i < ChuykaScan.BANDS; i++) {
            float left = -0.646f + i*0.423f;
            rect(v, matrix, left, 6.995f, left+0.39f, 7.035f, 0.912f,
                    i == ChuykaScan.band(cursor) ? GOLD : 0xff1a5363);
        }
        boolean locked = signal != null && signal.target() >= 0;
        rect(v, matrix, 1.305f, 4.42f, 1.515f, 4.63f, 0.716f, locked ? GREEN : 0xff134238);
        rect(v, matrix, 1.63f, 4.42f, 1.84f, 4.63f, 0.716f, delay >= 3 ? 0xffff4832 : 0xff431d28);
        pose.popPose();
    }

    private static void rect(VertexConsumer v, Matrix4f m, float x, float y, float r, float top, float z, int color) {
        v.vertex(m,x,y,z).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
        v.vertex(m,r,y,z).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
        v.vertex(m,r,top,z).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
        v.vertex(m,x,top,z).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
    }

    private static int strength(int i) { return signal == null ? 0 : signal.levels()[i]; }

    private static int cursor() {
        if (signal == null) return 0;
        if (signal.manual()) return signal.channel();
        long age = Math.max(0, Minecraft.getInstance().level.getGameTime() - signal.start());
        return ChuykaScan.sweep(age)*ChuykaScan.PER_BAND
                + (int)(age % ChuykaScan.BAND_TICKS)*ChuykaScan.PER_BAND / ChuykaScan.BAND_TICKS;
    }

    // The camera is already in the 4:3 framebuffer. Keep flight controls and pilot HUD off this feed.
    static void draw(GuiGraphics g, boolean live) {
        var font = Minecraft.getInstance().font;
        int cursor = cursor();
        boolean manual = signal != null && signal.manual();
        int tuned = signal == null ? -1 : signal.channel();
        int band = ChuykaScan.band(tuned >= 0 ? tuned : cursor);
        int first = band * ChuykaScan.PER_BAND;
        String frequency = tuned >= 0 ? Integer.toString(ChuykaScan.frequency(tuned))
                : ChuykaScan.frequency(first) + "-" + ChuykaScan.frequency(first + ChuykaScan.PER_BAND - 1);
        g.pose().pushPose();
        g.pose().scale(4,4,1);
        if (!live) g.fill(0,0,160,120,0xff07151e);
        g.fill(0,0,160,15,0xd5041018);
        g.fill(4,2,33,13,manual ? GOLD : CYAN);
        String mode = manual ? "VRX" : "AUTO";
        g.drawString(font,mode,19-font.width(mode)/2,4,0xff09212b,false);
        g.drawString(font,frequency + " MHz",39,4,0xffe6f4fb,false);
        int power = tuned < 0 ? 0 : strength(tuned);
        for (int i=0; i<5; i++) {
            g.fill(135+i*4,10-i*2,138+i*4,12,power > i*20 ? GREEN : 0xff375361);
        }
        if (!live) {
            var title = Component.translatable(signal != null && signal.target() >= 0 ? "kvn.chuyka.sync"
                    : manual ? "kvn.chuyka.empty" : "kvn.chuyka.scan");
            g.drawCenteredString(font,title,80,26,manual ? GOLD : CYAN);
            for (int i=0; i<3; i++) {
                int x = 6+i*50;
                g.fill(x,46,x+47,92,0xff0e2632);
                for (int y=50; y<92; y+=10) g.fill(x,y,x+47,y+1,0xff1a3b46);
                g.drawCenteredString(font,BANDS[i],x+23,99,i == band ? GOLD : 0xff85baca);
            }
        } else {
            g.fill(0,104,160,120,0xb0041018);
            g.drawString(font,BANDS[band]+" GHz",6,108,GREEN,false);
            String percent = power+"%";
            g.drawString(font,percent,154-font.width(percent),108,0xffe6f4fb,false);
        }
        for (int i=0; i<ChuykaScan.CHANNELS; i++) {
            int x = live ? 55 + i*2 + ChuykaScan.band(i)*3 : 8 + i*5 + ChuykaScan.band(i)*5;
            int bottom = live ? 116 : 90;
            int h = 1 + strength(i)*(live ? 9 : 41)/100;
            int color = i == tuned ? GREEN : i == cursor ? GOLD : strength(i) > 0 ? CYAN : 0xff356274;
            g.fill(x,bottom-h,x+(live ? 1 : 3),bottom,color);
            if (!live && i == cursor) g.fill(x,46,x+3,88,0x88ffc45c);
        }
        g.pose().popPose();
    }
}
