package dev.kvn.mixin;

import dev.kvn.client.Display;
import dev.kvn.DroneView;
import net.minecraft.client.Options;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;

// Vanilla centres the terrain mesh on the player even when rendering from a different camera.
@Mixin(value = LevelRenderer.class, remap = false)
abstract class CameraTerrainMixin {
    @Inject(method = "renderLevel", at = @At("HEAD"), cancellable = true)
    private void kvn$coveredWorld(CallbackInfo ci) {
        if (!Display.coveredByLaptop((LevelRenderer)(Object)this)) return;
        // Leave an opaque bezel behind the hand pass on wide displays.
        com.mojang.blaze3d.systems.RenderSystem.clearColor(.027f,.032f,.045f,1);
        com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_COLOR_BUFFER_BIT
                | org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, net.minecraft.client.Minecraft.ON_OSX);
        ci.cancel();
    }

    @Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
    private void kvn$dirty(int x, int y, int z, boolean immediate, CallbackInfo ci) {
        if (!Display.cameraRenderer((LevelRenderer)(Object)this)) Display.updateSection(x,y,z);
    }

    // Bound the second ViewArea even on clients using a very high render distance.
    @Redirect(method = {"allChanged", "setupRender"}, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Options;getEffectiveRenderDistance()I"))
    private int kvn$distance(Options options) {
        int distance = options.getEffectiveRenderDistance();
        return Display.cameraRenderer((LevelRenderer)(Object)this) ? Math.min(distance, DroneView.RADIUS) : distance;
    }

    @ModifyVariable(method = "setupRender", at = @At("STORE"), ordinal = 0)
    private double kvn$cameraX(double x, Camera camera) {
        return Display.cameraRenderer((LevelRenderer)(Object)this) ? camera.getPosition().x : x;
    }

    @ModifyVariable(method = "setupRender", at = @At("STORE"), ordinal = 1)
    private double kvn$cameraY(double y, Camera camera) {
        return Display.cameraRenderer((LevelRenderer)(Object)this) ? camera.getPosition().y : y;
    }

    @ModifyVariable(method = "setupRender", at = @At("STORE"), ordinal = 2)
    private double kvn$cameraZ(double z, Camera camera) {
        return Display.cameraRenderer((LevelRenderer)(Object)this) ? camera.getPosition().z : z;
    }
}
