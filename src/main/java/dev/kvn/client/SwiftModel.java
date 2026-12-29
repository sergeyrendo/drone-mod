package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kvn.Airframe;
import dev.kvn.KvnMod;
import dev.kvn.Swift;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

final class SwiftModel extends EntityRenderer<Swift> {
    private final ItemStack frame = new ItemStack(KvnMod.SWIFT.get());
    private final List<List<BakedQuad>> parts = new ArrayList<>();
    private BakedModel cached;

    SwiftModel(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 0;
        for (int i = 0; i < 5; i++) parts.add(new ArrayList<>());
    }

    private void split(BakedModel model) {
        cached = model;
        parts.forEach(List::clear);
        // swift.mjs tags the frame with 0 and the four shafts with 1..4.
        for (var face : model.getQuads(null, null, RandomSource.create(42))) {
            int index = face.getTintIndex();
            parts.get(index > 0 && index < parts.size() ? index : 0).add(face);
        }
    }

    @Override public void render(Swift drone, float yaw, float partial, PoseStack pose,
                                 MultiBufferSource buffers, int light) {
        var renderer = Minecraft.getInstance().getItemRenderer();
        var model = renderer.getModel(frame, drone.level(), null, 0);
        if (cached != model) split(model);
        var shadow=AircraftShadow.begin(drone,partial,pose,drone.pivot(),.98f);
        pose.pushPose();
        pose.translate(0, drone.pivot(), 0);
        pose.mulPose(drone.orientation(partial));
        if (shadow!=null) {
            shadow.item(pose,drone.battery(),drone);
            shadow.item(pose,drone.payload(),drone);
        }
        if (drone.netted()) ChipaModel.wrap(pose, buffers, light, Swift.NET_X, Swift.NET_Y, Swift.NET_Z);
        renderer.renderStatic(drone.battery(), ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY,
                pose, buffers, drone.level(), 0);
        renderer.renderStatic(drone.payload(), ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY,
                pose, buffers, drone.level(), 0);
        pose.translate(-0.5, -0.5, -0.5);
        if (shadow!=null) shadow.add(pose,model,parts.getFirst());
        var vertices = buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
        renderer.renderQuadList(pose, vertices, parts.getFirst(), ItemStack.EMPTY, light, OverlayTexture.NO_OVERLAY);
        for (int i = 0; i < 4; i++) {
            if (drone.brokenRotor(i)) continue;
            var rotor = Airframe.rotor(drone, i);
            double x = 0.5 + rotor.x() * Swift.UNIT, z = 0.5 + rotor.z() * Swift.UNIT;
            pose.pushPose();
            pose.translate(x, 0, z);
            pose.mulPose(Axis.YP.rotation(rotor.sign() * drone.rotorAngle(i, partial)));
            pose.translate(-x, 0, -z);
            if (shadow!=null) shadow.add(pose,model,parts.get(i+1));
            renderer.renderQuadList(pose, vertices, parts.get(i + 1), ItemStack.EMPTY, light, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
        pose.popPose();
        if (shadow!=null) shadow.draw(drone,pose,buffers);
        super.render(drone, yaw, partial, pose, buffers, light);
    }

    @Override public ResourceLocation getTextureLocation(Swift drone) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
