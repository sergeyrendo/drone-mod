package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Keep distant particles inside the terrain fog and far clip plane without
 * changing their bearing, parallax, or simulated world coordinates. */
final class SkyEffectView {
    private SkyEffectView() {}

    // Packets arrive between render passes. Keep effects for both the pilot
    // and the current video feed, then cull each camera with its own frustum.
    static double range(Minecraft mc,Vec3 point) {
        return Math.sqrt(Math.min(point.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition()),
                point.distanceToSqr(Display.fireEye(mc))));
    }

    static float footprint(double distance) {
        // Use the actual lens matrix for goggles, vehicle sights, drones and JustZoom.
        float magnification=Math.clamp(Math.abs(RenderSystem.getProjectionMatrix().m11())*.700208f,1,10);
        return pixelSize(distance)*(float)Math.sqrt(magnification);
    }

    static float depthScale(double distance) {
        // Voxy resolves its terrain depth into the extended world projection.
        // Compressing these positions would draw effects in front of hills.
        if (VoxyView.active()) return 1;
        float depth = Math.max(16, Minecraft.getInstance().gameRenderer.getRenderDistance() * 0.70f);
        return distance <= depth ? 1 : (float)(depth / distance);
    }

    // World-space width of one pixel at the effect's true range, including sight zoom.
    static float pixelSize(double distance) {
        int height = Minecraft.getInstance().getWindow().getHeight();
        float focal = Math.abs(RenderSystem.getProjectionMatrix().m11()) * height * 0.5f;
        return (float)distance / Math.max(1, focal);
    }

    static AABB bounds(Vec3 center, double radius) {
        Vec3 eye = Display.renderCamera().getPosition();
        float scale = depthScale(eye.distanceTo(center));
        Vec3 at = scale == 1 ? center : eye.lerp(center, scale);
        return new AABB(at, at).inflate(radius);
    }

    // Only rendered particles need this test. The depth buffer already handles
    // the terrain in front of the projection. Reuse the result for a few ticks
    // while both ends of the remaining ray move less than a quarter block.
    static final class Sightline {
        private Vec3 previousEye, previousEnd;
        private long checked = Long.MIN_VALUE;
        private boolean blocked;

        boolean blocked(Vec3 eye, Vec3 point, double distance, float scale) {
            var mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) return false;
            long now = mc.level.getGameTime();
            double end = Math.min(1, mc.gameRenderer.getRenderDistance() / distance);
            if (end <= scale) return false;
            Vec3 limit = end == 1 ? point : eye.lerp(point, end);
            if (previousEye != null && now >= checked && now - checked < 4 && previousEye.distanceToSqr(eye) < 0.0625
                    && previousEnd.distanceToSqr(limit) < 0.0625) return blocked;
            previousEye = eye;
            previousEnd = limit;
            checked = now;
            blocked = mc.level.clip(new ClipContext(eye.lerp(point, scale), limit,
                    ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player)).getType() != HitResult.Type.MISS;
            return blocked;
        }
    }
}
