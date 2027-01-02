package dev.kvn.client;

import net.minecraft.world.phys.Vec3;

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
        // A Geran covers the last hundred blocks in under a second. Spread the
        // close rise over the whole approach, so that it never bursts in.
        double near=blocks/42, far=blocks/172;
        return (float)((1-ramp(blocks,radius/1.1,radius))*
                (.2/(1+near*near)+.8/Math.pow(1+far*far,.315)));
    }

    // A carburettor engine never holds its revs exactly. Periods share no
    // common multiple, so the seven-second loops do not repeat audibly.
    static float hunting(int tick,int id) {
        double t=tick*Math.PI/10+id*2.399;
        return (float)(.45*Math.sin(t*.57)+.33*Math.sin(t*.223+1.3)+.22*Math.sin(t*.091+4.1));
    }

    // Wind carries a distant motor in swells. Close by only the engine is heard.
    static float drift(double blocks,int tick,int id) {
        return 1+(.03f+.19f*ramp(blocks,150,900))*hunting(tick*3/4,id+5);
    }

    static final int WHISTLE_RADIUS = 260;

    // Loudness of a whole pass, set by how close the aircraft will come.
    static float whistlePassGain(double clearance) {
        return 1-ramp(clearance,100,WHISTLE_RADIUS);
    }

    // Nearest approach of a straight path. The offset and velocity are those
    // at the moment of emission, relative to a listener standing still.
    static double clearance(Vec3 offset,Vec3 velocity) {
        return offset.add(velocity.scale(untilAbeam(offset,velocity))).length();
    }

    private static double untilAbeam(Vec3 offset,Vec3 velocity) {
        return -offset.dot(velocity)/Math.max(1e-6,velocity.lengthSqr());
    }

    // Ticks until the sound made at the nearest point is heard. It has a
    // shorter way to travel than the sound arriving at this moment.
    static double passArrival(Vec3 offset,Vec3 velocity) {
        return untilAbeam(offset,velocity)+(clearance(offset,velocity)-offset.length())*20/343;
    }

    static float whistle(double blocks) {
        return .51f*(1-ramp(blocks,15,360))+.49f*(1-ramp(blocks,175,650));
    }

    void descend(double fall, float speed) {
        // Both quantities are taken at the delayed emission time. Reject
        // minor changes in height, level flight and noisy one-tick corrections.
        // The roar grows with the dive angle and is only complete straight down.
        double angle=Math.toDegrees(Math.asin(Math.clamp(fall/Math.max(.1,speed),0,1)));
        float target=ramp(angle,30,86)*ramp(speed,.65,2.05);
        dive+=(target-dive)*(target>dive ? .10f : .14f);
        if (target==0 && dive<.007f) dive=0;
    }

    static float blastGain(double blocks,int radius) {
        double distance=blocks/230;
        return (float)(edge(blocks,radius)/Math.pow(1+distance*distance,.4));
    }
}
