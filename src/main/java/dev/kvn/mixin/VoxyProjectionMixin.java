package dev.kvn.mixin;

import dev.kvn.client.VoxyView;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
abstract class VoxyProjectionMixin {
    @Inject(method="getDepthFar",at=@At("RETURN"),cancellable=true)
    private void kvn$extendProjection(CallbackInfoReturnable<Float> result) {
        if (VoxyView.active() && result.getReturnValueF()<VoxyView.FAR) result.setReturnValue((float)VoxyView.FAR);
    }
}
