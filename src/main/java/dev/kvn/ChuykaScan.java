package dev.kvn;

/** Receiver state shared with the scanner and the HUD packet encoder. */
public final class ChuykaScan {
    public static final int RANGE = 256;
    public static final int SEARCH_TICKS = 20;
    public static final int BAND_TICKS = 40; // Display cursor and initial VRX band.
    public static final int BANDS = 3, PER_BAND = 9, CHANNELS = BANDS * PER_BAND;
    // Manual channel, tuned channel, previous mask, channel levels, transmitter IDs.
    private static final int LEVELS = 3, IDS = LEVELS + CHANNELS;
    private final int[] state = new int[IDS + CHANNELS];

    public ChuykaScan() {
        state[0] = state[1] = -1;
        begin();
    }

    public static int frequency(int channel) {
        return NativeCore.frequency(java.util.Objects.checkIndex(channel, CHANNELS));
    }
    public static int band(int channel) { return channel / PER_BAND; }
    public static int sweep(long age) { return NativeCore.sweep(age); }
    static int channel(int identity) { return NativeCore.channel(identity); }

    boolean manual() { return state[0] >= 0; }
    int tuned() { return state[1]; }
    int target() { return tuned() < 0 ? -1 : state[IDS + tuned()]; }

    byte[] levels() {
        byte[] levels = new byte[CHANNELS];
        for (int i = 0; i < CHANNELS; i++) levels[i] = (byte)state[LEVELS + i];
        return levels;
    }

    void toggle(int sweep) { NativeCore.toggle(state, sweep); }
    void step(int direction) { NativeCore.tune(state, direction); }
    void begin() { NativeCore.begin(state); }
    void add(int channel, int id, double distanceSquared) { NativeCore.add(state, channel, id, distanceSquared); }
    int finish() { return NativeCore.finish(state); }
}
