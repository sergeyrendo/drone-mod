package dev.kvn.client;

import dev.kvn.SkyBurst;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.PriorityQueue;

import static dev.kvn.KvnMod.*;
import static dev.kvn.SkyBurst.Kind.*;

/** Mono world sources. Direction and attenuation follow the listener, including F5. */
final class SkyAudio {
    private record Wave(long arrival,SkyBurst burst) {}
    private static final PriorityQueue<Wave> waves=new PriorityQueue<>(Comparator.comparingLong(Wave::arrival));
    private static final LinkedHashMap<Long,Vec3> salvos=new LinkedHashMap<>();

    static void clear() {
        waves.clear();
        salvos.clear();
    }

    static void tick(Minecraft mc) {
        if (mc.level==null) return;
        while (!waves.isEmpty() && waves.peek().arrival<=mc.level.getGameTime())
            shell(mc,waves.remove().burst);
    }

    // A tightly grouped four-barrel salvo should not play the same impulse
    // four times at full volume. Separate impacts still have their own source.
    static boolean newImpact(SkyBurst burst) {
        long key=burst.round()&~3L;
        var previous=salvos.get(key);
        if (previous!=null && previous.distanceToSqr(burst.point())<16) return false;
        salvos.put(key,burst.point());
        if (salvos.size()>128) salvos.pollFirstEntry();
        return true;
    }

    // OpenAL also applies the linear distance factor out to 2048 blocks.
    static float shellGain(double distance,boolean air,boolean blocked) {
        return (air ? 1f : 0.80f)*(blocked ? 0.28f : 1f)/(1f+(float)distance/320f);
    }

    static float farMix(double distance,boolean blocked) {
        float t=Math.clamp((float)(distance-40)/260f,0f,1f);
        float mix=t*t*(3-2*t);
        return blocked ? 0.97f+0.03f*mix : mix;
    }

    private static void shell(Minecraft mc,SkyBurst burst) {
        var eye=mc.gameRenderer.getMainCamera().getPosition();
        var p=burst.point();
        double distance=eye.distanceTo(p);
        if (distance>=1152 || mc.getCameraEntity()==null) return;
        // The listener may have taken cover while the wave was travelling.
        boolean blocked=burst.behindCover(mc.level,eye,mc.getCameraEntity());
        boolean air=burst.kind()==AIRBURST || burst.kind()==HORNET_HIT;
        float gain=shellGain(distance,air,blocked);
        float far=farMix(distance,blocked);
        var random=RandomSource.create(0x9e3779b97f4a7c15L*burst.round()+burst.kind().ordinal());
        if (far<1) sound(mc,p,PANTSIR_SHELL.get(),SoundSource.BLOCKS,gain*(float)Math.sqrt(1-far),0,random);
        if (far>0) sound(mc,p,PANTSIR_SHELL_FAR.get(),SoundSource.BLOCKS,gain*(float)Math.sqrt(far),0,random);
    }

    static void play(Minecraft mc,SkyBurst burst,double distance) {
        float[] cue = new float[4];
        boolean salvo=burst.kind()==SALVO, launch=burst.kind()==LAUNCH,
                explosion=burst.kind()==MISSILE_BLAST || burst.kind()==HORNET_MISSILE;
        if (salvo && (burst.round()&3)!=0) return;
        boolean shot=burst.kind()==SHOT || salvo || launch;
        NativeClient.cue(distance, shot, burst.kind()==AIRBURST || burst.kind()==HORNET_HIT || explosion, cue);
        if (cue[2] == 0) return;
        int delay = (int) cue[0];
        if (!shot && burst.pantsirShell()) {
            if (!newImpact(burst)) return;
            if (delay==0) shell(mc,burst);
            else waves.add(new Wave(mc.level.getGameTime()+delay,burst));
            return;
        }
        float far = cue[1];
        var p=burst.point();
        var random=RandomSource.create(0x9e3779b97f4a7c15L*burst.round()+burst.kind().ordinal());
        if (launch) {
            sound(mc,p,PANTSIR_LAUNCH.get(),SoundSource.PLAYERS,cue[2],delay,random);
            return;
        }
        if (cue[3]>0.015f) {
            sound(mc,p,(burst.kind()==METAL?SKY_METAL:SKY_STRIKE).get(),
                    SoundSource.BLOCKS,cue[3],delay,random);
            delay++;
        }
        var source=shot ? SoundSource.PLAYERS : SoundSource.BLOCKS;
        var nearSample=salvo ? PANTSIR_GUN : explosion ? PANTSIR_BLAST : shot ? SKY_GUN : SKY_BLAST;
        var farSample=salvo ? PANTSIR_GUN_FAR : explosion ? PANTSIR_BLAST_FAR : shot ? SKY_GUN_FAR : SKY_BLAST_FAR;
        if (far<0.999f) sound(mc,p,nearSample.get(),source,
                cue[2]*(float)Math.sqrt(1-far),delay,random);
        if (far>0.001f) sound(mc,p,farSample.get(),source,
                cue[2]*(float)Math.sqrt(far),delay,random);
    }

    private static void sound(Minecraft mc,Vec3 p,SoundEvent event,SoundSource source,float gain,
                              int delay,RandomSource random) {
        var cue=new SimpleSoundInstance(event,source,gain,0.975f+random.nextFloat()*0.05f,random,p.x,p.y,p.z);
        if (delay==0) mc.getSoundManager().play(cue);
        else mc.getSoundManager().playDelayed(cue,delay);
    }
}
