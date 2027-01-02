package dev.kvn.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.Airframe;
import dev.kvn.Drone;
import dev.kvn.GeranWreck;
import dev.kvn.Launcher;
import dev.kvn.OrientedBox;
import dev.kvn.client.Display;
import dev.kvn.SkyArmor;
import dev.kvn.SkyContour;
import dev.kvn.SkyHull;
import dev.kvn.SkyRanger;
import dev.kvn.Taper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EntityRenderDispatcher.class, remap = false)
abstract class SkyDebugMixin {
    @Unique
    private static void kvn$drawEdges(PoseStack pose, VertexConsumer lines, double[][] edges, int color, int alpha) {
        for (var edge : edges) {
            var n = new org.joml.Vector3f((float)(edge[3]-edge[0]), (float)(edge[4]-edge[1]),
                    (float)(edge[5]-edge[2])).normalize();
            for (int i = 0; i <= 3; i += 3) {
                lines.addVertex(pose.last().pose(), (float)edge[i], (float)edge[i+1], (float)edge[i+2])
                        .setColor(color>>16, color>>8&255, color&255, alpha)
                        .setNormal(pose.last(), n.x, n.y, n.z);
            }
        }
    }

    @Inject(method = "renderHitbox", at = @At("HEAD"), cancellable = true)
    private static void kvn$drawArmor(PoseStack pose, VertexConsumer lines, Entity e, float partial,
                                      float red, float green, float blue, CallbackInfo ci) {
        if (e instanceof Drone || e instanceof Launcher || e instanceof GeranWreck) {
            ci.cancel();
            if (Display.onboard(e)) return;
            var origin = e.getPosition(partial);
            var boxes = e instanceof Drone drone ? new Airframe(drone, partial).boxes()
                    : e instanceof GeranWreck wreck ? wreck.parts() : ((Launcher)e).debugBoxes(partial);
            for (var box : boxes) {
                if (box.part == OrientedBox.Part.SOCKET) continue; // DroneHitboxes marks the drum slots.
                int color = switch (box.part) {
                    case BLADE -> 0x54d8ff;
                    case MOTOR -> 0xe7d15b;
                    case CAMERA, POD -> 0xff794d;
                    case ARM -> 0xbd9aff;
                    default -> 0x7bffc3;
                };
                var p = box.center.subtract(origin);
                var s = box.half;
                pose.pushPose();
                pose.translate(p.x, p.y, p.z);
                pose.mulPose(box.rotation);
                if (box instanceof Taper taper) kvn$drawEdges(pose, lines, taper.edges(), color, 230);
                else LevelRenderer.renderLineBox(pose, lines, -s.x, -s.y, -s.z, s.x, s.y, s.z,
                        (color>>16)/255f, (color>>8&255)/255f, (color&255)/255f, .9f);
                pose.popPose();
            }
            return;
        }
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
            if (edges!=null) kvn$drawEdges(pose,lines,edges,color,selected ? 255 : 180);
            else LevelRenderer.renderLineBox(pose,lines,-s.x,-s.y,-s.z,s.x,s.y,s.z,
                    (color>>16)/255f, (color>>8&255)/255f, (color&255)/255f, selected ? 1 : 0.8f);
            pose.popPose();
        }
        pose.pushPose();
        pose.mulPose(sky.orientation(partial));
        var com=sky.massCenter();
        LevelRenderer.renderLineBox(pose,lines,com.x-.10,com.y-.10,com.z-.10,
                com.x+.10,com.y+.10,com.z+.10,1,0,1,1);
        for (int side=0;side<2;side++) {
            boolean truck=sky instanceof dev.kvn.Pantsir;
            double sign=(side==0?1:-1)*(truck?-1:1);
            double x=sign*(truck?17.6:21.8)/16;
            for (int i=1;i<=(truck?4:7);i++) {
                double z=truck?dev.kvn.Pantsir.axleZ(i):(i-4)*12.4/16;
                double y=sky.wheelHeight(side,i,partial)/16;
                double h=sky.load(side,i)/50000;
                LevelRenderer.renderLineBox(pose,lines,x-.06,y-.03,z-.06,x+.06,y+.03,z+.06,
                        h>0?0:1,h>0?1:0,0,1);
                double outside=x+sign*.46;
                LevelRenderer.renderLineBox(pose,lines,outside-.015,y,z-.015,
                        outside+.015,y+Math.max(.01,h),z+.015,0,1,.36f,1);
                LevelRenderer.renderLineBox(pose,lines,outside-.025,Math.min(y,0),z+.025,
                        outside+.025,Math.max(y,.005),z+.06,1,.45f,0,1);
            }
            // Cyan vector points along the driven direction, 1 block = 5 m/s.
            double z=-sky.beltSpeed(side)/5;
            double outside=x+sign*.6;
            LevelRenderer.renderLineBox(pose,lines,outside-.025,.36,Math.min(0,z)-.01,
                    outside+.025,.41,Math.max(0,z)+.01,0,.8f,1,1);
        }
        pose.popPose();
    }
}
