package dev.kvn.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.client.FireScorch;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ModelBlockRenderer.class)
abstract class TerrainScorchMixin {
    // Vanilla creates a fresh four-element brightness array for each quad.
    @Redirect(method = "putQuadData", at = @At(value = "INVOKE", target =
            "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;[FFFFF[IIZ)V"))
    private void kvn$tint(VertexConsumer output, PoseStack.Pose pose, BakedQuad quad, float[] light,
                          float r, float g, float b, float a, int[] packed, int overlay, boolean colors,
                          BlockAndTintGetter view, BlockState state, BlockPos pos, VertexConsumer original,
                          PoseStack.Pose originalPose, BakedQuad originalQuad, float l0, float l1, float l2, float l3,
                          int p0, int p1, int p2, int p3, int originalOverlay) {
        if (FireScorch.nearby(pos)) {
            int[] vertices=quad.getVertices();
            for (int i=0;i<4;i++) {
                int j=i*(vertices.length/4);
                light[i]*=FireScorch.shade(pos,Float.intBitsToFloat(vertices[j]),
                        Float.intBitsToFloat(vertices[j+1]),Float.intBitsToFloat(vertices[j+2]));
            }
        }
        output.putBulkData(pose,quad,light,r,g,b,a,packed,overlay,colors);
    }
}
