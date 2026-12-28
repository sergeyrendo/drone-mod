package dev.kvn.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.kvn.client.SkyParticles;
import dev.kvn.client.VoxyView;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ParticleEngine.class)
abstract class SmokeSortMixin {
    @Unique private static final ByteBufferBuilder kvn$indices=new ByteBufferBuilder(16384);

    // A puff emits several camera-facing slices. Interleave individual slices
    // across all plumes by view depth, including when looking along the trail.
    @WrapOperation(method="render(Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;Ljava/util/function/Predicate;)V",
            at=@At(value="INVOKE",target="Lcom/mojang/blaze3d/vertex/BufferUploader;drawWithShader(Lcom/mojang/blaze3d/vertex/MeshData;)V"))
    private void kvn$sortSmoke(MeshData mesh,Operation<Void> draw,@Local(argsOnly=true) Camera camera,
                               @Local ParticleRenderType sheet) {
        if (sheet==SkyParticles.SMOKE)
            mesh.sortQuads(kvn$indices,VertexSorting.byDistance(camera.getLookVector()::dot));
        if (VoxyView.active() && SkyParticles.distantSheet(sheet)) VoxyView.draw(()->draw.call(mesh));
        else draw.call(mesh);
    }
}
