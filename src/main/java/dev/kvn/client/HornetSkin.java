package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.Hornet;
import dev.kvn.WingVariant;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.IdentityHashMap;

/** Cut the actual textured triangles once per damage change, in airframe space. */
final class HornetSkin {
    static final RenderType TYPE = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
    private static final Map<Hornet, HornetSkin> cache = new WeakHashMap<>();
    private static final Map<BakedModel,List<Face>> originals = new IdentityHashMap<>();
    private static final Map<BakedModel,Panels> panels = new IdentityHashMap<>();
    private final Panels damagedPanels;
    private final BakedModel model;
    private final int[] cuts;
    private final int torn;
    final List<Face> faces;

    static void clear() {
        cache.clear();
        originals.clear();
        panels.clear();
        WreckModel.clear();
    }

    static void render(Hornet plane, ModelResourceLocation body, PoseStack pose, MultiBufferSource buffers,
                       int light, boolean damaged, float angle, float pitch, float partial) {
        var model = Minecraft.getInstance().getModelManager().getModel(body);
        var output = buffers.getBuffer(TYPE);
        var hinge = plane.variant().aileron();
        if (hinge == null || !plane.variant().geran() && angle == 0 && pitch == 0) {
            draw(damaged ? surface(model, plane, plane.holes(), plane.torn()) : original(model), pose, output, light);
            return;
        }
        Panels parts;
        if (damaged) {
            surface(model, plane, plane.holes(), plane.torn());
            parts = cache.get(plane).damagedPanels;
        } else {
            parts = panels.computeIfAbsent(model, m -> splitPanels(m, original(m), plane.variant()));
        }
        draw(parts.fixed, pose, output, light);
        if (!parts.optics.isEmpty()) {
            var center = lensCenter(plane.variant());
            pose.pushPose();
            pose.translate(center.x, center.y, center.z);
            pose.mulPose(WingControls.lensPose(plane, partial));
            pose.translate(-center.x, -center.y, -center.z);
            draw(parts.optics, pose, output, light);
            pose.popPose();
        }
        for (int sign = -1; sign <= 1; sign += 2) {
            pose.pushPose();
            pose.translate(0, hinge.y(), hinge.z());
            pose.mulPose(Axis.XP.rotation(pitch - sign * angle));
            pose.translate(0, -hinge.y(), -hinge.z());
            draw(sign < 0 ? parts.negative : parts.positive, pose, output, light);
            pose.popPose();
        }
    }

    record Panels(List<Face> fixed, List<Face> negative, List<Face> positive, List<Face> optics) {}

    private static final Vec3 PISTON_LENS = new Vec3(0, -.101, 2.316);
    private static final Vec3 JET_LENS = new Vec3(0, -.1175, 2.383);

    static Vec3 lensCenter(WingVariant variant) {
        return variant == WingVariant.GERAN_4 ? JET_LENS : PISTON_LENS;
    }

    // The sphere and the separate glass inserts extend below the mounting ring.
    // Flood only those connected components once, before damage creates new seams.
    private static void splitOptics(Panels parts, WingVariant variant) {
        var center = lensCenter(variant);
        double radius = variant == WingVariant.GERAN_4 ? .122 : .14;
        var candidates = new ArrayList<Face>();
        var moving = new HashSet<Vec3>();
        for (var face : parts.fixed) {
            if (face.points.getFirst().pos.distanceToSqr(center) > radius * radius) continue;
            candidates.add(face);
            for (var v : face.points) if (v.pos.y < center.y + .02) moving.add(v.pos);
        }
        int count;
        do {
            count = moving.size();
            for (var face : candidates) {
                if (face.points.stream().anyMatch(v -> moving.contains(v.pos)))
                    for (var v : face.points) moving.add(v.pos);
            }
        } while (moving.size() != count);
        parts.fixed.removeIf(face -> {
            if (!moving.contains(face.points.getFirst().pos)) return false;
            parts.optics.add(face);
            return true;
        });
    }

    static Panels splitPanels(BakedModel model, List<Face> faces, WingVariant variant) {
        var hinge = variant.aileron();
        var parts = new Panels(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        var aft = new Vec3(0, 0, 1);
        // Imported OBJ vertices have seven decimal digits. The span limits coincide
        // with existing mesh seams. Split only the continuous lower skin at the hinge.
        final double eps = .00002;
        for (var face : faces) {
            int sign = face.points.getFirst().pos.x < 0 ? -1 : 1;
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            boolean inside = true;
            for (var vertex : face.points) {
                var p = vertex.pos;
                double span = p.x * sign;
                // The separate panels have two rows of vertices. Exclude the
                // overlapping brackets, fin and fuselage inside the same bounds.
                if (span < hinge.root()-eps || span > hinge.tip()+eps || p.z < hinge.back()-eps
                        || !hinge.integral() && Math.min(Math.abs(p.z-hinge.back()), Math.abs(p.z-hinge.z())) > eps
                        || p.z <= hinge.z()+eps && Math.abs(p.y-hinge.y()) > hinge.halfHeight()+eps) {
                    inside = false;
                    break;
                }
                lo = Math.min(lo, p.z);
                hi = Math.max(hi, p.z);
            }
            var panel = sign < 0 ? parts.negative : parts.positive;
            // Leave the small servo link under each DARTS wing on the fixed skin.
            if (!inside || lo >= hinge.z()+eps || hinge.integral() && (lo >= hinge.z()-eps
                    || hinge.z() > 0 && lo > hinge.back()+eps)) parts.fixed.add(face);
            else if (hi <= hinge.z()+eps) panel.add(face);
            else if (hinge.integral()) face.split(aft, hinge.z(), panel, parts.fixed);
            else parts.fixed.add(face);
        }
        if (hinge.integral()) {
            var section = new HornetSection(model.getParticleIcon());
            var up = new Vec3(0, 1, 0);
            for (int sign = -1; sign <= 1; sign += 2) {
                var panel = sign < 0 ? parts.negative : parts.positive;
                var span = new Vec3(sign, 0, 0);
                section.seal(panel, aft, hinge.z(), up, panel, parts.fixed, 180);
                section.seal(panel, span, hinge.root(), up, parts.fixed, panel, 180);
                section.seal(panel, span, hinge.tip(), up, panel, parts.fixed, 180);
            }
        }
        if (variant.geran()) splitOptics(parts, variant);
        return parts;
    }

    // Reuse completed cuts both for the next impact and for the final breakup.
    // A client out of tracking range can still reconstruct the model from the packet.
    static List<Face> surface(BakedModel model, Hornet plane, int[] holes, int torn) {
        return surface(model, plane, plane == null ? null : plane.variant(), holes, torn);
    }

    static List<Face> surface(BakedModel model, Hornet plane, WingVariant variant, int[] holes, int torn) {
        var old = plane == null ? null : cache.get(plane);
        if (old != null && old.model == model && old.cuts.length <= holes.length && (old.torn & ~torn) == 0
                && Arrays.equals(old.cuts, 0, old.cuts.length, holes, 0, old.cuts.length)) {
            if (old.cuts.length == holes.length && old.torn == torn) return old.faces;
        } else {
            old = null;
        }
        var skin = new HornetSkin(model, holes, torn, old, variant);
        if (plane != null) cache.put(plane, skin);
        return skin.faces;
    }

    record Vertex(Vec3 pos, float u, float v, int rgb) {
        Vertex(Vec3 pos,float u,float v) { this(pos,u,v,0xffffff); }
        Vertex between(Vertex b, double t) {
            return new Vertex(pos.lerp(b.pos,t), (float)(u+(b.u-u)*t), (float)(v+(b.v-v)*t),
                    rgb==b.rgb ? rgb : FastColor.ARGB32.lerp((float)t,rgb,b.rgb)&0xffffff);
        }
    }

    record Face(List<Vertex> points, Vec3 normal, int tint) {
        Face color(int shade) { return new Face(points,normal,shade); }

        // Convex polygon split. Interpolate UVs on each new edge, including seams.
        void split(Vec3 n, double d, List<Face> low, List<Face> high) {
            double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
            for (Vertex v : points) {
                double s=v.pos.dot(n)-d;
                min=Math.min(min,s);
                max=Math.max(max,s);
            }
            if (max<=1e-8) { low.add(this); return; }
            if (min>=-1e-8) { high.add(this); return; }
            List<Vertex> a=new ArrayList<>(), b=new ArrayList<>();
            Vertex prev=points.getLast();
            double before=prev.pos.dot(n)-d;
            for (Vertex v : points) {
                double now=v.pos.dot(n)-d;
                if ((now>0 && before<0) || (now<0 && before>0)) {
                    var middle=prev.between(v,before/(before-now));
                    a.add(middle);
                    b.add(middle);
                }
                if (now<=0) a.add(v);
                if (now>=0) b.add(v);
                prev=v;
                before=now;
            }
            if (a.size()>=3) low.add(new Face(a,normal,tint));
            if (b.size()>=3) high.add(new Face(b,normal,tint));
        }
    }

    static List<Face> original(BakedModel model) {
        return originals.computeIfAbsent(model,HornetSkin::decode);
    }

    private HornetSkin(BakedModel model, int[] cuts, int torn, HornetSkin old, WingVariant variant) {
        this.model=model;
        this.cuts=cuts;
        this.torn=torn;
        var surface=old == null ? original(model) : old.faces;
        var section=new HornetSection(model.getParticleIcon());
        // Resolve the seam before clipping. A new hole introduces vertices inside
        // the panel that cannot be classified from the two original edge rows.
        Panels moving = variant == null || variant.aileron() == null ? null : old != null ? old.damagedPanels :
                panels.computeIfAbsent(model, m -> splitPanels(m,original(m),variant));
        for (int i=old == null ? 0 : old.cuts.length;i+3<cuts.length;i+=4) {
            var p=new Vec3(cuts[i],cuts[i+1],cuts[i+2]).scale(1.0/4096);
            var aperture=aperture(original(model),p,.049+.028*cuts[i+3],i+cuts[i]*31L+cuts[i+2]);
            if (moving == null) surface=cut(surface,aperture,section);
            else moving=new Panels(cut(moving.fixed,aperture,section),cut(moving.negative,aperture,section),
                    cut(moving.positive,aperture,section),cut(moving.optics,aperture,section));
        }
        int lost=torn & ~(old == null ? 0 : old.torn);
        for (int side=1;side>=-1;side-=2) {
            if (variant == null || (lost & (side>0 ? 1 : 2)) == 0) continue;
            if (moving == null) surface=tear(surface,variant,side,section,null);
            else moving=new Panels(tear(moving.fixed,variant,side,section,null),
                    side<0 ? tear(moving.negative,variant,side,section,null) : moving.negative,
                    side>0 ? tear(moving.positive,variant,side,section,null) : moving.positive, moving.optics);
        }
        damagedPanels=moving;
        if (moving!=null && (cuts.length!=0 || torn!=0)) {
            surface=new ArrayList<>(moving.fixed);
            surface.addAll(moving.negative);
            surface.addAll(moving.positive);
            surface.addAll(moving.optics);
        }
        faces=surface;
    }

    // The fracture runs at a slant across the root, with two bites out of its edge.
    static List<Face> tear(List<Face> faces,WingVariant variant,int side,HornetSection section,List<Face> wing) {
        var axis=new Vec3(side,.14,.11);
        double root=variant.wingRoot();
        List<Face> hull=new ArrayList<>(), whole=new ArrayList<>(), lost=wing == null ? new ArrayList<>() : wing;
        for (var face:faces) {
            boolean tail=true;
            for (var v:face.points) if (v.pos.z>=variant.wingBack()) { tail=false; break; }
            (tail ? hull : whole).add(face);
        }
        List<Face> stub=new ArrayList<>();
        double depth=variant.geran() ? .17 : .075;
        section.fracture(whole,axis,root,depth,depth*.95,variant.ordinal()*31L+side,stub,lost,120);
        if (lost.isEmpty()) return faces;
        for (int i=0;i<2;i++) {
            double z=variant.geran() ? i==0 ? .35 : -1.05 : i==0 ? .16 : -.14;
            stub=cut(stub,new Vec3(side*(root-.03),.03,z),(variant.geran() ? .19 : .1)-.04*i,side*31L+i,section);
        }
        hull.addAll(stub);
        return hull;
    }

    private static List<Face> decode(BakedModel model) {
        List<Face> surface=new ArrayList<>();
        for (var quad:model.getQuads(null,null,RandomSource.create(0))) {
            int[] raw=quad.getVertices();
            Vertex[] vertex=new Vertex[4];
            for (int i=0;i<4;i++) {
                int k=i*raw.length/4;
                var pos=new Vec3(Float.intBitsToFloat(raw[k])-.5,Float.intBitsToFloat(raw[k+1])-.5,
                        Float.intBitsToFloat(raw[k+2])-.5);
                vertex[i]=new Vertex(pos,Float.intBitsToFloat(raw[k+4]),Float.intBitsToFloat(raw[k+5]));
            }
            var origin=vertex[0].pos;
            var normal=vertex[1].pos.subtract(origin).cross(vertex[2].pos.subtract(origin));
            if (normal.lengthSqr()<1e-16) continue;
            boolean triangle=vertex[3].pos.equals(vertex[2].pos) || vertex[3].pos.equals(origin);
            // Vec3.normalize() zeroes vectors shorter than 1e-4. Small imported
            // triangles still need a unit normal for the aperture basis.
            surface.add(new Face(triangle ? List.of(vertex[0],vertex[1],vertex[2]) : List.of(vertex),
                    normal.scale(1.0/normal.length()),255));
        }
        return surface;
    }

    private record Plane(Vec3 normal, double dist) {}

    record Aperture(Vec3 center, Vec3 axis, Vec3 across, Vec3 up, double radius, List<Plane> planes) {}

    // An OBB contact can be outside the visible skin. Project to the closest
    // convex polygon, including its boundary, and cut along that face's normal.
    static Aperture aperture(List<Face> faces, Vec3 hit, double radius, long seed) {
        double best=Double.POSITIVE_INFINITY;
        Vec3 center=hit, y=new Vec3(0,1,0);
        for (Face face:faces) {
            Vec3 n=face.normal, a=face.points.getLast().pos;
            if (n.lengthSqr()<.99) continue;
            double distance=hit.subtract(a).dot(n);
            if (distance*distance>=best) continue;
            Vec3 projected=hit.subtract(n.scale(distance));
            boolean inside=true;
            for (Vertex vertex:face.points) {
                Vec3 b=vertex.pos, edge=b.subtract(a), delta=projected.subtract(a);
                if (edge.cross(delta).dot(n)<-1e-9) inside=false;
                Vec3 nearest=a.add(edge.scale(Math.clamp(delta.dot(edge)/Math.max(1e-14,edge.lengthSqr()),0,1)));
                double d=nearest.distanceToSqr(hit);
                if (d<best) { best=d; center=nearest; y=n; }
                a=b;
            }
            if (inside && distance*distance<best) { best=distance*distance; center=projected; y=n; }
        }
        y=y.normalize();
        Vec3 x=y.cross(Math.abs(y.z)<.85 ? new Vec3(0,0,1) : new Vec3(1,0,0)).normalize();
        Vec3 z=x.cross(y);
        var rng=RandomSource.create(seed);
        List<Plane> planes=new ArrayList<>();
        for (int k=0;k<12;k++) {
            double a=(k+rng.nextDouble()*.34)*Math.PI/6;
            planes.add(new Plane(x.scale(Math.cos(a)).add(z.scale(Math.sin(a)*1.13)),radius*(.78+.31*rng.nextDouble())));
        }
        return new Aperture(center,y,x,z,radius,planes);
    }

    static List<Face> cut(List<Face> surface,Vec3 p,double radius,long seed,HornetSection section) {
        return cut(surface,aperture(surface,p,radius,seed),section);
    }

    private static List<Face> cut(List<Face> surface,Aperture hole,HornetSection section) {
        if (surface.isEmpty()) return surface;
        Vec3 p=hole.center,y=hole.axis,x=hole.across,z=hole.up;
        double radius=hole.radius;
        var planes=hole.planes;
        List<Face> out=new ArrayList<>(surface.size()), near=new ArrayList<>();
        for (var f:surface) {
            if (outside(f,p,y,.58) || outside(f,p,x,radius*1.8) || outside(f,p,z,radius*1.8)) out.add(f);
            else near.add(f);
        }
        for (int layer=0;layer<3;layer++) {
            double scale=layer==0 ? 1.68 : layer==1 ? 1.22 : 1;
            List<Face> ring=new ArrayList<>();
            for (var plane:planes) {
                List<Face> inside=new ArrayList<>();
                double d=plane.normal.dot(p)+scale*plane.dist;
                for (var face:near) face.split(plane.normal,d,inside,ring);
                near=inside;
            }
            for (var face:ring) out.add(layer==0 ? face : face.color(layer==1 ? 116 : 29));
        }
        // Line the inside of the aperture, leaving the actual opening clear.
        for (var plane:planes)
            section.seal(near,plane.normal,plane.normal.dot(p)+plane.dist,y,null,out,87);
        return out;
    }

    private static boolean outside(Face face,Vec3 p,Vec3 axis,double extent) {
        boolean above=true,below=true;
        for (var v:face.points) {
            double delta=v.pos.dot(axis)-p.dot(axis);
            above &= delta>extent;
            below &= delta< -extent;
        }
        return above||below;
    }

    static void draw(List<Face> faces, PoseStack pose, VertexConsumer out, int light) {
        var matrix=pose.last();
        for (var face:faces) {
            var points=face.points;
            for (int j=1;j+1<points.size();j+=2) {
                put(points.getFirst(),face,matrix,out,light);
                put(points.get(j),face,matrix,out,light);
                put(points.get(j+1),face,matrix,out,light);
                put(points.get(Math.min(j+2,points.size()-1)),face,matrix,out,light);
            }
        }
    }

    private static void put(Vertex v,Face f,PoseStack.Pose pose,VertexConsumer out,int light) {
        out.addVertex(pose.pose(),(float)v.pos.x,(float)v.pos.y,(float)v.pos.z)
                .setColor((v.rgb>>16)*f.tint/255, (v.rgb>>8&255)*f.tint/255, (v.rgb&255)*f.tint/255,255).setUv(v.u,v.v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                .setNormal(pose,(float)f.normal.x,(float)f.normal.y,(float)f.normal.z);
    }
}
