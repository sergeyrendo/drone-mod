package dev.kvn.mixin;

import dev.kvn.client.DroneAudio;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class ExplosionShockMixin {
    @Inject(method="handleExplosion",at=@At("TAIL"))
    private void kvn$shock(ClientboundExplodePacket packet, CallbackInfo ci) {
        // Silent KVN explosions already have a dedicated client burst.
        if (packet.getPower()>0 && packet.getExplosionSound().value()!=SoundEvents.EMPTY)
            DroneAudio.shock(new Vec3(packet.getX(),packet.getY(),packet.getZ()));
    }
}
