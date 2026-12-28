package dev.kvn.mixin;

import dev.kvn.client.FireScorch;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sodium's terrain compiler owns the brightness array. Keep its values intact. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false)
abstract class SodiumScorchMixin {
    @Unique private BlockPos kvn$pos;
    @Unique private SodiumQuadAccess kvn$quad;
    @Unique private final float[] kvn$light = new float[4];

    @Inject(method = "renderModel(Lnet/minecraft/client/resources/model/BakedModel;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)V",
            at = @At("HEAD"), require = 0)
    private void kvn$block(BakedModel model, BlockState state, BlockPos pos, BlockPos origin, CallbackInfo ci) {
        kvn$pos = FireScorch.nearby(pos) ? pos : null;
    }

    @Inject(method="processQuad",at=@At("HEAD"),require=0)
    private void kvn$quadVertices(@Coerce Object quad,CallbackInfo ci) {
        kvn$quad=quad instanceof SodiumQuadAccess access ? access : null;
    }

    @ModifyArg(method = "processQuad", index = 1, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/compile/pipeline/BlockRenderer;bufferQuad(Lnet/caffeinemc/mods/sodium/client/render/frapi/mesh/MutableQuadViewImpl;[FLnet/caffeinemc/mods/sodium/client/render/chunk/terrain/material/Material;)V"))
    private float[] kvn$tint(float[] light) {
        if (kvn$pos==null || kvn$quad==null) return light;
        for (int i=0;i<4;i++) kvn$light[i]=light[i]*FireScorch.shade(kvn$pos,
                kvn$quad.kvn$x(i),kvn$quad.kvn$y(i),kvn$quad.kvn$z(i));
        return kvn$light;
    }
}
