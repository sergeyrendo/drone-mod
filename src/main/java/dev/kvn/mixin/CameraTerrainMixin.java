package dev.kvn.mixin;

import dev.kvn.client.Display;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

// Vanilla centres the terrain mesh on the player even when rendering from a different camera.
@Mixin(value = LevelRenderer.class, remap = false)
abstract class CameraTerrainMixin {
    // Both passes share the render queue. A second cull from the distant pilot
    // would discard the visible chunks selected by the drone every frame.
    @Inject(method = {"setupRender", "m_194338_"}, at = @At("HEAD"), cancellable = true)
    private void kvn$keepView(Camera camera, Frustum frustum, boolean captured, boolean spectator, CallbackInfo ci) {
        var drone = Display.remoteCamera();
        if (drone != null && camera.getEntity() != drone && camera.getPosition().distanceToSqr(drone.position()) > 48 * 48) {
            ci.cancel();
        }
    }

    @ModifyVariable(method = {"setupRender", "m_194338_"}, at = @At("STORE"), ordinal = 0)
    private double kvn$cameraX(double x) {
        var camera = Display.remoteCamera();
        return camera == null ? x : camera.getX();
    }

    @ModifyVariable(method = {"setupRender", "m_194338_"}, at = @At("STORE"), ordinal = 2)
    private double kvn$cameraZ(double z) {
        var camera = Display.remoteCamera();
        return camera == null ? z : camera.getZ();
    }
}
