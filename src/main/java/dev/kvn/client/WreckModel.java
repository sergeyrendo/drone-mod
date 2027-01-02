package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kvn.GeranWreck;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** The hull of a downed Geran. Its broken wing tips fly off as HornetDebris. */
final class WreckModel extends EntityRenderer<GeranWreck> {
    private record Mesh(boolean empty, List<HornetSkin.Face> faces) {}
    private static final Map<GeranWreck, Mesh> meshes = new WeakHashMap<>();

    WreckModel(EntityRendererProvider.Context context) { super(context); }

    static void clear() { meshes.clear(); }

    @Override public void render(GeranWreck wreck, float yaw, float partial, PoseStack pose,
                                 MultiBufferSource buffers, int light) {
        if (wreck.variant() == null) return;
        boolean empty = wreck.state() == GeranWreck.State.EMPTY;
        var mesh = meshes.get(wreck);
        if (mesh == null || mesh.empty != empty) {
            mesh = new Mesh(empty, HornetDebris.hull(wreck, empty));
            meshes.put(wreck, mesh);
        }
        pose.pushPose();
        pose.translate(0, GeranWreck.BELLY, 0);
        pose.mulPose(wreck.orientation(partial));
        HornetSkin.draw(mesh.faces, pose, buffers.getBuffer(HornetSkin.TYPE), light);
        pose.popPose();
        super.render(wreck, yaw, partial, pose, buffers, light);
    }

    @Override public ResourceLocation getTextureLocation(GeranWreck wreck) { return TextureAtlas.LOCATION_BLOCKS; }
}
