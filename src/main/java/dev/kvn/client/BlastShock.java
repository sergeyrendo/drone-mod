package dev.kvn.client;

import dev.kvn.KvnMod;
import net.minecraft.client.resources.sounds.SoundInstance;

/** Short, local effects of an arriving drone blast. One envelope per sense, in game ticks. */
public final class BlastShock {
    static final BlastShock listener=new BlastShock();
    private static final int EYES=28, EARS=68;
    private float sight, hearing;

    static float proximity(double distance) {
        return smooth((float)((24-distance)/20));
    }

    private static float smooth(float x) {
        x=Math.clamp(x,0,1);
        return x*x*(3-2*x);
    }

    void hit(float proximity,boolean wall,float gain) {
        float strength=proximity*(wall ? .24f : 1)*Math.clamp(gain,0,1);
        // A weaker, later hit must never prolong a stronger blackout.
        sight=Math.max(sight,EYES*strength);
        hearing=Math.max(hearing,EARS*strength);
    }

    void tick() {
        sight=Math.max(0,sight-1);
        hearing=Math.max(0,hearing-1);
    }

    void clear() { sight=hearing=0; }
    float darkness(float partial) { return .82f*smooth((sight-partial)/EYES); }
    float worldGain() { return 1-.88f*smooth(hearing/EARS); }

    public static boolean muffled() { return listener.hearing>0; }

    public static boolean affected(SoundInstance sound) {
        if (sound.isRelative()) return false;
        return switch (sound.getSource()) {
            case BLOCKS -> !sound.getLocation().getNamespace().equals(KvnMod.ID)
                    || !sound.getLocation().getPath().startsWith("flight_")
                    || !sound.getLocation().getPath().contains("blast");
            case HOSTILE, NEUTRAL, PLAYERS, AMBIENT, WEATHER -> true;
            default -> false;
        };
    }

    public static float volume(SoundInstance sound,float level) {
        return muffled() && affected(sound) ? level*listener.worldGain() : level;
    }
}
