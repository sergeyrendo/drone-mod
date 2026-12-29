package dev.kvn.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.kvn.client.SkyParticles;
import dev.kvn.client.FireVolume;
import org.joml.Matrix4f;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Predicate;

@Mixin(LevelRenderer.class)
abstract class SmokeLayerMixin {
    @Unique private ParticleEngine kvn$pendingSmoke;

    // Smoke doesn't write depth, so clouds painted later would cover even
    // the nearest plumes. Defer just this sheet, once per camera.
    @ModifyArg(method="renderLevel",index=4,at=@At(value="INVOKE",
            target="Lnet/minecraft/client/particle/ParticleEngine;render(Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;Ljava/util/function/Predicate;)V"))
    private Predicate<ParticleRenderType> kvn$deferSmoke(Predicate<ParticleRenderType> include) {
        return type->{
            if (type!=SkyParticles.SMOKE) return include.test(type);
            if (include.test(type)) kvn$pendingSmoke=net.minecraft.client.Minecraft.getInstance().particleEngine;
            return false;
        };
    }

    // After clouds and the Fabulous transparency pass, with the same world
    // matrices, fog, frustum and depth test as the original camera.
    @Inject(method="renderLevel",at=@At(value="INVOKE",
            target="Lnet/minecraft/client/renderer/LevelRenderer;renderDebug(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/Camera;)V"))
    private void kvn$drawSmoke(CallbackInfo ci,@Local(argsOnly=true) DeltaTracker time,
                               @Local(argsOnly=true) Camera camera,@Local(argsOnly=true) LightTexture light,
                               @Local Frustum frustum,
                               @Local(argsOnly=true,ordinal=0) Matrix4f view,
                               @Local(argsOnly=true,ordinal=1) Matrix4f projection) {
        FireVolume.draw(camera,frustum,view,projection,time.getGameTimeDeltaPartialTick(false));
        if (kvn$pendingSmoke==null) return;
        var engine=kvn$pendingSmoke;
        kvn$pendingSmoke=null;
        engine.render(light,camera,time.getGameTimeDeltaPartialTick(false),frustum,type->type==SkyParticles.SMOKE);
    }
}
