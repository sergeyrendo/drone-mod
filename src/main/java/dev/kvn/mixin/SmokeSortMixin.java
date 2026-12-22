package dev.kvn.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.kvn.client.SkyParticles;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleEngine.class)
abstract class SmokeSortMixin {
    @Unique private static final ByteBufferBuilder kvn$indices=new ByteBufferBuilder(16384);

    // A puff emits several camera-facing slices. Interleave individual slices
    // across all plumes by view depth, including when looking along the trail.
    @Inject(method="render(Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;Ljava/util/function/Predicate;)V",
            at=@At(value="INVOKE",target="Lcom/mojang/blaze3d/vertex/BufferUploader;drawWithShader(Lcom/mojang/blaze3d/vertex/MeshData;)V"))
    private void kvn$sortSmoke(CallbackInfo ci,@Local(argsOnly=true) Camera camera,
                               @Local ParticleRenderType sheet,@Local MeshData mesh) {
        if (sheet==SkyParticles.SMOKE)
            mesh.sortQuads(kvn$indices,VertexSorting.byDistance(camera.getLookVector()::dot));
    }
}
