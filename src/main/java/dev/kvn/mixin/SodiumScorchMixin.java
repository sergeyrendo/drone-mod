package dev.kvn.mixin;

import dev.kvn.client.FireScorch;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sodium's terrain compiler owns the brightness array. Keep its values intact. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false)
abstract class SodiumScorchMixin {
    @Unique private float kvn$shade = 1;
    @Unique private final float[] kvn$light = new float[4];

    @Inject(method = "renderModel(Lnet/minecraft/client/resources/model/BakedModel;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)V",
            at = @At("HEAD"), require = 0)
    private void kvn$block(BakedModel model, BlockState state, BlockPos pos, BlockPos origin, CallbackInfo ci) {
        kvn$shade = FireScorch.shade(pos);
    }

    @ModifyArg(method = "processQuad", index = 1, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/compile/pipeline/BlockRenderer;bufferQuad(Lnet/caffeinemc/mods/sodium/client/render/frapi/mesh/MutableQuadViewImpl;[FLnet/caffeinemc/mods/sodium/client/render/chunk/terrain/material/Material;)V"))
    private float[] kvn$tint(float[] light) {
        if (kvn$shade >= 1) return light;
        for (int i=0; i<4; i++) kvn$light[i] = light[i] * kvn$shade;
        return kvn$light;
    }
}
