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
        if (distance>208) return;
        int delay=(int)Math.round(distance/17.15);
        boolean far=distance>45;
        var p=burst.point();
        var random=RandomSource.create(0x9e3779b97f4a7c15L*burst.round()+burst.kind().ordinal());
        if (burst.kind()==SHOT) {
            sound(mc,p,(far?SKY_GUN_FAR:SKY_GUN).get(),SoundSource.PLAYERS,
                    far?0.51f:0.84f,delay,random);
        } else {
            boolean strike=!far && burst.kind()!=AIRBURST;
            if (strike) sound(mc,p,(burst.kind()==METAL?SKY_METAL:SKY_STRIKE).get(),
                    SoundSource.BLOCKS,0.66f,delay,random);
            sound(mc,p,(far?SKY_BLAST_FAR:SKY_BLAST).get(),SoundSource.BLOCKS,
                    far?0.49f:0.78f,delay+(strike?1:0),random);
        }
    }

    private static void sound(Minecraft mc,Vec3 p,SoundEvent event,SoundSource source,float gain,
                              int delay,RandomSource random) {
        var cue=new SimpleSoundInstance(event,source,gain,0.945f+random.nextFloat()*0.11f,random,p.x,p.y,p.z);
        if (delay==0) mc.getSoundManager().play(cue);
        else mc.getSoundManager().playDelayed(cue,delay);
    }
}
