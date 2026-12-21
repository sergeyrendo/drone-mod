package dev.kvn.client;

import dev.kvn.SkyBurst;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import static dev.kvn.KvnMod.*;
import static dev.kvn.SkyBurst.Kind.*;

/** Mono world sources. Direction and attenuation follow the listener, including F5. */
final class SkyAudio {
    static void play(Minecraft mc,SkyBurst burst,double distance) {
        float[] cue = new float[4];
        boolean salvo=burst.kind()==SALVO, launch=burst.kind()==LAUNCH,
                explosion=burst.kind()==MISSILE_BLAST || burst.kind()==HORNET_MISSILE;
        if (salvo && (burst.round()&3)!=0) return;
        boolean shot=burst.kind()==SHOT || salvo || launch;
        boolean shell=!shot && burst.pantsirShell();
        NativeClient.cue(distance, shot, burst.kind()==AIRBURST || burst.kind()==HORNET_HIT || explosion, cue);
        if (shell) {
            cue[2]*=0.5f;
            cue[3]*=0.4f;
        }
        if (cue[2] == 0) return;
        int delay = (int) cue[0];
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
        var nearSample=salvo ? PANTSIR_GUN : explosion ? PANTSIR_BLAST : shell ? PANTSIR_SHELL : shot ? SKY_GUN : SKY_BLAST;
        var farSample=salvo ? PANTSIR_GUN_FAR : explosion ? PANTSIR_BLAST_FAR : shell ? PANTSIR_SHELL_FAR : shot ? SKY_GUN_FAR : SKY_BLAST_FAR;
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
