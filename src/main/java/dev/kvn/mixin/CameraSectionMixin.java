package dev.kvn.mixin;

import dev.kvn.client.Display;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ChunkRenderDispatcher.RenderChunk.class, remap = false)
abstract class CameraSectionMixin {
    @Unique private boolean kvn$video;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void kvn$init(ChunkRenderDispatcher dispatcher, int index, int x, int y, int z, CallbackInfo ci) {
        kvn$video = Display.cameraDispatcher(dispatcher);
    }

    // Vanilla defers distant meshes until all four adjacent columns are present.
    // In a moving camera that hides already received ground. Compile it now and
    // rebuild the edges through the normal neighbour notifications on arrival.
    @Inject(method = {"hasAllNeighbors", "m_112798_"}, at = @At("RETURN"), cancellable = true)
    private void kvn$showLoadedTerrain(CallbackInfoReturnable<Boolean> result) {
        if (!kvn$video || result.getReturnValueZ()) return;
        var level = Minecraft.getInstance().level;
        var origin = ((ChunkRenderDispatcher.RenderChunk)(Object)this).getOrigin();
        if (level != null && level.getChunkSource().getChunkNow(origin.getX() >> 4, origin.getZ() >> 4) != null)
            result.setReturnValue(true);
    }
}
