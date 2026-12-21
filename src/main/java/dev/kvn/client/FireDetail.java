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
        int cap = distanceSquared < 24*24 ? 2 : 1;
        return Math.min(cap, requested);
    }

    public static float flameHeight(float height, float heat) {
        return Math.clamp(height*(0.70f+0.50f*Math.min(1,heat)),0.15f,2.75f);
    }

    public static int smokeLife(int requested, double distanceSquared) {
        int cap = distanceSquared < 32*32 ? 240 : distanceSquared < 64*64 ? 180 : 120;
        return Math.min(requested,cap);
    }

    public static int smokeLight(int ambient, float glow, float age, double rise) {
        float warmth = Math.max(0,1-Math.max(age/45f,(float)rise/6f));
        int emitted = Math.round(14 * Math.min(1,glow) * warmth * warmth);
        return (ambient & ~0xff) | Math.max(ambient & 0xff,emitted << 4);
    }

    public static boolean keepShadowGrid(int dx, int dy, int dz) {
        return Math.abs(dx)<=8 && Math.abs(dy)<=8 && Math.abs(dz)<=8;
    }
}
