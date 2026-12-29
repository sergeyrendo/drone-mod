package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.Airframe;
import dev.kvn.Drone;
import dev.kvn.KvnMod;
import dev.kvn.SkyBurst;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Cosmetic paid-out fibre. Only the server decides when a propeller jams. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class FiberCable {
    private static final Map<Drone, FiberCable> CABLES = new WeakHashMap<>();
    private static final double STEP = 0.5;
    private static final int LIMIT = NativeClient.FIBER_NODES;
    private final double[] nodes = new double[LIMIT * 6], floors = new double[LIMIT];
    private final Vec3 outlet;
    // The short tension solver follows the spool. Released fibre still has weight.
    private final List<Released> laid = new ArrayList<>();
    private final BitSet falling = new BitSet();
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private int supportPhase;
    private int count = 2;
    private Vec3 payout;

    private FiberCable(Vec3 outlet) {
        this.outlet = payout = outlet;
        pin(0, outlet);
    }

    private void pin(int index, Vec3 p) {
        int i = index * 6;
        nodes[i] = nodes[i + 3] = p.x;
        nodes[i + 1] = nodes[i + 4] = p.y;
        nodes[i + 2] = nodes[i + 5] = p.z;
    }

    private Vec3 point(int index, float partial) {
        int i = index * 6;
        return new Vec3(Mth.lerp(partial, nodes[i + 3], nodes[i]),
                Mth.lerp(partial, nodes[i + 4], nodes[i + 1]), Mth.lerp(partial, nodes[i + 5], nodes[i + 2]));
    }

    private static final class Released {
        Vec3 p;
        double previousY;

        Released(Vec3 p, double previousY) {
            this.p = p;
            this.previousY = previousY;
        }

        Vec3 at(float partial) {
            return p.y == previousY ? p : new Vec3(p.x, Mth.lerp(partial, previousY, p.y), p.z);
        }
    }

    private double surface(ClientLevel level, double x, double y, double z) {
        // Wait for real collision data instead of dropping through a placeholder chunk.
        if (!VoxyView.loaded(level, x, z)) return y;
        pos.set(x, y, z);
        double floor = level.getMinBuildHeight();
        for (int dy = 0; dy <= 1; dy++, pos.move(Direction.DOWN)) {
            var shape = level.getBlockState(pos).getCollisionShape(level, pos);
            if (shape.isEmpty()) continue;
            double height = shape.max(Direction.Axis.Y, z - pos.getZ(), x - pos.getX());
            floor = Math.max(floor, pos.getY() + height + 0.012);
        }
        return floor;
    }

    // Continue the Verlet step from native/src/fiber.rs without pulling on settled runs.
    private static double fall(double y, double previousY, double floor) {
        if (floor >= y) return floor;
        double velocity = Mth.clamp((y - previousY) * .955, -.45, .45);
        return Math.max(floor, y + velocity - .024);
    }

    private void settle(ClientLevel level) {
        // Recheck resting runs once a second for removed supports or reloaded chunks.
        // Index zero is always the modem, even after it leaves the active buffer.
        for (int start = supportPhase * 32; start < laid.size(); start += 20 * 32) {
            falling.set(Math.max(1, start), Math.min(start + 32, laid.size()));
        }
        supportPhase = (supportPhase + 1) % 20;
        for (int i = falling.nextSetBit(1); i >= 0; i = falling.nextSetBit(i + 1)) {
            Released node = laid.get(i);
            Vec3 p = node.p;
            double floor = surface(level, p.x, p.y, p.z);
            double y = fall(p.y, node.previousY, floor);
            node.previousY = p.y;
            if (y != p.y) node.p = new Vec3(p.x, y, p.z);
            else if (y == floor) falling.clear(i);
        }
    }

    private void update(ClientLevel level, Vec3 tail) {
        // Interpolate a long tracking gap sparsely, retaining the modem and a full
        // resolution tip. Never replace the plug with an anchor in mid-air.
        Vec3 direction = tail.subtract(payout).normalize();
        double gap = payout.distanceTo(tail) - STEP * (LIMIT - 2);
        double spacing = Math.max(STEP, gap / LIMIT);
        while (payout.distanceToSqr(tail) > STEP * STEP) {
            if (count == LIMIT) {
                if (!laid.isEmpty()) falling.set(laid.size());
                laid.add(new Released(point(0, 1), nodes[4]));
                count--;
                System.arraycopy(nodes, 6, nodes, 0, 6 * count);
            }
            double length = gap > STEP ? spacing : STEP;
            payout = payout.add(direction.scale(length));
            gap -= length;
            pin(count - 1, payout);
            count++;
        }
        pin(count - 1, tail);
        if (!laid.isEmpty()) {
            settle(level);
            // The native solver pins both ends. Its moving boundary must fall too.
            double y = nodes[1];
            nodes[1] = fall(y, nodes[4], surface(level, nodes[0], y, nodes[2]));
            nodes[3] = nodes[0];
            nodes[4] = y;
            nodes[5] = nodes[2];
        }
        for (int i = 1; i < count - 1; i++) {
            int j = i * 6;
            floors[i] = surface(level, nodes[j], nodes[j + 1], nodes[j + 2]);
        }
        NativeClient.fiber(nodes, floors, count, STEP);
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) {
            CABLES.clear();
            return;
        }
        if (mc.isPaused()) return;
        CABLES.keySet().removeIf(d -> d.isRemoved() || d.level() != mc.level || d.cableAnchor().isEmpty());
        for (var entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof Drone drone) || drone.cableAnchor().isEmpty()) continue;
            var fiber = CABLES.get(drone);
            Vec3 outlet = drone.fiberOutlet();
            if (fiber == null || !fiber.outlet.equals(outlet)) {
                fiber = new FiberCable(outlet);
                CABLES.put(drone, fiber);
            }
            var pivot = drone.position().add(0, Drone.SCALE * 0.5, 0);
            fiber.update(mc.level, local(pivot, drone.orientation(1), 0, 10.65f, -40.75f));
        }
    }

    private static Vec3 local(Vec3 pivot, Quaternionf rotation, float x, float y, float z) {
        Vector3f v = rotation.transform(new Vector3f(x, y - 16, z)).mul(Drone.SCALE / 32);
        return pivot.add(v.x, v.y, v.z);
    }

    static boolean hasCables() {
        return !CABLES.isEmpty();
    }

    static FiberCable attached(Drone drone) { return CABLES.get(drone); }
    int size() { return laid.size() + count; }
    Vec3 sample(int index, float partial) {
        return index < laid.size() ? laid.get(index).at(partial) : point(index - laid.size(), partial);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !hasCables() || ThermalMask.collecting()) return;
        Vec3 eye = event.getCamera().getPosition();
        // A subpixel strip breaks up on grass. Project a little over one pixel across
        // at the current FOV, keeping the close-up diameter at six millimetres.
        double pixel = 1.12 / (mc.getWindow().getHeight() * Math.abs(event.getProjectionMatrix().m11()));
        var view = new CableView(eye, event.getPoseStack().last().pose(), pixel, false, VoxyView.active());
        var buffers = mc.renderBuffers().bufferSource();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        if (view.distant) {
            // Flush other entity draws under their own fog settings. Keep the real
            // camera-relative positions so Voxy's terrain depth still occludes the line.
            buffers.endBatch();
            VoxyView.draw(() -> draw(mc, buffers, view, partial));
        } else draw(mc, buffers, view, partial);
    }

    static void drawThermal(Minecraft mc, MultiBufferSource.BufferSource buffers, Vec3 eye, float partial, Matrix4f projection) {
        if (!hasCables()) return;
        // Terrain can clip half of a resting strip. Keep over one sensor sample on each side.
        double pixel = 2.5 / (MavicHud.SENSOR_HEIGHT * Math.abs(projection.m11()));
        var view = new CableView(eye, new Matrix4f(), pixel, true, VoxyView.active());
        if (view.distant) VoxyView.draw(() -> draw(mc, buffers, view, partial));
        else draw(mc, buffers, view, partial);
    }

    private static void draw(Minecraft mc, MultiBufferSource.BufferSource buffers, CableView view, float t) {
        for (var entry : CABLES.entrySet()) {
            Drone drone = entry.getKey();
            if (drone.level() != mc.level || drone.isRemoved() || drone.cableAnchor().isEmpty()) continue;
            var fiber = entry.getValue();
            fiber.drawLaid(mc, buffers, view, t);
            var pivot = drone.getPosition(t).add(0, Drone.SCALE * 0.5, 0);
            if (pivot.distanceToSqr(view.eye) > view.rangeSquared(256)
                    && (!view.distant || fiber.point(0,t).distanceToSqr(view.eye) > view.rangeSquared(256))) continue;
            Quaternionf rotation = drone.orientation(t);
            Vec3 tail = local(pivot, rotation, 0, 10.65f, -40.75f);
            var vertices = buffers.getBuffer(RenderType.leash());
            int light = view.light(mc, drone.blockPosition());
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
                    view.segment(vertices, light, from, to);
                    from = to;
                }
            }
            // Round the corners between particles without moving either plug.
            Vec3 previous = from;
            Vec3 middle = fiber.point(fiber.count - 2, t);
            for (int i = fiber.count - 3; i >= 0; i--) {
                Vec3 next = fiber.point(i, t);
                Vec3 a = middle.lerp(previous, 0.22), b = middle.lerp(next, 0.22);
                view.segment(vertices, light, from, a);
                view.segment(vertices, light, a, b);
                from = b;
                previous = middle;
                middle = next;
            }
            view.segment(vertices, light, from, middle);
            buffers.endBatch(RenderType.leash());
        }
    }

    private void drawLaid(Minecraft mc, MultiBufferSource.BufferSource buffers, CableView view, float partial) {
        // Cull runs of about 32 m together. End a triangle strip before skipping terrain.
        for (int first = 0; first < laid.size(); first += 64) {
            Vec3 from = sample(first, partial);
            int last = Math.min(first + 64, laid.size());
            double distance = from.distanceToSqr(view.eye);
            if (distance > view.rangeSquared(192)
                    && (!view.distant || sample(last,partial).distanceToSqr(view.eye) > view.rangeSquared(192))) continue;
            // Retain both ends of every run, including the join with the live solver.
            int stride = !view.distant || distance < 192*192 ? 1 : distance < 512*512 ? 2 : 4;
            var vertices = buffers.getBuffer(RenderType.leash());
            int light = view.light(mc, BlockPos.containing(from));
            for (int i = first; i < last; i += stride) {
                Vec3 to = sample(Math.min(i+stride,last), partial);
                view.segment(vertices, light, from, to);
                from = to;
            }
            buffers.endBatch(RenderType.leash());
        }
    }

    private record CableView(Vec3 eye, Matrix4f pose, double pixel, boolean thermal, boolean distant) {
        int rangeSquared(int vanilla) {
            int range = distant ? SkyBurst.VIEW_RANGE : vanilla;
            return range * range;
        }

        int light(Minecraft mc, BlockPos pos) {
            if (thermal) return LightTexture.FULL_BRIGHT;
            if (distant && !VoxyView.loaded(mc.level,pos.getX(),pos.getZ())) return LightTexture.pack(0,15);
            return LevelRenderer.getLightColor(mc.level, pos);
        }

        void segment(VertexConsumer vertices, int light, Vec3 start, Vec3 end) {
            Vec3 a = start.subtract(eye), b = end.subtract(eye);
            Vec3 normal = a.cross(b).normalize();
            if (normal.lengthSqr() == 0) return;
            for (int i = 0; i < 2; i++) {
                Vec3 point = i == 0 ? a : b;
                double radius = Math.max(point.length() * pixel, 0.003);
                Vec3 edge = normal.scale(thermal || distant ? radius : Math.min(radius, 0.035));
                // The normal view uses silver edges. The heat mask reads only their alpha.
                vertices.addVertex(pose, (float)(point.x-edge.x), (float)(point.y-edge.y), (float)(point.z-edge.z))
                        .setColor(153, 170, 164, 255).setLight(light);
                vertices.addVertex(pose, (float)(point.x+edge.x), (float)(point.y+edge.y), (float)(point.z+edge.z))
                        .setColor(251, 255, 236, 255).setLight(light);
            }
        }
    }
}
