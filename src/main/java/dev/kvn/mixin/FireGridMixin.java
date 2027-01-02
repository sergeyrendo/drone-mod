package dev.kvn.mixin;

import dev.kvn.client.FireHeat;
import dev.kvn.client.GasSpace;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class FireGridMixin {
    @Inject(method="setBlocksDirty",at=@At("HEAD"))
    private void kvn$changed(BlockPos pos,BlockState before,BlockState after,CallbackInfo ci) {
        if (before==after) return;
        FireHeat.markChanged(pos);
        GasSpace.changed(pos);
    }
}
