package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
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
import java.util.LinkedHashMap;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Cosmetic paid-out fibre. Only the server decides when a propeller jams. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class FiberCable {
    private static final Map<Drone, FiberCable> CABLES = new WeakHashMap<>();
    private static final LinkedHashMap<Integer,FiberCable> FALLEN = new LinkedHashMap<>();
    private static final Map<Integer,FiberCable> RECENT = new LinkedHashMap<>();
    private static final int RETENTION = 90 * 20;
    private int remaining;
    private static final class LineType extends RenderType {
        private LineType() {
            super("kvn_fiber", DefaultVertexFormat.POSITION_COLOR_LIGHTMAP, VertexFormat.Mode.TRIANGLE_STRIP,
                    1536, false, false, () -> {}, () -> {});
        }
        static final RenderType THIN = create("kvn_fiber", DefaultVertexFormat.POSITION_COLOR_LIGHTMAP,
                VertexFormat.Mode.TRIANGLE_STRIP, 1536, CompositeState.builder()
                        .setShaderState(RENDERTYPE_LEASH_SHADER).setTextureState(NO_TEXTURE)
                        .setCullState(NO_CULL).setLightmapState(LIGHTMAP)
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setWriteMaskState(COLOR_WRITE).createCompositeState(false));
    }
    private static final double STEP = 0.5;
    // Centre of the eight vertices on the rear ferrule in block/drone.obj,
    // in the same 32-unit coordinates as the rotor pivots.
    private static final float PORT_Y=10.65f, PORT_Z=-40.755f;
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
        // Once the drone is gone, the plug can also fall if the modem is removed.
        int first = count == 0 ? 0 : 1;
        for (int start = supportPhase * 32; start < laid.size(); start += 20 * 32) {
            falling.set(Math.max(first, start), Math.min(start + 32, laid.size()));
        }
        supportPhase = (supportPhase + 1) % 20;
        for (int i = falling.nextSetBit(first); i >= 0; i = falling.nextSetBit(i + 1)) {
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

    // The impact packet carries the entity id. Do not leave trails for ordinary
    // disconnections, inventory pickups or entities leaving the tracking range.
    static void impact(int id) {
        var line = RECENT.remove(id);
        var it = CABLES.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (entry.getKey().getId() != id) continue;
            line = entry.getValue();
            it.remove();
            break;
        }
        if (line == null) return;
        int offset = line.laid.size();
        for (int i=0; i<line.count; i++)
            line.laid.add(new Released(line.point(i,1), line.nodes[i*6+4]));
        line.falling.set(offset, line.laid.size());
        line.count = 0;
        line.remaining = RETENTION;
        FALLEN.put(id,line);
        if (FALLEN.size()>16) FALLEN.pollFirstEntry();
    }

    // The remove packet may beat the visual impact packet. Keep only the
    // geometry for a short grace period, without retaining a drone or a level.
    @SubscribeEvent public static void leave(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof Drone drone) || !drone.level().isClientSide) return;
        var line=CABLES.remove(drone);
        if (line!=null) {
            line.remaining=30;
            RECENT.put(drone.getId(),line);
        }
    }

    @SubscribeEvent public static void unload(net.neoforged.neoforge.event.level.LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel) {
            CABLES.clear();
            FALLEN.clear();
            RECENT.clear();
        }
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) {
            CABLES.clear();
            FALLEN.clear();
            RECENT.clear();
            return;
        }
        if (mc.isPaused()) return;
        RECENT.values().removeIf(line -> --line.remaining<=0);
        var retired = FALLEN.values().iterator();
        while (retired.hasNext()) {
            var line = retired.next();
            if (--line.remaining <= 0) retired.remove();
            else line.settle(mc.level);
        }
        CABLES.keySet().removeIf(d -> d.isRemoved() || d.level() != mc.level || d.cableAnchor().isEmpty());
        for (var entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof Drone drone) || drone.cableAnchor().isEmpty() || FALLEN.containsKey(drone.getId())) continue;
            var fiber = CABLES.get(drone);
            Vec3 outlet = drone.fiberOutlet();
            if (fiber == null) {
                fiber=RECENT.remove(drone.getId());
                if (fiber!=null) CABLES.put(drone,fiber);
            }
            if (fiber == null || !fiber.outlet.equals(outlet)) {
                fiber = new FiberCable(outlet);
                CABLES.put(drone, fiber);
            }
            var pivot = drone.position().add(0, Drone.SCALE * 0.5, 0);
            fiber.update(mc.level, port(pivot,drone.orientation(1)));
        }
    }

    private static Vec3 local(Vec3 pivot, Quaternionf rotation, float x, float y, float z) {
        Vector3f v = rotation.transform(new Vector3f(x, y - 16, z)).mul(Drone.SCALE / 32);
        return pivot.add(v.x, v.y, v.z);
    }

    static Vec3 port(Vec3 pivot,Quaternionf rotation) {
        return local(pivot,rotation,0,PORT_Y,PORT_Z);
    }

    private static Vec3 renderPivot(Drone drone, CableView view, float t) {
        // LevelRenderer interpolates xOld/yOld/zOld. The separate distant
        // pass uses getPosition (xo/yo/zo), which can differ after a packet.
        Vec3 base=view.thermal || VoxyView.separate(drone,view.eye) ? drone.getPosition(t)
                : new Vec3(Mth.lerp(t,drone.xOld,drone.getX()),Mth.lerp(t,drone.yOld,drone.getY()),
                        Mth.lerp(t,drone.zOld,drone.getZ()));
        return base.add(0,Drone.SCALE*.5,0);
    }

    static boolean hasCables() {
        return !CABLES.isEmpty() || !FALLEN.isEmpty();
    }

    static FiberCable attached(Drone drone) { return CABLES.get(drone); }
    static FiberCable fallen(int id) { return FALLEN.get(id); }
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
        // Keep the six-millimetre close-up diameter. Taper the screen-space
        // minimum with distance so the cable doesn't turn into a bright ribbon.
        double pixel = 1.12 / (mc.getWindow().getHeight() * Math.abs(event.getProjectionMatrix().m11()));
        var view = new CableView(eye, event.getPoseStack().last().pose(), pixel, false, VoxyView.active(),
                Math.max(1, Math.abs(event.getProjectionMatrix().m11()) / 1.43));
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
        var view = new CableView(eye, new Matrix4f(), pixel, true, VoxyView.active(), 1);
        if (view.distant) VoxyView.draw(() -> draw(mc, buffers, view, partial));
        else draw(mc, buffers, view, partial);
    }

    private static void draw(Minecraft mc, MultiBufferSource.BufferSource buffers, CableView view, float t) {
        for (var line : FALLEN.values()) line.drawLaid(mc,buffers,view,t);
        for (var entry : CABLES.entrySet()) {
            Drone drone = entry.getKey();
            if (drone.level() != mc.level || drone.isRemoved() || drone.cableAnchor().isEmpty()) continue;
            var fiber = entry.getValue();
            fiber.drawLaid(mc, buffers, view, t);
            var pivot = renderPivot(drone,view,t);
            if (pivot.distanceToSqr(view.eye) > view.rangeSquared(256)
                    && (!view.distant || fiber.point(0,t).distanceToSqr(view.eye) > view.rangeSquared(256))) continue;
            Quaternionf rotation = drone.orientation(t);
            Vec3 tail = port(pivot,rotation);
            var vertices = buffers.getBuffer(view.type());
            int light = view.light(mc, drone.blockPosition());
            // The fibre leaves axially before bending toward the first free
            // node. If the drone turns back, route it around the lower lip.
            Vec3 from = local(pivot,rotation,0,PORT_Y,PORT_Z-2.4f);
            view.segment(vertices,light,tail,from);
            Vec3 middle = fiber.point(fiber.count - 2, t);
            Vec3 axis=from.subtract(tail).normalize();
            double reverse=middle.subtract(from).dot(axis);
            if (reverse<0) {
                Vec3 clear=local(pivot,rotation,0,PORT_Y-4.2f,PORT_Z-2.7f);
                Vec3 bend=from.lerp(clear,Mth.clamp(-reverse/.10,0,1));
                view.segment(vertices,light,from,bend);
                from=bend;
            }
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
            buffers.endBatch(view.type());
        }
    }

    private void drawLaid(Minecraft mc, MultiBufferSource.BufferSource buffers, CableView view, float partial) {
        // Cull runs of about 32 m together. End a triangle strip before skipping terrain.
        int end = Math.min(laid.size(), size()-1);
        for (int first = 0; first < end; first += 64) {
            Vec3 from = sample(first, partial);
            int last = Math.min(first + 64, end);
            double distance = from.distanceToSqr(view.eye);
            if (distance > view.rangeSquared(192)
                    && (!view.distant || sample(last,partial).distanceToSqr(view.eye) > view.rangeSquared(192))) continue;
            // Retain both ends of every run, including the join with the live solver.
            int stride = !view.distant || distance < 192*192 ? 1 : distance < 512*512 ? 2 : 4;
            var vertices = buffers.getBuffer(view.type());
            int light = view.light(mc, BlockPos.containing(from));
            for (int i = first; i < last; i += stride) {
                Vec3 to = sample(Math.min(i+stride,last), partial);
                view.segment(vertices, light, from, to);
                from = to;
            }
            buffers.endBatch(view.type());
        }
    }

    private record CableView(Vec3 eye, Matrix4f pose, double pixel, boolean thermal, boolean distant, double zoom) {
        RenderType type() { return thermal ? RenderType.leash() : LineType.THIN; }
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
                double distance = point.length();
                double range = distance / zoom;
                double taper = 1 - (thermal ? .35 : .84) * Math.clamp((range - 10) / 145, 0, 1);
                double radius = Math.max(distance * pixel * taper, 0.003);
                int alpha = thermal ? 255 : (int)(255 / (1 + range * range / (42 * 42)));
                Vec3 edge = normal.scale(thermal || distant ? radius : Math.min(radius, 0.035));
                // The normal view uses silver edges. The heat mask reads only their alpha.
                vertices.addVertex(pose, (float)(point.x-edge.x), (float)(point.y-edge.y), (float)(point.z-edge.z))
                        .setColor(153, 170, 164, alpha).setLight(light);
                vertices.addVertex(pose, (float)(point.x+edge.x), (float)(point.y+edge.y), (float)(point.z+edge.z))
                        .setColor(251, 255, 236, alpha).setLight(light);
            }
        }
    }
}
