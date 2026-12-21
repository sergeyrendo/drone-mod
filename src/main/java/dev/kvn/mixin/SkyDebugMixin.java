package dev.kvn.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.SkyArmor;
import dev.kvn.SkyContour;
import dev.kvn.SkyHull;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EntityRenderDispatcher.class, remap = false)
abstract class SkyDebugMixin {
    @Inject(method = "renderHitbox", at = @At("HEAD"), cancellable = true)
    private static void kvn$drawArmor(PoseStack pose, VertexConsumer lines, Entity e, float partial,
                                      float red, float green, float blue, CallbackInfo ci) {
        if (!(e instanceof SkyRanger sky)) return;
        ci.cancel();
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getVehicle() == sky && mc.options.getCameraType().isFirstPerson()) return;
        var origin = sky.getPosition(partial);
        var camera = mc.gameRenderer.getMainCamera();
        var start = camera.getPosition();
        SkyArmor armor = new SkyArmor(sky,partial);
        var hit = armor.pick(start,start.add(new net.minecraft.world.phys.Vec3(camera.getLookVector()).scale(64)));
        for (var box : armor.boxes()) {
            int color = switch (box.part) {
                case TRACK -> 0xffcb52;
                case TURRET -> 0x67daff;
                case BARREL -> 0xff8659;
                case CAMERA, HATCH -> 0xdb97ff;
                default -> 0x7bffc3;
            };
            boolean selected = hit != null && hit.box() == box;
            if (selected) color = 0xffffff;
            var p = box.center.subtract(origin);
            var s = box.half;
            pose.pushPose();
            pose.translate(p.x,p.y,p.z);
            pose.mulPose(box.rotation);
            var edges = box instanceof SkyContour contour ? contour.edges()
                    : box instanceof SkyHull hull ? hull.edges() : null;
            if (edges!=null) {
                for (var edge : edges) {
                    var n = new org.joml.Vector3f((float)(edge[3]-edge[0]),(float)(edge[4]-edge[1]),
                            (float)(edge[5]-edge[2])).normalize();
                    for (int i=0;i<=3;i+=3) {
                        lines.addVertex(pose.last().pose(),(float)edge[i],(float)edge[i+1],(float)edge[i+2])
                                .setColor(color>>16,color>>8&255,color&255,selected ? 255 : 180)
                                .setNormal(pose.last(),n.x,n.y,n.z);
                    }
                }
            } else LevelRenderer.renderLineBox(pose,lines,-s.x,-s.y,-s.z,s.x,s.y,s.z,
                    (color>>16)/255f, (color>>8&255)/255f, (color&255)/255f, selected ? 1 : 0.8f);
            pose.popPose();
        }
    }
}
