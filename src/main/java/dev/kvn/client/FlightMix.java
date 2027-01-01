package dev.kvn.client;

/** One listener and one moving source. Rates are per game tick, distances in blocks. */
final class FlightMix {
    // A fast pass can change the delayed source distance by almost ten blocks per tick.
    static final int CUT_DISTANCE = 10;
    float drive, air, rate=1, low, mid, high, dive;
    boolean pass;
    int surge;
    private boolean initialized, approaching;
    private double lastDistance;
    private int lockout, transientWait;
    private float reference, load;

    // Filter both demand and rotor speed. A one-tick stick movement must not
    // jump straight from the low recording to the high recording.
    void updateFpv(float rpm, float velocity, double range) {
        load+=Math.clamp((rpm-load)*.24f,-.048f,.042f);
        update(load,velocity,range,.235f);
    }

    // Continuous sweep. The three loops have different fundamental
    // frequencies, so DroneAudio tunes each one to the same rotating shaft.
    float rotorPitch() { return .76f+drive*(.46f+.24f*drive); }

    void update(float rpm, float velocity, double range, float response) {
        update(rpm, velocity, range, response, 14);
    }

    private static final int JET_PASS_RADIUS = 96;

    void updateJet(float rpm, float velocity, double range) {
        update(rpm, velocity, range, .18f, JET_PASS_RADIUS);
    }

    static float jetPassGain(double range) {
        return 1 - ramp(range, 16, JET_PASS_RADIUS);
    }

    private void update(float rpm, float velocity, double range, float response, int passRadius) {
        double delta=initialized ? range-lastDistance : 0;
        // The change in delayed range can exceed actual travel on fast approaches.
        boolean cut=Math.abs(delta)>Math.max(CUT_DISTANCE,1.8*velocity);
        lastDistance=range;
        pass=false;
        if (cut || range>passRadius+5 || velocity<.22f) approaching=false;
        if (lockout>0) lockout--;
        if (!cut && lockout==0 && velocity>.36f && range<passRadius) {
            if (delta<-.16) approaching=true;
            if (approaching && delta>.025) {
                pass=true;
                approaching=false;
                lockout=19;
            }
        }
        rate=cut ? 1 : rate+.43f*(DroneAudio.doppler(Math.clamp(delta,-CUT_DISTANCE,CUT_DISTANCE))-rate);
        drive+=response*(rpm-drive);
        float flow=Math.clamp((velocity-.035f)/1.48f,0,1);
        air+=(flow-air)*(flow>air ? .23f : .35f);
        if (air<.002f) air=0;

        surge=0;
        if (transientWait>0) transientWait--;
        if (initialized && transientWait==0 && rpm>.04f && reference>.06f && Math.abs(rpm-reference)>.105f) {
            surge=rpm>reference ? 1 : -1;
            transientWait=20;
            reference=rpm;
        }
        reference=initialized ? reference+.22f*(rpm-reference) : rpm;
        initialized=true;
        // Equal power across three overlapping motor bands.
        float u=Math.clamp(Math.abs(drive-.53f)/.41f,0,1);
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

    static float droneGain(double blocks,int radius) {
        // Near prop wash and the longer carrying motor tone share a smooth
        // envelope. Leave headroom beyond 1024 before the final fade.
        double near=blocks/9, far=blocks/102;
        return (float)(edge(blocks,radius)*(.23/(1+near*near)+.77/Math.pow(1+far*far,.40)));
    }

    private static float ramp(double value, double from, double to) {
        double t=Math.clamp((value-from)/(to-from),0,1);
        return (float)(t*t*(3-2*t));
    }

    static float geranGain(double blocks, int radius) {
        double near=blocks/11, far=blocks/172;
        return (float)((1-ramp(blocks,radius/1.1,radius))*
                (.2/(1+near*near)+.8/Math.pow(1+far*far,.315)));
    }

    static float whistle(double blocks) {
        return .51f*(1-ramp(blocks,15,185))+.49f*(1-ramp(blocks,175,650));
    }

    void descend(double fall, float speed) {
        // Both quantities are taken at the delayed emission time. Reject
        // minor changes in height, level flight and noisy one-tick corrections.
        double ratio=fall/Math.max(.1,speed);
        float target=ramp(ratio,.18,.62)*ramp(speed,.65,2.05);
        dive+=(target-dive)*(target>dive ? .24f : .32f);
        if (dive<.007f) dive=0;
    }

    static float blastGain(double blocks,int radius) {
        double distance=blocks/230;
        return (float)(edge(blocks,radius)/Math.pow(1+distance*distance,.4));
    }
}
