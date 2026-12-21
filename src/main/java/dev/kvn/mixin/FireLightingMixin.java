package dev.kvn.mixin;

import dev.kvn.client.Display;
import dev.kvn.client.FireDetail;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.player.firesystem.client.FireLighting;

import java.util.List;

@Mixin(value = FireLighting.class, remap = false)
abstract class FireLightingMixin {
    // The light pass copies the *main* framebuffer. A drone renders to a different one.
    @Inject(method = "render0", at = @At("HEAD"), cancellable = true)
    private static void kvn$mainViewOnly(CallbackInfo ci) {
        if (Display.capturing()) ci.cancel();
    }

    @Inject(method = "gather", at = @At("RETURN"), cancellable = true)
    private static void kvn$nearLights(Vec3 camera, float partial, CallbackInfoReturnable<List<FireLighting.Light>> ci) {
        var lights = ci.getReturnValue();
        if (lights.isEmpty()) return;
        int count = Math.min(lights.size(), FireDetail.budget(Minecraft.getInstance().options.particles().get(), 6));
        for (int i = 0; i < count; i++) {
            var light = lights.get(i);
            float fade = FireDetail.fade(light.pos().distanceToSqr(camera), 64);
            if (fade == 0) {
                count = i;
                break;
            }
            lights.set(i, new FireLighting.Light(light.pos(), Math.min(4.5f,light.energy()*1.28f)*fade,
                    Math.min(20f,light.radius()*1.12f)));
        }
        if (count < lights.size()) ci.setReturnValue(lights.subList(0, count));
    }

    // Flicker can move the centroid across an eight-block grid boundary every
    // frame. Reuse the current 96x48x96 volume for small centre changes.
    @Redirect(method = "render0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/core/BlockPos;equals(Ljava/lang/Object;)Z"))
    private static boolean kvn$stableGrid(BlockPos wanted, Object existing) {
        return existing instanceof BlockPos origin && FireDetail.keepShadowGrid(
                wanted.getX()-origin.getX(),wanted.getY()-origin.getY(),wanted.getZ()-origin.getZ());
    }

    // Refresh two 96x96 shadow layers per tick. Initial grid creation remains intact.
    @ModifyConstant(method = "render0", constant = @Constant(intValue = 6))
    private static int kvn$shadowUpdates(int original) {
        return 2;
    }
}
