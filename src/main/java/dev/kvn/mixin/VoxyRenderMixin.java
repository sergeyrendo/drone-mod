package dev.kvn.mixin;

import dev.kvn.client.VoxyView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.llamalad7.mixinextras.sugar.Local;

@Mixin(LevelRenderer.class)
abstract class VoxyRenderMixin {
    @Inject(method="renderEntity",at=@At("HEAD"),cancellable=true)
    private void kvn$skipDuplicate(CallbackInfo ci,@Local(argsOnly=true) Entity entity) {
        if (VoxyView.separate(entity,Minecraft.getInstance().gameRenderer.getMainCamera().getPosition())) ci.cancel();
    }
}
