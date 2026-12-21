package dev.kvn.mixin;

import dev.kvn.client.FireScorch;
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
        ci.cancel();
        // Section-layer callbacks run before LevelRenderer installs the camera
        // rotation on RenderSystem's model-view stack. They can also report
        // the player's camera while rendering a different view.
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) FireScorch.render(event);
    }
}
