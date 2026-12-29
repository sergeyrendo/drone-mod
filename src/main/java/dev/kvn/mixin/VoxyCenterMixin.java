package dev.kvn.mixin;

import dev.kvn.client.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(targets="me.cortex.voxy.client.core.rendering.RenderDistanceTracker",remap=false)
abstract class VoxyCenterMixin {
    // One streaming ring serves both views. Don't move it back to the pilot
    // every other pass. Actual render matrices stay local to each camera.
    @ModifyVariable(method="setCenterAndProcess(DD)Z",at=@At("HEAD"),argsOnly=true,ordinal=0,require=0)
    private double kvn$centerX(double x) {
        var eye=Display.streamingEye();
        return eye==null ? x : eye.x;
    }

    @ModifyVariable(method="setCenterAndProcess(DD)Z",at=@At("HEAD"),argsOnly=true,ordinal=1,require=0)
    private double kvn$centerZ(double z) {
        var eye=Display.streamingEye();
        return eye==null ? z : eye.z;
    }
}
