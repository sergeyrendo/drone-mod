package dev.kvn.client;

/** One listener and one moving source. Rates are per game tick, distances in blocks. */
final class FlightMix {
    float drive, air, rate=1, low, mid, high;
    boolean pass;
    int surge;
    private boolean initialized, approaching;
    private double lastDistance;
    private int lockout, transientWait;
    private float reference;

    void update(float rpm, float velocity, double range, float response) {
        double delta=initialized ? range-lastDistance : 0;
        boolean cut=Math.abs(delta)>6;
        lastDistance=range;
        pass=false;
        if (cut || range>19 || velocity<.22f) approaching=false;
        if (lockout>0) lockout--;
        if (!cut && lockout==0 && velocity>.36f && range<14) {
            if (delta<-.16) approaching=true;
            if (approaching && delta>.025) {
                pass=true;
                approaching=false;
                lockout=19;
            }
        }
        rate=cut ? 1 : rate+.43f*(DroneAudio.doppler(delta)-rate);
        drive+=response*(rpm-drive);
        float flow=Math.clamp((velocity-.035f)/1.48f,0,1);
        air+=(flow-air)*(flow>air ? .23f : .35f);
        if (air<.002f) air=0;

        surge=0;
        if (transientWait>0) transientWait--;
        if (initialized && transientWait==0 && rpm>.04f && reference>.06f && Math.abs(rpm-reference)>.105f) {
            surge=rpm>reference ? 1 : -1;
            transientWait=9;
            reference=rpm;
        }
        reference=initialized ? reference+.22f*(rpm-reference) : rpm;
        initialized=true;
        // Equal power across three overlapping motor bands.
        float u=Math.clamp((Math.abs(drive-.53f)-.035f)/.31f,0,1);
        float side=(float)Math.sin(Math.PI*.5*u*u*(3-2*u));
        low=drive<.53f ? side : 0;
        high=drive>.53f ? side : 0;
        mid=(float)Math.sqrt(Math.max(0,1-side*side));
    }

    // Soft near field, geometric spreading, then a smooth fade before tracking ends.
    static float gain(double blocks, int radius) {
        double x=Math.max(0,blocks)/radius;
        if (x>=1) return 0;
        double edge=Math.clamp((x-.62)/.38,0,1);
        double distance=blocks/(radius*.074);
        return (float)((1-edge*edge*(3-2*edge))/Math.pow(1+distance*distance,.43));
    }
}
