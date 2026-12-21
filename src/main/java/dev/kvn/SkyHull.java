package dev.kvn;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.zip.GZIPInputStream;

/** One immutable hull mesh for every vehicle on both client and dedicated server. */
public sealed class SkyHull extends OrientedBox permits SkyTrack {
    static final Vec3 CENTER, HALF;
    private static final double[][] OUTLINE;
    final double[] track;

    static {
        float[] vertices = readHull();
        double[] min = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
        double[] max = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (int i=0; i<vertices.length; i++) {
            min[i%3] = Math.min(min[i%3],vertices[i]);
            max[i%3] = Math.max(max[i%3],vertices[i]);
        }
        Vec3 low = new Vec3(min[0],min[1],min[2]);
        Vec3 high = new Vec3(max[0],max[1],max[2]);
        CENTER = low.add(high).scale(0.5); // Model coordinates, transformed by SkyArmor.Frame.
        HALF = high.subtract(low).scale(1/32.0);
        for (int i=0; i<vertices.length; i++) {
            vertices[i] = (float)((vertices[i]-(min[i%3]+max[i%3])*0.5)/16);
        }
        if (!NativeCore.initHull(vertices)) throw new IllegalStateException("Invalid SkyRanger hull mesh");
        // F3+B shows the long plate edges, never the BVH or triangle diagonals.
        var outline = new ArrayList<double[]>();
        for (int i=0; i<vertices.length; i+=3) {
            int j = i%12==9 ? i-9 : i+3;
            double x=vertices[j]-vertices[i], y=vertices[j+1]-vertices[i+1], z=vertices[j+2]-vertices[i+2];
            if (x*x+y*y+z*z>0.36) outline.add(new double[]{
                    vertices[i],vertices[i+1],vertices[i+2],vertices[j],vertices[j+1],vertices[j+2]});
        }
        OUTLINE = outline.toArray(double[][]::new);
    }

    private static float[] readHull() {
        // Read the packaged model, independent of client resource pack overrides.
        var stream=SkyHull.class.getResourceAsStream("/assets/kvn/models/skyranger_35.mesh.gz");
        if (stream==null) throw new IllegalStateException("Missing SkyRanger mesh");
        try (var in=new DataInputStream(new GZIPInputStream(stream))) {
            in.skipNBytes(8L*in.readInt()); // Track path.
            int parts=in.readInt();
            for (int i=0; i<parts; i++) {
                String name=new String(in.readNBytes(in.readInt()),StandardCharsets.US_ASCII);
                float[] pivot={in.readFloat(),in.readFloat(),in.readFloat()};
                int quads=in.readInt();
                if (!name.equals("hull")) {
                    in.skipNBytes(80L*quads);
                    continue;
                }
                float[] vertices=new float[Math.multiplyExact(quads,12)];
                for (int j=0; j<vertices.length; j+=3) {
                    for (int k=0; k<3; k++) vertices[j+k]=pivot[k]+in.readFloat();
                    in.skipNBytes(8); // UV
                }
                return vertices;
            }
            throw new IOException("No hull in SkyRanger mesh");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    SkyHull(Vec3 center, Quaternionf rotation) {
        super(Part.BODY,28,center,HALF,rotation);
        track=null;
    }

    SkyHull(int id, Vec3 center, Vec3 half, Quaternionf rotation, double[] track) {
        super(Part.TRACK,id,center,half,rotation);
        this.track=track;
    }

    public double[][] edges() { return OUTLINE; }

    @Override public Vec3 pick(Vec3 start, Vec3 end) {
        Vec3 p=start.subtract(center), v=start.subtract(end);
        double t=NativeCore.hullContact(geometry,null,track,p.x,p.y,p.z,v.x,v.y,v.z,0,0,0);
        return t<1 ? start.lerp(end,t) : null;
    }

    @Override boolean contains(Vec3 point) {
        Vec3 p=point.subtract(center);
        return NativeCore.hullContact(geometry,null,track,p.x,p.y,p.z,0,0,0,0,0,0)==0;
    }

    @Override double contact(AABB obstacle, Vec3 offset, Vec3 travel) {
        Vec3 d=obstacle.getCenter().subtract(center).subtract(offset);
        return NativeCore.hullContact(geometry,null,track,d.x,d.y,d.z,travel.x,travel.y,travel.z,
                obstacle.getXsize()*0.5,obstacle.getYsize()*0.5,obstacle.getZsize()*0.5);
    }

    @Override double contact(OrientedBox other, Vec3 travel) {
        Vec3 d=other.center.subtract(center);
        return NativeCore.hullContact(geometry,other.geometry,track,d.x,d.y,d.z,travel.x,travel.y,travel.z,0,0,0);
    }
}
