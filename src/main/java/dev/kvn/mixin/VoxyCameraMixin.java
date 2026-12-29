package dev.kvn.mixin;

import dev.kvn.client.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Pseudo
@Mixin(targets="me.cortex.voxy.client.core.VoxyRenderSystem",remap=false)
abstract class VoxyCameraMixin {
    // Voxy removes vanilla's projection before extending the depth range.
    // The secondary lens has its own near plane, especially on FPV.
    @ModifyConstant(method="computeProjectionMat",constant=@Constant(floatValue=.05f),require=0)
    private static float kvn$videoPlane(float vanilla) {
        return Display.videoNear(vanilla);
    }
}
