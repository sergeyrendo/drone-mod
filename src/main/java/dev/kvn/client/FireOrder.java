package dev.kvn.client;

import dev.kvn.NativeLoader;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;

/** Reuse the distance already measured by AFS, select only the closest display budget. */
public final class FireOrder {
    static { NativeLoader.load(); }
    private static native boolean select(ByteBuffer buffer, int count, int limit);
    private ByteBuffer keys = ByteBuffer.allocateDirect(512*Long.BYTES).order(ByteOrder.nativeOrder());
    private Object[] selected = new Object[240];
    private int count;

    public void begin() { count=0; }

    public void record(double distanceSquared) {
        if (count == keys.capacity()/Long.BYTES) {
            ByteBuffer grown=ByteBuffer.allocateDirect(keys.capacity()*2).order(ByteOrder.nativeOrder());
            grown.put(keys.clear());
            keys=grown.clear();
        }
        long distance = Float.floatToRawIntBits((float)distanceSquared);
        keys.putLong(count*Long.BYTES,(distance << 32) | count);
        count++;
    }

    public void nearest(ArrayList<Object> cells, Comparator<Object> byDistance, int limit) {
        int keep=Math.min(limit,cells.size());
        if (cells.size()<32 || count!=cells.size() || !select(keys,count,keep)) {
            cells.sort(byDistance);
            if (cells.size()>keep) cells.subList(keep,cells.size()).clear();
            return;
        }
        if (selected.length < keep) selected = new Object[keep];
        for (int i=0; i<keep; i++) selected[i]=cells.get((int)keys.getLong(i*Long.BYTES));
        cells.clear();
        for (int i=0; i<keep; i++) {
            cells.add(selected[i]);
            selected[i]=null;
        }
    }
}
