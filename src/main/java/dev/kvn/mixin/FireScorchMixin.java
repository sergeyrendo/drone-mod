package dev.kvn.mixin;

import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.player.firesystem.client.ScorchRenderer;

@Mixin(value = ScorchRenderer.class, remap = false)
abstract class FireScorchMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void kvn$terrainScorch(RenderLevelStageEvent event, CallbackInfo ci) {
        // Soot is baked into terrain colours in both views. No independent cube pass.
        ci.cancel();
    }
}
