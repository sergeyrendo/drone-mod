package dev.kvn.client;

import net.minecraft.client.ParticleStatus;

/** Per-view limits for Fire System effects, in blocks. No simulation settings. */
public final class FireDetail {
    private FireDetail() {}

    public static int budget(ParticleStatus quality, int full) {
        return switch (quality) {
            case ALL -> full;
            case DECREASED -> full / 2;
            case MINIMAL -> full / 4;
        };
    }

    public static float fade(double distanceSquared, double end) {
        if (!(end > 0) || distanceSquared >= end * end) return 0;
        double t = Math.min(1, (1 - Math.sqrt(distanceSquared) / end) * 3);
        return (float)(t * t * (3 - 2 * t));
    }

    public static int tongues(int requested, double distanceSquared) {
        int cap = distanceSquared < 16*16 ? 4 : distanceSquared < 40*40 ? 2 : 1;
        return Math.min(cap, requested);
    }
}
