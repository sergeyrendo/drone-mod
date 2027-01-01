package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.kvn.KvnMod;
import dev.kvn.Mavic;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import java.io.IOException;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class MavicHud {
    static final int SENSOR_HEIGHT = 240;
    private static ShaderInstance shader;

    @SubscribeEvent
    public static void shaders(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "mavic"), DefaultVertexFormat.POSITION_TEX), s -> shader = s);
    }

    static void thermal(int texture, int heatMask, float aspect, boolean wing, boolean geran, float time) {
        RenderSystem.disableDepthTest();
        RenderSystem.disableBlend();
        RenderSystem.setShader(() -> shader);
        int height = wing ? 480 : SENSOR_HEIGHT;
        shader.safeGetUniform("SensorSize").set((float) Math.round(height * aspect), (float) height);
        shader.safeGetUniform("WingSensor").set(geran ? 2f : wing ? 1f : 0f);
        shader.safeGetUniform("SensorTime").set(time);
        RenderSystem.setShaderTexture(0, texture);
        RenderSystem.setShaderTexture(1, heatMask);
        var b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        b.addVertex(-1, -1, 0).setUv(0, 0);
        b.addVertex(1, -1, 0).setUv(1, 0);
        b.addVertex(1, 1, 0).setUv(1, 1);
        b.addVertex(-1, 1, 0).setUv(0, 1);
        BufferUploader.drawWithShader(b.buildOrThrow());
        RenderSystem.setShaderTexture(1, 0);
    }

    static void draw(GuiGraphics g, Mavic craft, int ticks, int width, int height) {
        g.pose().pushPose();
        float scale = 0.90f * Math.min(width / (float) MavicInstruments.W, height / (float) MavicInstruments.H);
        g.pose().translate((width - scale * MavicInstruments.W) / 2, (height - scale * MavicInstruments.H) / 2, 0);
        g.pose().scale(scale, scale, 1);
        XaeroDisplay.draw(g, craft);
        MavicInstruments.draw(g, craft, ticks);
        RenderSystem.disableBlend();
        g.pose().popPose();
    }
}
