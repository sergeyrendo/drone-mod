package dev.kvn.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/** Draw order of the smoke quads, farthest first. Gives the same order as
 * MeshData.sortQuads, equal depths included, without an object per quad. */
public final class SmokeOrder {
    private static final int BITS=11, SIZE=1<<BITS, MASK=SIZE-1;
    private static int[] keys=new int[4096], order=new int[4096], nextKeys=new int[4096], nextOrder=new int[4096];
    private static final int[] low=new int[SIZE], middle=new int[SIZE], high=new int[SIZE];
    private SmokeOrder() {}

    /** Screens of smoke drawn on top of each other, from the last sort. */
    private static float coverage;
    public static float coverage() { return coverage; }

    // Ascending unsigned order of these keys is descending depth.
    private static int key(float depth) {
        int bits=Float.floatToIntBits(depth);
        return ~(bits ^ (bits>>31 | 0x80000000));
    }

    /** Positions are relative to the camera. Screen holds the two projection scales. */
    static int[] sort(ByteBuffer vertices,int quads,int stride,Vector3f look,float screen) {
        if (keys.length<quads) {
            int size=Math.max(quads,keys.length*2);
            keys=new int[size]; order=new int[size]; nextKeys=new int[size]; nextOrder=new int[size];
        }
        java.util.Arrays.fill(low,0);
        java.util.Arrays.fill(middle,0);
        java.util.Arrays.fill(high,0);
        float covered=0;
        long data=MemoryUtil.memAddress(vertices);
        for (int i=0;i<quads;i++,data+=4L*stride) {
            long across=data+2L*stride;
            float x0=MemoryUtil.memGetFloat(data),y0=MemoryUtil.memGetFloat(data+4),z0=MemoryUtil.memGetFloat(data+8);
            float x1=MemoryUtil.memGetFloat(across),y1=MemoryUtil.memGetFloat(across+4),z1=MemoryUtil.memGetFloat(across+8);
            float depth=look.dot((x0+x1)/2,(y0+y1)/2,(z0+z1)/2);
            int key=key(depth);
            keys[i]=key;
            order[i]=i;
            low[key&MASK]++;
            middle[key>>>BITS&MASK]++;
            high[key>>>2*BITS]++;
            if (depth>.05f) {
                float dx=x1-x0,dy=y1-y0,dz=z1-z0;
                covered+=Math.min(1,(dx*dx+dy*dy+dz*dz)*screen/(depth*depth));
            }
        }
        coverage=covered;
        pass(low,0,quads);
        pass(middle,BITS,quads);
        pass(high,2*BITS,quads);
        return order;
    }

    private static void pass(int[] count,int shift,int quads) {
        int sum=0;
        for (int i=0;i<SIZE;i++) { int n=count[i]; count[i]=sum; sum+=n; }
        for (int i=0;i<quads;i++) {
            int key=keys[i],to=count[key>>>shift&MASK]++;
            nextKeys[to]=key;
            nextOrder[to]=order[i];
        }
        var a=keys; keys=nextKeys; nextKeys=a;
        var b=order; order=nextOrder; nextOrder=b;
    }

    /** Null when there is nothing to draw. */
    public static ByteBufferBuilder.Result indices(MeshData mesh,ByteBufferBuilder memory,Vector3f look,float screen) {
        var state=mesh.drawState();
        int quads=state.vertexCount()/4;
        if (quads==0) return null;
        int[] sorted=sort(mesh.vertexBuffer(),quads,state.format().getVertexSize(),look,screen);
        boolean small=state.indexType()==VertexFormat.IndexType.SHORT;
        long out=memory.reserve(quads*6*state.indexType().bytes);
        for (int i=0;i<quads;i++) {
            int v=sorted[i]*4;
            if (small) {
                MemoryUtil.memPutShort(out,(short)v);
                MemoryUtil.memPutShort(out+2,(short)(v+1));
                MemoryUtil.memPutShort(out+4,(short)(v+2));
                MemoryUtil.memPutShort(out+6,(short)(v+2));
                MemoryUtil.memPutShort(out+8,(short)(v+3));
                MemoryUtil.memPutShort(out+10,(short)v);
                out+=12;
            } else {
                MemoryUtil.memPutInt(out,v);
                MemoryUtil.memPutInt(out+4,v+1);
                MemoryUtil.memPutInt(out+8,v+2);
                MemoryUtil.memPutInt(out+12,v+2);
                MemoryUtil.memPutInt(out+16,v+3);
                MemoryUtil.memPutInt(out+20,v);
                out+=24;
            }
        }
        return memory.build();
    }
}
