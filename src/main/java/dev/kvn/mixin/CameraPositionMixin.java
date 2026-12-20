package dev.kvn.mixin;

import dev.kvn.client.SkyRangerClient;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CameraPositionMixin {
    // NeoForge posts ComputeCameraAngles before vanilla assigns the eye position.
    @Inject(method = "setup", at = @At("RETURN"))
    private void kvn$positionVehicleCamera(BlockGetter level, Entity entity, boolean detached,
                                           boolean reverse, float partialTick, CallbackInfo ci) {
        SkyRangerClient.positionCamera((Camera) (Object) this, partialTick);
    }
}
