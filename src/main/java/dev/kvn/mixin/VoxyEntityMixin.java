package dev.kvn.mixin;

import dev.kvn.DroneView;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class VoxyEntityMixin {
    // Client chunks outside the vanilla view have TRACKED but not TICKING
    // status. Keep interpolation and contrails running for paired KVN models.
    @Inject(method="isAlwaysTicking",at=@At("HEAD"),cancellable=true)
    private void kvn$tickDistant(CallbackInfoReturnable<Boolean> result) {
        Entity self=(Entity)(Object)this;
        if (self.level().isClientSide && DroneView.distantEntity(self)) result.setReturnValue(true);
    }
}
