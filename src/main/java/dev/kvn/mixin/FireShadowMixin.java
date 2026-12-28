package dev.kvn.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.kvn.client.FireHeat;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderDispatcher.class)
abstract class FireShadowMixin {
    @Inject(method="renderShadow",at=@At("HEAD"),cancellable=true)
    private static void kvn$litShadow(CallbackInfo ci,@Local(argsOnly=true) Entity e) {
        if (FireHeat.casts(e)) ci.cancel();
    }
}
