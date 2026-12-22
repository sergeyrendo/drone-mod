package dev.kvn.mixin;

import dev.kvn.client.FireDetail;
import dev.kvn.client.SkyParticles;
import net.minecraft.client.particle.ParticleRenderType;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.player.firesystem.client.particle.FireRenderTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.TextureSheetParticle;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import ru.player.firesystem.client.particle.FireSmokeParticle;

@Mixin(value = FireSmokeParticle.class, remap = false)
abstract class FireSmokeMixin extends TextureSheetParticle {
    @Shadow @Final private float glow;
    @Shadow @Final private double originY;

    protected FireSmokeMixin(ClientLevel level, double x, double y, double z) {
        super(level,x,y,z);
    }

    @Override public int getLightColor(float partial) {
        return FireDetail.smokeLight(super.getLightColor(partial),glow,age+partial,y-originY);
    }

    @Inject(method="getRenderType",at=@At("RETURN"),cancellable=true)
    private void kvn$sortSmoke(CallbackInfoReturnable<ParticleRenderType> result) {
        if (result.getReturnValue()==FireRenderTypes.SMOKE) result.setReturnValue(SkyParticles.SMOKE);
    }

    @ModifyConstant(method = "tick0", constant = @Constant(intValue = 1100))
    private static int kvn$tailBase(int original) { return 320; }

    @ModifyConstant(method = "tick0", constant = @Constant(intValue = 1800))
    private static int kvn$tailVariation(int original) { return 400; }

    @ModifyConstant(method = "spawn", constant = @Constant(intValue = 900))
    private static int kvn$smokeLimit(int original) {
        return FireDetail.budget(Minecraft.getInstance().options.particles().get(), 240);
    }

    // Wisps pass into a separate pool midway through their lifetime.
    @ModifyConstant(method = "tick0", constant = @Constant(intValue = 380))
    private static int kvn$wispLimit(int original) {
        return FireDetail.budget(Minecraft.getInstance().options.particles().get(), 96);
    }

    @ModifyConstant(method = "tick0", constant = @Constant(floatValue = 380f))
    private static float kvn$wispFalloff(float original) {
        return FireDetail.budget(Minecraft.getInstance().options.particles().get(), 96);
    }
}
