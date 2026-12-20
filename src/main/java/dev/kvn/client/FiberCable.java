package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.Airframe;
import dev.kvn.Drone;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Cosmetic paid-out fibre. Only the server decides when a propeller jams. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class FiberCable {
    private static final Map<Drone, FiberCable> CABLES = new WeakHashMap<>();
    private static final double STEP = 0.8;
    private static final int LIMIT = 160;
    private final List<Vec3> path = new ArrayList<>();
    private Vec3 payout;
    private int lastTick = -1;

    private FiberCable(BlockPos anchor) {
        payout = Vec3.atBottomCenterOf(anchor).add(0, 0.04, 0);
        path.add(payout);
    }

    private void update(Drone drone, Vec3 tail) {
        if (lastTick == drone.tickCount) return;
        lastTick = drone.tickCount;
        Vec3 last = payout;
        // A new observer may start tracking a drone far from its launch point.
        if (last.distanceTo(tail) > STEP * LIMIT) {
            path.clear();
            last = tail.add(last.subtract(tail).normalize().scale(STEP * (LIMIT - 1)));
            path.add(last);
        }
        while (last.distanceToSqr(tail) > STEP * STEP) {
            last = last.add(tail.subtract(last).normalize().scale(STEP));
            path.add(last);
            if (path.size() > LIMIT) path.remove(0);
        }
        payout = last;
        // Settle the trailing line onto loaded surfaces without loading terrain for the effect.
        var level = drone.level();
        for (int i = path.size() - 1; i > 0; i--) {
            Vec3 p = path.get(i);
            Vec3 next = i + 1 == path.size() ? tail : path.get(i + 1);
            Vec3 prev = path.get(i - 1);
            double y = Math.max(p.y - 0.12, (prev.y + next.y) * 0.5 - 0.055);
            BlockPos block = BlockPos.containing(p.x, y - 0.025, p.z);
            if (!level.hasChunkAt(block)) continue;
            var shape = level.getBlockState(block).getCollisionShape(level, block);
            if (!shape.isEmpty()) y = Math.max(y, block.getY() + shape.max(Direction.Axis.Y) + 0.025);
            if (Math.abs(p.y - y) > 0.0001) path.set(i, p.with(Direction.Axis.Y, y));
        }
    }

    private static Vec3 local(Vec3 pivot, Quaternionf rotation, float x, float y, float z) {
        Vector3f v = rotation.transform(new Vector3f(x, y - 16, z)).mul(Drone.SCALE / 32);
        return pivot.add(v.x, v.y, v.z);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Vec3 eye = event.getCamera().getPosition();
        var buffers = mc.renderBuffers().bufferSource();
        for (var entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof Drone drone) || drone.cableAnchor().isEmpty()) continue;
            var fiber = CABLES.computeIfAbsent(drone, d -> new FiberCable(d.cableAnchor().orElseThrow()));
            float t = event.getPartialTick().getGameTimeDeltaPartialTick(false);
            var pivot = drone.getPosition(t).add(0, Drone.SCALE * 0.5, 0);
            Quaternionf rotation = drone.orientation(t);
            Vec3 tail = local(pivot, rotation, 0, 10, -33);
            fiber.update(drone, tail);
            if (pivot.distanceToSqr(eye) > 192 * 192) continue;
            var vertices = buffers.getBuffer(RenderType.leash());
            var matrix = event.getPoseStack().last().pose();
            int light = LevelRenderer.getLightColor(mc.level, drone.blockPosition());
            Vec3 from = tail;
            // The first half-turn takes up slack, then the line climbs around the rear hub.
            int winding = drone.winding();
            float turns = Math.max(0, (Math.abs(winding) - 180) / 360f);
            if (turns > 0) {
                var rotor = Airframe.rotor(drone, drone.cableRotor());
                float wrap = Math.min(1, turns * 2);
                int steps = Mth.ceil(turns * 24);
                for (int i = 0; i <= steps; i++) {
                    float u = (float)i / steps;
                    float a = Math.copySign(turns * Mth.TWO_PI * u, winding);
                    Vec3 hub = local(pivot, rotation, rotor.x() + Mth.sin(a) * 4,
                            rotor.y() - 5 + u * 5, rotor.z() - Mth.cos(a) * 4);
                    Vec3 to = tail.lerp(hub, wrap);
                    segment(vertices, matrix, light, eye, from, to);
                    from = to;
                }
            }
            for (int i = fiber.path.size() - 1; i >= 0; i--) {
                Vec3 to = fiber.path.get(i);
                segment(vertices, matrix, light, eye, from, to);
                from = to;
            }
            buffers.endBatch(RenderType.leash());
        }
    }

    // A thin camera-facing strip with a light edge so the fibre reads against grass and sky.
    private static void segment(VertexConsumer vertices, Matrix4f pose, int light, Vec3 eye, Vec3 start, Vec3 end) {
        Vec3 a = start.subtract(eye), b = end.subtract(eye);
        Vec3 normal = a.cross(b).normalize();
        if (normal.lengthSqr() == 0) return;
        for (Vec3 point : new Vec3[]{a, b}) {
            Vec3 edge = normal.scale(Mth.clamp(point.length() * 0.0014, 0.009, 0.035));
            vertices.addVertex(pose, (float)(point.x-edge.x), (float)(point.y-edge.y), (float)(point.z-edge.z))
                    .setColor(21, 25, 30, 255).setLight(light);
            vertices.addVertex(pose, (float)(point.x+edge.x), (float)(point.y+edge.y), (float)(point.z+edge.z))
                    .setColor(142, 159, 166, 255).setLight(light);
        }
    }
}
