package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.kvn.KvnMod;
import dev.kvn.Mavic;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;

@Mod.EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class MavicHud {
    private static ShaderInstance shader;

    @SubscribeEvent
    public static void shaders(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "mavic"), DefaultVertexFormat.POSITION_TEX), s -> shader = s);
    }

    static void thermal(int texture, int heatMask, float aspect) {
        RenderSystem.disableDepthTest();
        RenderSystem.disableBlend();
        RenderSystem.setShader(() -> shader);
        shader.safeGetUniform("Aspect").set(aspect);
        RenderSystem.setShaderTexture(0, texture);
        RenderSystem.setShaderTexture(1, heatMask);
        var b = Tesselator.getInstance().getBuilder();
        b.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        b.vertex(-1, -1, 0).uv(0, 0).endVertex();
        b.vertex(1, -1, 0).uv(1, 0).endVertex();
        b.vertex(1, 1, 0).uv(1, 1).endVertex();
        b.vertex(-1, 1, 0).uv(0, 1).endVertex();
        BufferUploader.drawWithShader(b.end());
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
