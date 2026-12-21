package dev.kvn.mixin;

import dev.kvn.client.FireDetail;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.player.firesystem.client.BlockFireClient;
import ru.player.firesystem.client.particle.AttachedFlameParticle;

/** The upstream tick orders cells nearest first. Budget before geometry and particle allocation. */
@Mixin(value = BlockFireClient.class, remap = false)
abstract class BlockFireMixin {
    @Unique private static int kvn$flames;
    @Unique private static double kvn$radius;
    @Unique private static Vec3 kvn$eye;
    @Unique private static ParticleStatus kvn$quality;

    @Inject(method = "tick0", at = @At("HEAD"))
    private static void kvn$begin(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        kvn$quality = mc.options.particles().get();
        kvn$flames = FireDetail.budget(kvn$quality, 384);
        kvn$eye = mc.gameRenderer.getMainCamera().getPosition();
        kvn$radius = Math.min(144, mc.options.getEffectiveRenderDistance() * 16);
        // Upstream returns early without retiring lights when the last fire goes out.
        if (BlockFireClient.cells().isEmpty() || mc.level == null) BlockFireClient.fireLights().clear();
    }

    @ModifyConstant(method = "tick0", constant = @Constant(doubleValue = 102400.0))
    private static double kvn$cellRadius(double original) {
        return kvn$radius * kvn$radius;
    }

    @ModifyConstant(method = "tick0", constant = @Constant(intValue = 1200))
    private static int kvn$cells(int original) {
        return FireDetail.budget(kvn$quality, 240) - 1;
    }

    @ModifyConstant(method = "tick0", constant = {@Constant(intValue = 8), @Constant(intValue = 16)})
    private static int kvn$smoke(int original) {
        return FireDetail.budget(kvn$quality, original / 2);
    }

    @Redirect(method = "tick0", require = 2, at = @At(value = "INVOKE",
            target = "Lru/player/firesystem/client/particle/AttachedFlameParticle;attachFire(ILnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;FFIF)V"))
    private static void kvn$emit(int key, Vec3 base, Vec3 footprint, Vec3 axis, Vec3 bend,
                                 float height, float heat, int count, float blaze) {
        if (kvn$flames == 0) return;
        double distance = base.distanceToSqr(kvn$eye);
        float fade = FireDetail.fade(distance, kvn$radius);
        if (fade <= 0.01f) return;
        int emit = Math.min(kvn$flames, FireDetail.tongues(count, distance));
        kvn$flames -= emit;
        AttachedFlameParticle.attachFire(key, base, footprint, axis, bend, height * fade, heat * fade, emit, blaze);
    }
}
