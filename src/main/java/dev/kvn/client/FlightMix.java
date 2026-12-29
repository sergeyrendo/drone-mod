package dev.kvn.client;

/** One listener and one moving source. Rates are per game tick, distances in blocks. */
final class FlightMix {
    float drive, air, rate=1, low, mid, high;
    boolean pass;
    int surge;
    private boolean initialized, approaching;
    private double lastDistance;
    private int lockout, transientWait;
    private float reference, load;

    // Filter both demand and rotor speed. A one-tick stick movement must not
    // jump straight from the low recording to the high recording.
    void updateFpv(float rpm, float velocity, double range) {
        load+=(rpm-load)*(rpm>load ? .34f : .28f);
        update(load,velocity,range,load>drive ? .30f : .26f);
    }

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

    // Fade to silence over the last quarter, including the slope at both ends.
    private static double edge(double blocks,int radius) {
        double t=Math.clamp((blocks/radius-.75)*4,0,1);
        return 1-t*t*(3-2*t);
    }

    static float gain(double blocks, int radius) {
        double distance=blocks/(12+radius*.016);
        return (float)(edge(blocks,radius)/Math.pow(1+distance*distance,.36));
    }

    static float fpvGain(double blocks,int radius) {
        // The near-field propeller sound drops first. Keep a quieter, more
        // gradual tail for the motor tone, continuous through ten blocks.
        double d=blocks/5.0;
        return gain(blocks,radius)*(.48f+.52f/(float)(1+d*d));
    }

    static float blastGain(double blocks,int radius) {
        double distance=blocks/230;
        return (float)(edge(blocks,radius)/Math.pow(1+distance*distance,.4));
    }
}
