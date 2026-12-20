package dev.kvn.mixin;

import dev.kvn.DroneView;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkMap.class)
abstract class ChunkWatchMixin {
    // 1.21.1 checks tracking for entity pairing as well as block and light updates.
    @Inject(method = "isChunkTracked", at = @At("RETURN"), cancellable = true)
    private void kvn$watch(ServerPlayer player, int x, int z, CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValueZ() && DroneView.tracks((ChunkMap) (Object) this, player, x, z)) {
            result.setReturnValue(true);
        }
    }
}
