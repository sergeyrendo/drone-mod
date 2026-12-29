package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.IntBuffer;
import java.util.function.Consumer;

/** Transparent camera instruments in a texture independent of Minecraft's GUI scale. */
final class InstrumentPanel {
    private final ResourceLocation id;
    private final int width, height, density;
    private final BufferedImage image;
    private final IntBuffer pixels;
    private DynamicTexture texture;

    InstrumentPanel(String name, int width, int height) {
        this(name,width,height,1);
    }

    InstrumentPanel(String name, int width, int height, int density) {
        this.density=density;
        width*=density;
        height*=density;
        this.width = width;
        this.height = height;
        id = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, name + "/instruments");
        image = new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        pixels = BufferUtils.createIntBuffer(width*height);
    }

    void draw(GuiGraphics gui, boolean changed, Consumer<Graphics2D> paint) {
        if (texture == null) {
            texture = new DynamicTexture(width,height,true);
            Minecraft.getInstance().getTextureManager().register(id,texture);
            texture.setFilter(true,false);
            changed = true;
        }
        if (changed) {
            Graphics2D g = image.createGraphics();
            try {
                g.setComposite(AlphaComposite.Clear);
                g.fillRect(0,0,width,height);
                g.setComposite(AlphaComposite.SrcOver);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setStroke(new BasicStroke(1.7f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                g.scale(density,density);
                paint.accept(g);
            } finally { g.dispose(); }
            pixels.clear();
            pixels.put(((DataBufferInt)image.getRaster().getDataBuffer()).getData()).flip();
            RenderSystem.bindTexture(texture.getId());
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH,0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS,0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS,0);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,width,height,GL12.GL_BGRA,GL11.GL_UNSIGNED_BYTE,pixels);
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (density>1) {
            gui.pose().pushPose();
            gui.pose().scale(1f/density,1f/density,1);
        }
        gui.blit(id,0,0,0f,0f,width,height,width,height);
        if (density>1) gui.pose().popPose();
    }
}
