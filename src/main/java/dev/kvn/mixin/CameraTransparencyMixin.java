package dev.kvn.mixin;

import dev.kvn.client.Display;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class CameraTransparencyMixin {
    // Fabulous output shards bind targets on Minecraft.levelRenderer. Draw
    // translucent geometry directly for the separate video pass only.
    @Inject(method = "useShaderTransparency", at = @At("HEAD"), cancellable = true)
    private static void kvn$cameraTransparency(CallbackInfoReturnable<Boolean> result) {
        if (Display.capturing()) result.setReturnValue(false);
    }
}
