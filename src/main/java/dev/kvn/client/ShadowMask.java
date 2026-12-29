package dev.kvn.client;

import net.minecraft.client.renderer.block.model.BakedQuad;
import org.joml.Matrix4f;

import java.util.Arrays;
import java.util.List;

/** A union of projected model faces. Overlapping parts cast one shadow. */
final class ShadowMask {
    static final int SIZE = 160;
    private final int[] coverage = new int[SIZE * SIZE], tmp = new int[SIZE * SIZE];
    private final float[] u = new float[4], v = new float[4];

    void clear() { Arrays.fill(coverage, 0); }

    void project(List<BakedQuad> faces, Matrix4f m, float slope, float scaleX, float scaleZ) {
        float xx=(m.m00()+slope*m.m01())*scaleX, xy=(m.m10()+slope*m.m11())*scaleX;
        float xz=(m.m20()+slope*m.m21())*scaleX, x0=(m.m30()+slope*m.m31())*scaleX+SIZE*.5f;
        float zx=m.m02()*scaleZ, zy=m.m12()*scaleZ, zz=m.m22()*scaleZ, z0=m.m32()*scaleZ+SIZE*.5f;
        for (int i=0; i<faces.size(); i++) {
            int[] data=faces.get(i).getVertices();
            int stride=data.length/4;
            for (int j=0; j<4; j++) {
                int k=stride*j;
                float x=Float.intBitsToFloat(data[k]), y=Float.intBitsToFloat(data[k+1]), z=Float.intBitsToFloat(data[k+2]);
                u[j]=xx*x+xy*y+xz*z+x0;
                v[j]=zx*x+zy*y+zz*z+z0;
            }
            fill();
        }
    }

    // Scan convex quads, including OBJ triangles with a repeated fourth vertex.
    private void fill() {
        int first=Math.max(1,(int)Math.ceil(Math.min(Math.min(v[0],v[1]),Math.min(v[2],v[3]))-.5f));
        int end=Math.min(SIZE-1,(int)Math.ceil(Math.max(Math.max(v[0],v[1]),Math.max(v[2],v[3]))-.5f));
        for (int row=first; row<end; row++) {
            float y=row+.5f, left=SIZE, right=0;
            for (int i=0,j=3;i<4;j=i++) {
                if ((v[i]>y)==(v[j]>y)) continue;
                float x=u[i]+(u[j]-u[i])*(y-v[i])/(v[j]-v[i]);
                left=Math.min(left,x);
                right=Math.max(right,x);
            }
            left=Math.max(1,left);
            right=Math.min(SIZE-1,right);
            for (int x=(int)left; x<right; x++) {
                int index=row*SIZE+x;
                float span=Math.min(x+1,right)-Math.max(left,x);
                coverage[index]=Math.max(coverage[index],Math.round(255*span));
            }
        }
    }

    // Two separable sliding window passes, independent of the blur radius.
    int[] soften(int radius) {
        int width=radius*2+1;
        for (int line=0;line<SIZE;line++) {
            int base=line*SIZE, sum=0;
            for (int col=-radius;col<SIZE;col++) {
                if (col+radius<SIZE) sum+=coverage[base+col+radius];
                if (col>radius) sum-=coverage[base+col-radius-1];
                if (col>=0) tmp[base+col]=sum;
            }
        }
        for (int col=0;col<SIZE;col++) {
            int sum=0;
            for (int row=-radius;row<SIZE;row++) {
                if (row+radius<SIZE) sum+=tmp[(row+radius)*SIZE+col];
                if (row>radius) sum-=tmp[(row-radius-1)*SIZE+col];
                if (row>=0) coverage[row*SIZE+col]=sum/(width*width);
            }
        }
        return coverage;
    }
}
