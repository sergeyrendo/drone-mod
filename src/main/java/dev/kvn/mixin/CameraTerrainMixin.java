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
    @Inject(method = {"setSectionDirty(IIIZ)V", "m_109501_(IIIZ)V"}, at = @At("HEAD"))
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

    @Redirect(method = {"m_109818_", "m_194338_"}, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Options;m_193772_()I"))
    private int kvn$mappedDistance(Options options) {
        return kvn$distance(options);
    }

    @ModifyVariable(method = {"setupRender", "m_194338_"}, at = @At("STORE"), ordinal = 0)
    private double kvn$cameraX(double x, Camera camera) {
        return Display.cameraRenderer((LevelRenderer)(Object)this) ? camera.getPosition().x : x;
    }

    @ModifyVariable(method = {"setupRender", "m_194338_"}, at = @At("STORE"), ordinal = 1)
    private double kvn$cameraY(double y, Camera camera) {
        return Display.cameraRenderer((LevelRenderer)(Object)this) ? camera.getPosition().y : y;
    }

    @ModifyVariable(method = {"setupRender", "m_194338_"}, at = @At("STORE"), ordinal = 2)
    private double kvn$cameraZ(double z, Camera camera) {
        return Display.cameraRenderer((LevelRenderer)(Object)this) ? camera.getPosition().z : z;
    }
}
