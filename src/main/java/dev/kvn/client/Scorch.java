package dev.kvn.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import static dev.kvn.client.HornetSkin.Face;
import static dev.kvn.client.HornetSkin.Vertex;

/** Bake a continuous burn front into each fragment once, in its original UV space. */
final class Scorch {
    private Scorch() {}

    static List<Face> apply(List<Face> faces, Vector3f extent, int id, boolean wreck) {
        if (faces.isEmpty()) return faces;
        Vec3 anchor = faces.getFirst().points().getFirst().pos();
        double phase = id * .753 + 17 * anchor.x + 31 * anchor.y + 13 * anchor.z;
        var axis = new Vec3(Math.cos(phase), Math.sin(phase * 1.7), Math.sin(phase));
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        for (Face face : faces) for (Vertex vertex : face.points()) {
            double d = axis.dot(vertex.pos());
            low = Math.min(low,d);
            high = Math.max(high,d);
        }
        double span = high-low;
        if (span < 1e-7) return faces;
        // Add samples to long uninterrupted sheets, keeping the outer silhouette intact. Scraps have short ones.
        List<Face> strips = new ArrayList<>(faces.size()), rest = faces;
        int bands = extent.length() < .8f ? 2 : 5;
        for (int i=1;i<bands;i++) {
            List<Face> next = new ArrayList<>();
            for (Face face : rest) face.split(axis,low+span*i/bands,strips,next);
            rest = next;
        }
        strips.addAll(rest);
        double frequency = 10 / Math.max(.18,extent.length());
        double edge = (wreck ? .43 : .61) + .07*Math.cos(phase*3);
        List<Face> result = new ArrayList<>(strips.size());
        for (Face face : strips) {
            var points = new ArrayList<Vertex>(face.points().size());
            for (Vertex v : face.points()) {
                Vec3 p = v.pos();
                double x = p.x*frequency, y = p.y*frequency, z = p.z*frequency;
                double patch = .10*Math.sin(x+2*y+phase)*Math.cos(1.7*z-phase)
                        + .044*Math.cos(x*3.7-y*2.1+z*4.8);
                double burn = Math.clamp(.5+(edge + patch - (axis.dot(p)-low)/span)*3.6,0,1);
                double brown = 4*burn*(1-burn);
                int r = (int)(253 - 211*burn);
                int g = (int)(252 - 214*burn - 39*brown);
                int b = (int)(251 - 216*burn - 61*brown);
                points.add(new Vertex(p,v.u(),v.v(),r<<16 | g<<8 | b));
            }
            result.add(new Face(points,face.normal(),face.tint()));
        }
        return result;
    }
}
