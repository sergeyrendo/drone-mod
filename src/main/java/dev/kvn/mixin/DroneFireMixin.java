package dev.kvn.mixin;

import dev.kvn.Drone;
import dev.kvn.Grenade;
import dev.kvn.NativeFire;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Explosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Explosion.class)
abstract class DroneFireMixin {
    // Only completed server explosions. Cancelled blasts, interception
    // visuals and the client replay must never start a second fire.
    @Inject(method="finalizeExplosion",at=@At("TAIL"))
    private void kvn$igniteRim(boolean particles,CallbackInfo ci) {
        var blast=(Explosion)(Object)this;
        var source=blast.getDirectSourceEntity();
        if ((source instanceof Drone || source instanceof Grenade) && source.level() instanceof ServerLevel level)
            NativeFire.igniteImpact(level,source,blast.center());
    }
}
