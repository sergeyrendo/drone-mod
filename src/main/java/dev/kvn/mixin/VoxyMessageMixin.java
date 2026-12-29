package dev.kvn.mixin;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Voxy already logged this duplicate request before posting its action-bar copy. */
@Mixin(LocalPlayer.class)
abstract class VoxyMessageMixin {
    @Inject(method="displayClientMessage",at=@At("HEAD"),cancellable=true)
    private void kvn$skipDuplicateRequest(Component message, boolean overlay, CallbackInfo ci) {
        if (!overlay) return;
        String text=message.getString();
        if (text.startsWith("[me.") && text.contains(".NodeManager]: Tried processing request for pos: ")
                && text.endsWith(" but its type was a request, ignoring!")) ci.cancel();
    }
}
