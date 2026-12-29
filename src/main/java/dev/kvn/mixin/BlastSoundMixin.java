package dev.kvn.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.kvn.client.BlastShock;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/** Apply temporary ducking after vanilla category gains, without modifying the sliders. */
@Mixin(SoundEngine.class)
abstract class BlastSoundMixin {
    @Shadow @Final private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;
    @Shadow protected abstract float calculateVolume(SoundInstance sound);
    @Unique private boolean kvn$recovering;

    @ModifyExpressionValue(method={"play","calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F"},
            at=@At(value="INVOKE", target="Lnet/minecraft/client/sounds/SoundEngine;calculateVolume(FLnet/minecraft/sounds/SoundSource;)F"))
    private float kvn$worldVolume(float level, SoundInstance sound) {
        return BlastShock.volume(sound,level);
    }

    // Long one-shots lack a vanilla volume tick. Refresh them while muffled and
    // once more upon recovery, including when a world change resets the effect.
    @Inject(method="tickNonPaused", at=@At("HEAD"))
    private void kvn$refreshOneShots(CallbackInfo ci) {
        if (!kvn$recovering && !BlastShock.muffled()) return;
        kvn$recovering=BlastShock.muffled();
        instanceToChannel.forEach((sound,handle)->{
            if (sound instanceof TickableSoundInstance || !BlastShock.affected(sound)) return;
            float gain=calculateVolume(sound);
            handle.execute(channel->channel.setVolume(gain));
        });
    }
}
