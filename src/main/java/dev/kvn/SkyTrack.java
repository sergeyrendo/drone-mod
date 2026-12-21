package dev.kvn;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** A single solid belt bounded by the seven moving wheels and the two fixed returns. */
final class SkyTrack extends SkyHull {
    // Outer shoe contour sampled from the V5.3 path, including the 0.92 px sole.
    // Longitudinal station, lower run, upper run in model coordinates.
    private static final double[][] END = {
            {41.88,1.59,21.29}, {50.39,6.26,21.29}, {53.84,8.23,20.43},
            {55.44,9.55,19.17}, {56.69,11.31,17.37}, {57.33,13.38,15.32}
    };

    SkyTrack(int id, Vec3 center, Vec3 half, Quaternionf rotation, SkyArmor.Belt belt, double y) {
        super(id,center,half,rotation,profile(id==13 ? 0 : 1,belt,y));
    }

    private static double[] profile(int side,SkyArmor.Belt belt,double y) {
        int middle=END.length+3;
        double[] result=new double[3*(2*middle+1)];
        for (int j=-middle;j<=middle;j++) {
            int i=(j+middle)*3;
            var sample=Math.abs(j)<=3 ? null : END[Math.abs(j)-4];
            float z=sample==null ? j*12.4f : (float)Math.copySign(sample[0],j);
            double lift=Math.abs(z)<49.6 ? belt.lift(side,z) : 0;
            result[i]=z/16;
            result[i+1]=((sample==null ? 0 : sample[1])+lift-y)/16;
            result[i+2]=((sample==null ? 21.29 : sample[2])-y)/16;
        }
        return result;
    }

    @Override public double[][] edges() {
        var edges=new java.util.ArrayList<double[]>();
        for (int sign : new int[]{-1,1}) {
            double x=half.x*sign;
            for (int i=0;i<track.length;i+=3) {
                if (i==0 || i==track.length-3) {
                    edges.add(new double[]{x,track[i+1],track[i],x,track[i+2],track[i]});
                    edges.add(new double[]{-half.x,track[i+1],track[i],half.x,track[i+1],track[i]});
                }
                if (i>0) for (int k=1;k<=2;k++) edges.add(new double[]{
                        x,track[i+k-3],track[i-3],x,track[i+k],track[i]});
            }
        }
        return edges.toArray(double[][]::new);
    }
}
