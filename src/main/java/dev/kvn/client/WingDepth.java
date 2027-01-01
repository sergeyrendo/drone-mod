package dev.kvn.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import dev.kvn.Hornet;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL30;

/** One pixel of the laptop's terrain pass. Read back only on a distant click. */
final class WingDepth {
    private static TextureTarget pixel;
    private static int frame = -1;
    private static final Matrix4f projection = new Matrix4f();

    static void reset() {
        if (pixel != null) pixel.destroyBuffers();
        pixel = null;
        frame = -1;
    }

    static void invalidate() { frame = -1; }
    static boolean captured() { return frame != -1; }

    static void capture(Hornet wing, Matrix4f matrix) {
        var controls = DroneInput.wingControls(wing);
        if (controls == null || !controls.canSelect() || !VoxyView.active()) return;
        // Keep one pixel on the GPU even between presses. A tap can start and
        // finish before the next render. Read it back only for a distant click.
        var scene = Minecraft.getInstance().getMainRenderTarget();
        float mx=DroneInput.cursorX(), my=DroneInput.cursorY();
        if (controls.geran && controls.dragging()) {
            mx=controls.selectionX(mx);
            my=controls.selectionY(my);
        }
        int x = Math.clamp((int)((1 + mx) * .5f * scene.width), 0, scene.width-1);
        int y = Math.clamp((int)((1 - my) * .5f * scene.height), 0, scene.height-1);
        int read = GL30.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL30.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            if (pixel == null || pixel.isStencilEnabled() != scene.isStencilEnabled()) {
                reset();
                pixel = new TextureTarget(1,1,true,Minecraft.ON_OSX);
                if (scene.isStencilEnabled()) pixel.enableStencil();
                scene.bindWrite(true);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,scene.frameBufferId);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,pixel.frameBufferId);
            GL30.glBlitFramebuffer(x,y,x+1,y+1,0,0,1,1,GL30.GL_DEPTH_BUFFER_BIT,GL30.GL_NEAREST);
            projection.set(matrix);
            frame = wing.getId();
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);
        }
    }

    static double distance(Hornet wing, float mouseX, float mouseY) {
        if (pixel == null || frame != wing.getId() || !VoxyView.active()) return 0;
        int read = GL30.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,pixel.frameBufferId);
            float[] value = new float[1];
            GL30.glReadPixels(0,0,1,1,GL30.GL_DEPTH_COMPONENT,GL30.GL_FLOAT,value);
            return unproject(projection,value[0],mouseX,mouseY);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
        }
    }

    static double unproject(Matrix4f matrix, float depth, float mouseX, float mouseY) {
        if (!(depth > 0 && depth < 1)) return 0;
        double z = matrix.m32() / (2.0 * depth - 1 + matrix.m22());
        double x = mouseX / matrix.m00(), y = mouseY / matrix.m11();
        double distance = z * Math.sqrt(1 + x*x + y*y);
        // Voxy clamps anything past the far plane just in front of it.
        double far = matrix.m32() / (1.0 + matrix.m22());
        return z > 0 && z < far * .94 ? distance : 0;
    }
}
