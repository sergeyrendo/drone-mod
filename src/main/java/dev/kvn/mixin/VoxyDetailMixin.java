package dev.kvn.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.kvn.client.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Keep fine terrain meshes longer on the video pass without writing Voxy's settings. */
@Pseudo
@Mixin(targets="me.cortex.voxy.client.core.rendering.hierachical.HierarchicalOcclusionTraverser",remap=false)
abstract class VoxyDetailMixin {
    @ModifyExpressionValue(method="uploadUniform",at=@At(value="FIELD",
            target="Lme/cortex/voxy/client/config/VoxyConfig;subDivisionSize:F"),require=0)
    private float kvn$detail(float pixels) {
        return Math.min(pixels,Display.capturing() ? 20f : 32f);
    }
}
