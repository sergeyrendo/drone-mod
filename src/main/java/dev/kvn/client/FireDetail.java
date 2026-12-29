package dev.kvn.client;

import net.minecraft.client.ParticleStatus;

/** Per-view limits for Fire System effects, in blocks. No simulation settings. */
public final class FireDetail {
    private FireDetail() {}

    static final int SHELL_TICKS=40;

    // The pressure front starts immediately. Airborne material follows the light.
    static float debrisFade(float age) {
        return envelope(age,3,9);
    }

    static float sootFade(float age,boolean shell) {
        return shell ? envelope(age,9,36) : envelope(age,5,25);
    }

    private static float envelope(float age,int start,int end) {
        float f=Math.clamp((age-start)/(end-start),0f,1f);
        return f*f*(3-2*f);
    }

    // The largest density exponent is 3.4 * 2.16. Interpolating a table
    // over [0,8] keeps error below one quantisation step of the fuel texture.
    private static final float[] EXP=new float[1025];
    static {
        for (int i=0;i<EXP.length;i++) EXP[i]=(float)Math.exp(-i/128.0);
    }

    static double attenuation(double exponent) {
        double t=Math.clamp(exponent*128,0,1024);
        int i=Math.min(1023,(int)t);
        return EXP[i]+(t-i)*(EXP[i+1]-EXP[i]);
    }

    // Hold the peak through the first displayed frame, then decay continuously.
    static float flashFade(float age,int lifetime) {
        if (lifetime<=0 || age<0 || age>=lifetime) return 0;
        float remaining=Math.min(1,(lifetime-age)/Math.max(1,lifetime-1f));
        return remaining*remaining;
    }

    static float impactFade(float age,int life) {
        if (age<0 || age>=life) return 0;
        return .72f*flashFade(age,6)+.28f*flashFade(age,life);
    }

    // World-space animation shared by the refraction pass and the dust front.
    static float waveRadius(float age,float size) {
        if (age<=0 || size<=0) return 0;
        return size*1.85f*age/(1+.072f*age);
    }

    static float waveGain(float age,float size) {
        float end=waveTicks(size);
        if (age<=0 || age>=end || size<=0) return 0;
        float tail=Math.min(1,(end-age)/(.82f*end));
        return Math.min(1,age*1.8f)*tail*tail*(3-2*tail)*Math.min(1,size*.88f);
    }

    static int waveTicks(float size) { return size<.55f ? 5 : 10; }

    // Stay readable even if the whole front would be smaller than a few pixels.
    // The actual projection includes the zoom of scopes and camera mods.
    static float waveScale(float size,float blocksPerPixel) {
        return Math.max(size,blocksPerPixel*Math.min(2.1f,1.6f*(float)Math.sqrt(size)));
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
        float fuel=Math.clamp(heat,0,1);
        return Math.clamp(height*(.94f+.38f*fuel)+.94f*(float)Math.sqrt(fuel),.15f,2.75f);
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
