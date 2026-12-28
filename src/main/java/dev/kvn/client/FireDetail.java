package dev.kvn.client;

import net.minecraft.client.ParticleStatus;

/** Per-view limits for Fire System effects, in blocks. No simulation settings. */
public final class FireDetail {
    private FireDetail() {}

    // Hold the peak through the first displayed frame, then decay continuously.
    static float flashFade(float age,int lifetime) {
        if (lifetime<=0 || age<0 || age>=lifetime) return 0;
        float remaining=Math.min(1,(lifetime-age)/Math.max(1,lifetime-1f));
        return remaining*remaining;
    }

    public static float soundGain(double power) {
        return (float)Math.sqrt(power/(1.3+power));
    }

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

    public static int layers(double distanceSquared, int extra) {
        if (distanceSquared<12*12 && extra>=7) return 8;
        if (distanceSquared<24*24 && extra>=3) return 4;
        if (distanceSquared<40*40 && extra>=1) return 2;
        return 1;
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
