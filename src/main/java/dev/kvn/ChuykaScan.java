package dev.kvn;

import java.util.Arrays;

/** In-game video channels, grouped in the same order as the three antenna indicators. */
public final class ChuykaScan {
    public static final int RANGE = 256;
    public static final int BAND_TICKS = 40;
    public static final int BANDS = 3, PER_BAND = 9, CHANNELS = BANDS * PER_BAND;
    private static final int[] MHZ = {
            900, 1050, 1160, 1200, 1280, 1350, 1500, 1650, 1800,
            2870, 3000, 3150, 3300, 3450, 3600, 3750, 3900, 4080,
            4860, 5000, 5200, 5400, 5600, 5700, 5800, 5900, 6060
    };

    public static int frequency(int channel) { return MHZ[channel]; }
    public static int band(int channel) { return channel / PER_BAND; }
    public static int sweep(long age) { return (int)(age / BAND_TICKS % BANDS); }

    static int channel(int identity) {
        return Math.floorMod(identity, CHANNELS);
    }

    // Each column holds the strongest transmitter on that frequency.
    private final byte[] levels = new byte[CHANNELS];
    private final int[] ids = new int[CHANNELS];
    private int manual = -1;
    private int tuned = -1;
    private int previousMask;

    boolean manual() { return manual >= 0; }
    int manualBand() { return band(manual); }
    int tuned() { return tuned; }
    int target() { return tuned < 0 ? -1 : ids[tuned]; }
    byte[] levels() { return levels.clone(); }

    void toggle(int sweep) {
        manual = manual() ? -1 : tuned >= 0 ? tuned : sweep * PER_BAND;
    }

    void step(int direction) {
        if (manual()) manual = Math.floorMod(manual + direction, CHANNELS);
    }

    void begin() {
        Arrays.fill(levels, (byte)0);
        Arrays.fill(ids, -1);
    }

    void add(int channel, int id, double distanceSquared) {
        if (distanceSquared > RANGE * RANGE) return;
        int strength = Math.max(1, (int)Math.round(100 * (1 - Math.sqrt(distanceSquared) / RANGE)));
        if (strength > levels[channel] || strength == levels[channel] && id < ids[channel]) {
            levels[channel] = (byte)strength;
            ids[channel] = id;
        }
    }

    /** Return the number of pulses only on acquisition, never on a routine repeat sweep. */
    int finish() {
        int mask = 0, strongest = -1;
        for (int i = 0; i < CHANNELS; i++) {
            if (levels[i] == 0 || manual() && i != manual) continue;
            mask |= 1 << i;
            if (strongest < 0 || levels[i] > levels[strongest]) strongest = i;
        }
        // Avoid alternating between cameras as two nearly equal signals fluctuate.
        if (manual()) tuned = manual;
        else if (strongest < 0 || tuned < 0 || levels[tuned] == 0 || levels[strongest] > levels[tuned] + 3) tuned = strongest;
        int acquired = mask & ~previousMask;
        previousMask = mask;
        return acquired == 0 ? 0 : band(Integer.numberOfTrailingZeros(acquired)) + 1;
    }
}
