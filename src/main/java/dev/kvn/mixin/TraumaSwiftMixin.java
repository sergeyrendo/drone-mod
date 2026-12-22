package dev.kvn.mixin;

import dev.kvn.Swift;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Voxel Trauma 1.1.3's radial damage floor erases Swift's directional falloff.
 * Leave the original event (including its blood and injury handlers) running. */
@Pseudo
@Mixin(targets = "dev.voxeltrauma.DamageEvents", remap = false)
abstract class TraumaSwiftMixin {
    @Inject(method = "vehicleBlast(Lnet/neoforged/neoforge/event/entity/living/LivingIncomingDamageEvent;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void kvn$preserveDirectionalDamage(LivingIncomingDamageEvent event, CallbackInfo ci) {
        if (event.getSource().getDirectEntity() instanceof Swift swift && swift.directionalPayload()) ci.cancel();
        // Keep the shell's fixed direct hit while retaining the normal injury
        // and visual handlers and the radial damage floor for nearby mobs.
        if (event.getSource() instanceof dev.kvn.PantsirDamage hit && hit.direct(event.getEntity())) ci.cancel();
    }
}
