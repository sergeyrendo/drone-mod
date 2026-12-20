package dev.kvn.mixin;

import dev.kvn.DroneView;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

@Mixin(value = ChunkMap.class, remap = false)
abstract class ChunkWatchMixin {
    // Forward block and light changes to pilots with a copy of this chunk.
    @Inject(method = {"getPlayers", "m_183262_"}, at = @At("RETURN"), cancellable = true)
    private void kvn$watch(ChunkPos pos, boolean border, CallbackInfoReturnable<List<ServerPlayer>> result) {
        if (!DroneView.active()) return;
        var extra = new ArrayList<ServerPlayer>();
        DroneView.watchers((ChunkMap) (Object) this, pos, extra);
        if (!extra.isEmpty()) {
            extra.removeAll(result.getReturnValue());
            extra.addAll(result.getReturnValue());
            result.setReturnValue(extra);
        }
    }
}
