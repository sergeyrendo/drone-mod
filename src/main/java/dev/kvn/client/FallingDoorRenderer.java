package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kvn.FallingDoor;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Use both original block models, including open/hinge variants and resource packs. */
final class FallingDoorRenderer extends EntityRenderer<FallingDoor> {
    private final BlockRenderDispatcher blocks;

    FallingDoorRenderer(EntityRendererProvider.Context context) {
        super(context);
        blocks=context.getBlockRenderDispatcher();
    }

    @Override public void render(FallingDoor panel,float yaw,float partial,PoseStack pose,
                                 MultiBufferSource buffers,int light) {
        var shape=panel.lower().getShape(panel.level(),panel.blockPosition());
        if (shape.isEmpty()) return;
        var pivot=shape.bounds().getCenter();
        pose.pushPose();
        pose.mulPose(panel.orientation(partial));
        pose.translate(-pivot.x,-pivot.y-0.5,-pivot.z);
        blocks.renderSingleBlock(panel.lower(),pose,buffers,light,OverlayTexture.NO_OVERLAY,ModelData.EMPTY,null);
        pose.translate(0,1,0);
        blocks.renderSingleBlock(panel.upper(),pose,buffers,light,OverlayTexture.NO_OVERLAY,ModelData.EMPTY,null);
        pose.popPose();
    }

    @Override public ResourceLocation getTextureLocation(FallingDoor panel) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
