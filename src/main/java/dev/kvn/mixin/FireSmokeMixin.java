package dev.kvn.mixin;

import dev.kvn.client.FireDetail;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import ru.player.firesystem.client.particle.FireSmokeParticle;

@Mixin(value = FireSmokeParticle.class, remap = false)
abstract class FireSmokeMixin {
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
