package dev.kvn.client;

import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

import java.util.HashMap;
import java.util.Map;

import static dev.kvn.KvnMod.*;

/** Mix the engine at the rear grille and the track noise under the hull.
 * Each client follows the same replicated inputs and measured belt travel. */
final class SkyEngine {
    private static final Map<SkyRanger,SkyEngine> vehicles=new HashMap<>();
    private final SkyRanger sky;
    private float wash;
    private float revs;
    private Voice starter, idle, load, tracks;
    private final float[] mixer = new float[13];

    private SkyEngine(SkyRanger sky) {
        this.sky=sky;
    }

    static void watch(SkyRanger sky) {
        vehicles.computeIfAbsent(sky,SkyEngine::new);
    }

    static int gear(SkyRanger sky) {
        var engine=vehicles.get(sky);
        if (engine==null || engine.mixer[9]==0) return Math.min(5,1+Math.abs(sky.speedKmh())/12);
        return 1+(int)engine.mixer[5];
    }

    static void clear() {
        for (var engine:vehicles.values()) engine.silence();
        vehicles.clear();
    }

    static void tick(Minecraft mc) {
        vehicles.values().removeIf(engine -> {
            if (engine.sky.isRemoved() || engine.sky.level()!=mc.level) {
                engine.silence();
                return true;
            }
            engine.mix(mc);
            return false;
        });
    }

    private void silence() {
        if (starter!=null) starter.stopPlaying();
        if (idle!=null) idle.stopPlaying();
        if (load!=null) load.stopPlaying();
        if (tracks!=null) tracks.stopPlaying();
        starter=idle=load=tracks=null;
    }

    private void mix(Minecraft mc) {
        boolean enabled = !sky.isSilent() && sky.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition()) <= 54*54
                && mc.options.getSoundSourceVolume(SoundSource.MASTER) != 0
                && mc.options.getSoundSourceVolume(SoundSource.NEUTRAL) != 0;
        boolean cabin = mc.player != null && mc.player.getVehicle() == sky && mc.options.getCameraType().isFirstPerson();
        // Position interpolation can compress two ticks of movement into
        // one frame. Subtract the common component to isolate the pivot turn.
        double left=sky.trackDistance(0,1)-sky.trackDistance(0,0);
        double right=sky.trackDistance(1,1)-sky.trackDistance(1,0);
        float target=sky.isInWater() ? (float)Math.min(1,Math.abs(sky.speedKmh())/14.0
                +Math.abs(left-right)*7+Math.max(0,sky.yo-sky.getY())*2) : 0;
        wash+=(target-wash)*(target>wash ? 0.19f : 0.12f);
        SkyParticles.drive(mc,sky,wash);
        double turn=(left-right)*0.5, speed=sky.speedKmh()/72.0;
        int mode=NativeClient.engine(mixer,sky.isVehicle(),enabled,cabin,sky.engineLoad(),speed+turn,speed-turn);
        if (mode == 0) {
            silence();
            return;
        }
        var manager = mc.getSoundManager();
        boolean truck=sky instanceof dev.kvn.Pantsir;
        if (sky instanceof dev.kvn.Pantsir p) {
            float phase=p.shiftProgress(1);
            float clutch=Math.max(0,1-Math.abs(phase-0.47f)*3);
            revs+=0.23f*(p.revs()-revs);
            mixer[8]=0.94f+revs*0.30f;
            mixer[9]*=1-0.48f*clutch;
            mixer[10]=0.81f+revs*0.37f-0.07f*clutch;
        }
        if (mode == 2) starter = play(manager, null, (truck ? PANTSIR_START : SKY_START).get(), 0.64f, 0.93f);
        idle = play(manager, idle, (truck ? PANTSIR_IDLE : SKY_IDLE).get(), mixer[7], mixer[8]);
        load = play(manager, load, (truck ? PANTSIR_LOAD : SKY_LOAD).get(), mixer[9], mixer[10]);
        tracks = play(manager, tracks, (truck ? PANTSIR_TIRES : SKY_TRACKS).get(), mixer[11], mixer[12]);
    }

    // Use a fresh instance after stopping. Minecraft can keep a stopped
    // channel for a few ticks while the next burst of motion begins.
    private Voice play(SoundManager manager,Voice voice,SoundEvent event,float volume,float pitch) {
        if (volume<0.004f) {
            if (voice!=null) voice.stopPlaying();
            return null;
        }
        if (voice==null || sky.tickCount%20==0 && !manager.isActive(voice)) {
            voice=new Voice(event);
            voice.set(volume,pitch);
            voice.tick();
            manager.play(voice);
        } else voice.set(volume,pitch);
        return voice;
    }

    private final class Voice extends AbstractTickableSoundInstance {
        private final boolean belt;

        Voice(SoundEvent sound) {
            super(sound,SoundSource.NEUTRAL,SoundInstance.createUnseededRandom());
            looping=sound!=SKY_START.get() && sound!=PANTSIR_START.get();
            belt=sound==SKY_TRACKS.get() || sound==PANTSIR_TIRES.get();
        }

        @Override public void tick() {
            var pos=belt ? sky.position().add(0,0.44,0) : sky.enginePosition();
            x=pos.x;
            y=pos.y;
            z=pos.z;
        }

        void set(float gain,float rate) {
            volume=gain;
            pitch=rate;
        }

        void stopPlaying() {
            stop();
            Minecraft.getInstance().getSoundManager().stop(this);
        }
    }
}
