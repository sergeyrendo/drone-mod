package dev.kvn.client;

import it.unimi.dsi.fastutil.HashCommon;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static dev.kvn.client.HornetSkin.Face;
import static dev.kvn.client.HornetSkin.Vertex;

/** Solid, textured fracture surfaces. Scan strips follow the contour, including
 * the concave edges at the wing roots and gaps left by earlier hits. */
final class HornetSection {
    private static final double EPS=1e-7;
    private final TextureAtlasSprite atlas;

    HornetSection(TextureAtlasSprite atlas) { this.atlas=atlas; }

    private record Edge(Vec3 a,Vec3 b,double start,double end) {
        Vec3 at(double u) { return a.lerp(b,(u-start)/(end-start)); }
        boolean continues(Edge other,double left,double right) {
            return this==other || at(left).distanceToSqr(other.at(left))<EPS*EPS
                    && at(right).distanceToSqr(other.at(right))<EPS*EPS;
        }
    }

    // Recover the cut edge of every clipped face. UV seams can have separate
    // vertices at the same position, so don't depend on shared vertex indices.
    void seal(List<Face> cut, Vec3 axis, double offset, Vec3 thickness,
              List<Face> low, List<Face> high, int shade) {
        Vec3 n=axis.normalize();
        Vec3 across=thickness.cross(n).normalize();
        Vec3 up=n.cross(across);
        var edges=new ArrayList<Edge>();
        var stops=new TreeSet<Double>();
        for (var face:cut) {
            var points=face.points();
            Vec3 a=points.getLast().pos();
            boolean on=Math.abs(axis.dot(a)-offset)<EPS;
            for (var vertex:points) {
                Vec3 b=vertex.pos();
                boolean next=Math.abs(axis.dot(b)-offset)<EPS;
                if (on && next) {
                    double u=across.dot(a),v=across.dot(b);
                    if (Math.abs(u-v)>EPS) {
                        edges.add(u<v ? new Edge(a,b,u,v) : new Edge(b,a,v,u));
                        stops.add(u);
                        stops.add(v);
                    }
                }
                a=b;
                on=next;
            }
        }
        if (edges.size()<2) return;
        // An empty final interval flushes the last strip.
        stops.add(Double.POSITIVE_INFINITY);
        double left=stops.first(),start=left;
        Edge lower=null,upper=null;
        for (double right:stops) {
            if (right-left<EPS) continue;
            double mid=(left+right)*.5;
            Edge bottom=null,top=null;
            double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
            for (var edge:edges) {
                if (edge.start>mid || edge.end<mid) continue;
                double height=up.dot(edge.at(mid));
                if (height<min) { bottom=edge; min=height; }
                if (height>max) { top=edge; max=height; }
            }
            // Merge coplanar strips across triangle seams. Otherwise every
            // subsequent cut subdivides all earlier caps again.
            boolean solid=max-min>EPS;
            if (lower!=null && solid && lower.continues(bottom,left,right) && upper.continues(top,left,right)) {
                left=right;
                continue;
            }
            if (lower!=null) {
                var a=vertex(lower.at(start),across,up);
                var b=vertex(lower.at(left),across,up);
                var c=vertex(upper.at(left),across,up);
                var d=vertex(upper.at(start),across,up);
                if (low!=null) low.add(new Face(List.of(a,b,c,d),n,shade));
                if (high!=null) high.add(new Face(List.of(d,c,b,a),n.reverse(),shade));
            }
            lower=solid ? bottom : null;
            upper=solid ? top : null;
            start=left;
            left=right;
        }
    }

    /**
     * Breaks a skin along a jagged line that wanders up to {@code depth} to both sides of a plane, with a tooth about
     * every {@code step}. The line depends only on these and the seed, so panels that are cut apart from the hull, and a wreck and its flying tips, get the same teeth.
     */
    void fracture(List<Face> faces, Vec3 axis, double offset, double depth, double step, long seed,
                  List<Face> low, List<Face> high, int shade) {
        double length=axis.length();
        Vec3 n=axis.scale(1/length), thickness=Math.abs(n.y)>.7 ? new Vec3(1,0,0) : new Vec3(0,1,0);
        Vec3 across=thickness.cross(n).normalize();
        double plane=offset/length, left=Double.POSITIVE_INFINITY, right=Double.NEGATIVE_INFINITY;
        List<Face> rest=new ArrayList<>();
        for (var face:faces) {
            double near=Double.POSITIVE_INFINITY, far=Double.NEGATIVE_INFINITY;
            for (var v:face.points()) {
                double d=n.dot(v.pos())-plane;
                near=Math.min(near,d);
                far=Math.max(far,d);
            }
            if (far<=-depth) low.add(face);
            else if (near>=depth) high.add(face);
            else {
                rest.add(face);
                for (var v:face.points()) {
                    double u=across.dot(v.pos());
                    left=Math.min(left,u);
                    right=Math.max(right,u);
                }
            }
        }
        if (rest.isEmpty()) return;
        // Every strip between two teeth is cut by its own slanted plane. Neighbours meet on the line between them.
        for (long i=(long)Math.floor(left/step)-1; !rest.isEmpty(); i++) {
            double a=knot(seed,i,step), b=knot(seed,i+1,step);
            if (b<=left) continue;
            List<Face> strip=rest, next=new ArrayList<>();
            if (b<right) {
                strip=new ArrayList<>();
                for (var face:rest) face.split(across,b,strip,next);
            }
            double from=depth*tooth(seed,i), slope=(depth*tooth(seed,i+1)-from)/(b-a);
            Vec3 cut=n.subtract(across.scale(slope));
            double at=plane+from-slope*a;
            List<Face> below=new ArrayList<>();
            for (var face:strip) face.split(cut,at,below,high);
            seal(below,cut,at,thickness,below,high,shade);
            low.addAll(below);
            rest=next;
        }
    }

    private static double knot(long seed,long i,double step) { return step*(i+.38*noise(seed,2*i)); }

    // Mostly small teeth, with a deep notch or a long splinter now and then.
    private static double tooth(long seed,long i) {
        double v=noise(seed,2*i+1);
        return v*(.35+.65*Math.abs(v));
    }

    private static double noise(long seed,long i) {
        long h=HashCommon.murmurHash3(seed*0x9e3779b97f4a7c15L+i);
        return (h>>11)*0x1p-52;
    }

    // Short bent strips inside the damaged skin. Two crossing ribbons keep
    // the lead visible from above and from the side as the fragment spins.
    void lead(List<Face> out, Vec3 start, Vec3 elbow, Vec3 end) {
        var prev = start;
        for (int i=1; i<=6; i++) {
            double t = i/6.;
            var next = start.lerp(elbow,t).lerp(elbow.lerp(end,t),t);
            for (var width : new Vec3[]{new Vec3(.009,0,0),new Vec3(0,.009,0)}) {
                var normal = next.subtract(prev).cross(width).normalize();
                out.add(new Face(List.of(wire(prev.subtract(width)),wire(next.subtract(width)),
                        wire(next.add(width)),wire(prev.add(width))),normal,68));
            }
            prev = next;
        }
    }

    private Vertex wire(Vec3 p) { return new Vertex(p,atlas.getU(.14f),atlas.getV(.125f)); }

    // Reuse the opaque speckled part of the airframe paint for the dark core.
    private Vertex vertex(Vec3 p,Vec3 across,Vec3 up) {
        // The adjacent row in the atlas contains black lens and antenna pixels.
        // Keep a texel of padding inside the 18 x 8 grey panel, even at the tips.
        float u=(float)(.14+.105*Math.sin(across.dot(p)*14));
        float v=(float)(.125+.079*Math.sin(up.dot(p)*19));
        return new Vertex(p,atlas.getU(u),atlas.getV(v));
    }
}
