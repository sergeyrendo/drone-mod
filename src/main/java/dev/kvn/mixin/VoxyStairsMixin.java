package dev.kvn.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Voxy represents each projected face by a single plane. Averaging the depths of
 * two treads leaves a gap that exposes an unlit interior between adjoining stairs. */
@Pseudo
@Mixin(targets="me.cortex.voxy.client.core.model.ModelFactory",remap=false)
abstract class VoxyStairsMixin {
    @ModifyExpressionValue(method="processTextureBakeResult", require=0, at=@At(value="INVOKE",
            target="Lme/cortex/voxy/client/core/model/ModelFactory;computeModelDepth([Lme/cortex/voxy/client/core/model/ColourDepthTextureData;I)[F"))
    private float[] kvn$stairFaces(float[] depths, @Local(argsOnly=true) BlockState state) {
        if (state.getBlock() instanceof StairBlock) {
            for (int i=0;i<depths.length;i++) {
                // Keep missing faces, original textures and cutouts on the sides.
                if (depths[i]>0 && depths[i]<.5f) depths[i]=0;
            }
        }
        return depths;
    }

    // ModelFactory probes skipRendering(state, state, direction) for same-model
    // culling. Suppress the internal side walls between matching projected steps.
    @ModifyExpressionValue(method="processTextureBakeResult", require=0, at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/block/state/BlockState;skipRendering(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;)Z"))
    private boolean kvn$matchingSteps(boolean skip, @Local(argsOnly=true) BlockState state) {
        return skip || state.getBlock() instanceof StairBlock;
    }
}
