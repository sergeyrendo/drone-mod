package dev.kvn.mixin;

import dev.kvn.DroneView;
import dev.kvn.client.Display;
import org.spongepowered.asm.mixin.Mixin;
import net.minecraft.client.multiplayer.ClientChunkCache;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Reserve a second ring in vanilla's cache. Distant chunks must not evict the
// pilot's own chunk, otherwise LocalPlayer.tick stops sending input.
@Mixin(value = ClientChunkCache.Storage.class, remap = false)
abstract class CameraChunksMixin {
    @Unique private static final int KVN_SIDE = DroneView.RADIUS * 2 + 1;
    @Unique private int kvn$localSize;

    @ModifyArg(method = "<init>", at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/atomic/AtomicReferenceArray;<init>(I)V"), index = 0)
    private int kvn$extend(int length) {
        kvn$localSize = length;
        return length + KVN_SIDE * KVN_SIDE;
    }

    @Inject(method = {"inRange", "m_104500_"}, at = @At("RETURN"), cancellable = true)
    private void kvn$inRange(int x, int z, CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValueZ() && Display.remoteChunk(x, z)) result.setReturnValue(true);
    }

    @Inject(method = {"getIndex", "m_104481_"}, at = @At("HEAD"), cancellable = true)
    private void kvn$index(int x, int z, CallbackInfoReturnable<Integer> result) {
        var storage = (ClientChunkCache.Storage) (Object) this;
        if (Math.abs(x - storage.viewCenterX) > storage.chunkRadius || Math.abs(z - storage.viewCenterZ) > storage.chunkRadius) {
            result.setReturnValue(kvn$localSize + Math.floorMod(x, KVN_SIDE) + KVN_SIDE * Math.floorMod(z, KVN_SIDE));
        }
    }
}
