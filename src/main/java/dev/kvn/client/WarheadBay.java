package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.kvn.GeranWreck;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static dev.kvn.client.HornetSkin.Face;
import static dev.kvn.client.HornetSkin.Vertex;

/** The cover on top of the nose of a downed Geran, with the fuse wires and the warhead under it. */
final class WarheadBay {
    // The cylindrical part of the nose, which both Gerans have in the same place.
    private static final double BACK = 1.44, FRONT = 2.06, HALF = .125, CORNER = .045, FLOOR = -.122, SKIN = .015;
    private static final double LENGTH = .58, REAR = 1.47;
    private static final int[] WIRES = {0xd0281e, 0xe8c020, 0x2f62d8, 0xe4e4e0};

    private final List<Face> closed, hull = new ArrayList<>(), lid = new ArrayList<>(), warhead = new ArrayList<>();
    private final List<List<Face>> joined = new ArrayList<>(), loose = new ArrayList<>();
    private final TextureAtlasSprite plain;
    private final int side;
    private GeranWreck.State state;
    private float shown, seen;

    WarheadBay(GeranWreck wreck) {
        plain = Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                .apply(ResourceLocation.withDefaultNamespace("block/white_concrete"));
        closed = HornetDebris.hull(wreck);
        side = GeranWreck.shortSide(wreck.seed());
        open();
        var model = Minecraft.getInstance().getItemRenderer().getItemModelShaper()
                .getItemModel(new ItemStack(KvnMod.GERAN_WARHEAD.get()));
        for (var face : HornetSkin.original(model)) {
            var points = new ArrayList<Vertex>();
            for (var v : face.points()) points.add(new Vertex(
                    v.pos().scale(LENGTH).add(0, 0, REAR + (.5 - 1 / 16.) * LENGTH), v.u(), v.v()));
            warhead.add(new Face(points, face.normal(), face.tint()));
        }
        // The fuse in the nose is wired to a terminal block behind the charge.
        box(hull, new Vec3(-.085, .085, BACK + .004), new Vec3(.085, .135, BACK + .034), 0x2a2c2e);
        for (int i = 0; i < WIRES.length; i++) {
            double k = i - 1.5;
            Vec3 from = new Vec3(k * .046, .11, BACK + .03), to = new Vec3(k * .03, .035, 1.975);
            Vec3 bend = new Vec3(k * .075, .225 - .012 * Math.abs(k), 1.68 + .03 * k);
            var whole = new ArrayList<Face>();
            wire(whole, from, bend, to, WIRES[i]);
            joined.add(whole);
            var ends = new ArrayList<Face>();
            // Cut ends spring apart and show their copper.
            Vec3 back = new Vec3(k * .085 + .01, .245 + .012 * i, 1.585 - .014 * i);
            Vec3 front = new Vec3(k * .07 - .012, .205 + .011 * (3 - i), 1.83 + .012 * i);
            wire(ends, from, new Vec3(k * .06, .2, 1.52), back, WIRES[i]);
            wire(ends, to, new Vec3(k * .05, .19, 1.93), front, WIRES[i]);
            wire(ends, back, back, back.add(.004 * k, .016, .012), 0xd98a4a);
            wire(ends, front, front, front.add(-.004 * k, .016, -.012), 0xd98a4a);
            loose.add(ends);
        }
    }

    // Cut the cover out of the skin, give it a thickness and line the space under it.
    private void open() {
        record Side(Vec3 normal, double offset) {}
        var frame = List.of(new Side(new Vec3(1, 0, 0), HALF), new Side(new Vec3(-1, 0, 0), HALF),
                new Side(new Vec3(0, 0, 1), FRONT), new Side(new Vec3(0, 0, -1), -BACK),
                new Side(new Vec3(1, 0, 1), HALF + FRONT - CORNER), new Side(new Vec3(-1, 0, 1), HALF + FRONT - CORNER),
                new Side(new Vec3(1, 0, -1), HALF - BACK - CORNER), new Side(new Vec3(-1, 0, -1), HALF - BACK - CORNER));
        List<Face> inside = new ArrayList<>();
        for (var face : closed) (outside(face) ? hull : inside).add(face);
        for (var edge : frame) {
            var next = new ArrayList<Face>();
            for (var face : inside) face.split(edge.normal, edge.offset, next, hull);
            inside = next;
        }
        var deep = new ArrayList<Face>();
        for (var face : inside) face.split(new Vec3(0, -1, 0), -FLOOR, deep, hull);
        double rim = .02;
        for (var face : deep) {
            double height = 0;
            for (var v : face.points()) height += v.pos().y / face.points().size();
            // Ribs and wing roots inside the nose make room for the charge.
            if (height < .1) continue;
            var inner = new ArrayList<Vertex>();
            for (var v : face.points().reversed()) inner.add(paint(v.pos().subtract(0, SKIN, 0), 0x6f7270));
            lid.add(face);
            lid.add(new Face(inner, face.normal().reverse(), 255));
            var points = face.points();
            Vec3 a = points.getLast().pos();
            for (var point : points) {
                Vec3 b = point.pos();
                for (var edge : frame) {
                    if (Math.abs(edge.normal.dot(a) - edge.offset) > 1e-6 || Math.abs(edge.normal.dot(b) - edge.offset) > 1e-6) continue;
                    var out = edge.normal.normalize();
                    wall(lid, a, b, a.y - SKIN, b.y - SKIN, out, 0x9a9c98);
                    wall(hull, a, b, a.y - rim, b.y - rim, out.reverse(), 0x8d8f8b);
                    wall(hull, a.subtract(0, rim, 0), b.subtract(0, rim, 0), FLOOR, FLOOR, out.reverse(), 0x2b2d2c);
                    break;
                }
                a = b;
            }
        }
        double x = HALF, z = CORNER;
        hull.add(new Face(List.of(paint(new Vec3(-x, FLOOR, BACK + z), 0x1d1f1e), paint(new Vec3(-x, FLOOR, FRONT - z), 0x1d1f1e),
                paint(new Vec3(-x + z, FLOOR, FRONT), 0x1d1f1e), paint(new Vec3(x - z, FLOOR, FRONT), 0x1d1f1e),
                paint(new Vec3(x, FLOOR, FRONT - z), 0x1d1f1e), paint(new Vec3(x, FLOOR, BACK + z), 0x1d1f1e),
                paint(new Vec3(x - z, FLOOR, BACK), 0x1d1f1e), paint(new Vec3(-x + z, FLOOR, BACK), 0x1d1f1e)),
                new Vec3(0, 1, 0), 255));
    }

    private static boolean outside(Face face) {
        double left = 99, right = -99, top = -99, back = 99, front = -99;
        for (var v : face.points()) {
            left = Math.min(left, v.pos().x);
            right = Math.max(right, v.pos().x);
            top = Math.max(top, v.pos().y);
            back = Math.min(back, v.pos().z);
            front = Math.max(front, v.pos().z);
        }
        return left >= HALF || right <= -HALF || top <= FLOOR || back >= FRONT || front <= BACK;
    }

    private void wall(List<Face> out, Vec3 a, Vec3 b, double lowA, double lowB, Vec3 normal, int rgb) {
        out.add(new Face(List.of(paint(a, rgb), paint(b, rgb), paint(new Vec3(b.x, lowB, b.z), rgb),
                paint(new Vec3(a.x, lowA, a.z), rgb)), normal, 255));
    }

    private void box(List<Face> out, Vec3 a, Vec3 b, int rgb) {
        for (int axis = 0; axis < 3; axis++) for (Vec3 end : new Vec3[]{a, b}) {
            var points = new ArrayList<Vertex>();
            for (int i = 0; i < 4; i++) {
                boolean u = i == 1 || i == 2, v = i > 1;
                points.add(paint(axis == 0 ? new Vec3(end.x, u ? b.y : a.y, v ? b.z : a.z)
                        : axis == 1 ? new Vec3(u ? b.x : a.x, end.y, v ? b.z : a.z)
                        : new Vec3(u ? b.x : a.x, v ? b.y : a.y, end.z), rgb));
            }
            int sign = end == a ? -1 : 1;
            out.add(new Face(points, new Vec3(axis == 0 ? sign : 0, axis == 1 ? sign : 0, axis == 2 ? sign : 0), 255));
        }
    }

    // A square tube along a curve, so the wire has a thickness from every side.
    private void wire(List<Face> out, Vec3 start, Vec3 bend, Vec3 end, int rgb) {
        int steps = bend.equals(start) ? 1 : 7;
        Vec3 prev = start;
        for (int i = 1; i <= steps; i++) {
            double t = (double)i / steps;
            Vec3 next = start.lerp(bend, t).lerp(bend.lerp(end, t), t);
            for (var offset : new Vec3[]{new Vec3(.0075, 0, 0), new Vec3(0, .0055, .0055)}) for (int sign = -1; sign <= 1; sign += 2) {
                Vec3 shift = offset.scale(sign);
                Vec3 wide = offset.x == 0 ? new Vec3(.0075, 0, 0) : new Vec3(0, .0055, .0055);
                out.add(new Face(List.of(paint(prev.add(shift).subtract(wide), rgb), paint(next.add(shift).subtract(wide), rgb),
                        paint(next.add(shift).add(wide), rgb), paint(prev.add(shift).add(wide), rgb)), shift.normalize(), 255));
            }
            prev = next;
        }
    }

    private Vertex paint(Vec3 p, int rgb) { return new Vertex(p, plain.getU(.5f), plain.getV(.5f), rgb); }

    void draw(GeranWreck wreck, float partial, PoseStack pose, VertexConsumer out, int light) {
        var now = wreck.state();
        float time = wreck.tickCount + partial, done = wreck.progress() / 100f;
        if (state != now) {
            state = now;
            shown = 0;
        }
        // Work is reported in steps. Close the gap smoothly.
        shown += (done - shown) * Math.clamp((time - seen) * .3f, 0, 1);
        seen = time;
        boolean shut = now == GeranWreck.State.LIVE;
        if (shut && shown < .01f) {
            HornetSkin.draw(closed, pose, out, light);
            return;
        }
        HornetSkin.draw(hull, pose, out, light);
        pose.pushPose();
        if (shut) {
            // The edge on this side stays down while the cover is prised up.
            pose.translate(side * HALF, .15 + .06 * shown, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(-side * 62 * shown));
            pose.translate(-side * HALF, -.15, 0);
        } else {
            pose.translate(side * .62, -GeranWreck.BELLY - .125, 2.02);
            pose.mulPose(Axis.YP.rotationDegrees(side * 27));
            pose.mulPose(Axis.ZP.rotationDegrees(side * 7));
            pose.translate(0, 0, -(BACK + FRONT) / 2);
        }
        HornetSkin.draw(lid, pose, out, light);
        pose.popPose();
        int cut = now == GeranWreck.State.OPEN ? GeranWreck.wiresCut(wreck.progress()) : shut ? 0 : WIRES.length;
        for (int i = 0; i < WIRES.length; i++) HornetSkin.draw((i < cut ? loose : joined).get(i), pose, out, light);
        if (now == GeranWreck.State.EMPTY) return;
        pose.pushPose();
        if (now == GeranWreck.State.SAFE) pose.translate(0, .34 * shown, 0);
        HornetSkin.draw(warhead, pose, out, light);
        pose.popPose();
    }
}
