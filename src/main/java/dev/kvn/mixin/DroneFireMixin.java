package dev.kvn.mixin;

import dev.kvn.Drone;
import dev.kvn.GeranWreck;
import dev.kvn.Grenade;
import dev.kvn.NativeFire;
import dev.kvn.TerrainUpdate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Explosion.class)
abstract class DroneFireMixin {
    @Shadow @Final private Level level;
    // Only completed server explosions. Cancelled blasts, interception
    // visuals and the client replay must never start a second fire.
    @Inject(method="finalizeExplosion",at=@At("TAIL"))
    private void kvn$igniteRim(boolean particles,CallbackInfo ci) {
        var blast=(Explosion)(Object)this;
        if (!(level instanceof ServerLevel server)) return;
        var source=blast.getDirectSourceEntity();
        if (source instanceof Drone || source instanceof Grenade || source instanceof GeranWreck)
            NativeFire.igniteImpact(server,source,blast.center());
        TerrainUpdate.afterBlast(server,blast);
    }
}
