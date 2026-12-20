package dev.kvn.client;

import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;

import java.util.HashMap;
import java.util.Map;

import static dev.kvn.KvnMod.*;

/** Mix the engine at the front grille and the track noise under the hull.
 * Each client follows the same replicated inputs and measured belt travel. */
final class SkyEngine {
    private static final Map<SkyRanger,SkyEngine> vehicles=new HashMap<>();
    private final SkyRanger sky;
    private Voice starter, idle, load, tracks;
    private float rpm, demand, travel, gain;
    private int running, gear;
    private boolean observed;

    private SkyEngine(SkyRanger sky) {
        this.sky=sky;
    }

    static void watch(SkyRanger sky) {
        vehicles.computeIfAbsent(sky,SkyEngine::new);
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
        boolean occupied=sky.isVehicle();
        boolean start=observed && occupied && running==0 && gain<0.01f;
        observed=true;
        if (occupied) {
            // A vehicle already occupied when its chunk loads is running.
            if (running==0 && !start) running=50;
            running=Math.min(60,running+1);
        } else running=0;
        if (!occupied && gain==0 && starter==null) return;
        float wanted=occupied ? Mth.clamp((running-11)/19f,0,1) : 0;
        gain=Mth.approach(gain,wanted,occupied ? 0.08f : 0.045f);
        if (sky.isSilent() || sky.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition())>100*100
                || mc.options.getSoundSourceVolume(SoundSource.MASTER)==0
                || mc.options.getSoundSourceVolume(SoundSource.NEUTRAL)==0) {
            silence();
            return;
        }

        var manager=mc.getSoundManager();
        if (start) starter=play(manager,null,SKY_START.get(),0.64f,0.93f);
        if (!occupied && gain==0) {
            silence();
            return;
        }
        // Mean absolute speed includes counter-rotation on the spot.
        float belt=(float)(Math.abs(sky.trackDistance(0,1)-sky.trackDistance(0,0))
                +Math.abs(sky.trackDistance(1,1)-sky.trackDistance(1,0)))*0.5f;
        // A final position correction on a parked vehicle is not track motion.
        if (sky.engineLoad()==0 && belt<0.004f) belt=0;
        travel=Mth.lerp(0.28f,travel,Math.min(1,belt/0.47f));
        if (travel<0.0005f) travel=0;
        demand=Mth.lerp(0.18f,demand,sky.engineLoad());
        // Hysteresis keeps the transmission from hunting around a shift.
        if (gear<2 && travel>0.37f+0.34f*gear) gear++;
        else if (gear>0 && travel<0.27f+0.34f*(gear-1)) gear--;
        float target=Mth.clamp(0.44f*demand+travel-0.22f*gear,0,1);
        rpm=Mth.lerp(target>rpm ? 0.24f : 0.13f,rpm,target);
        float cabin=mc.player!=null && mc.player.getVehicle()==sky && mc.options.getCameraType().isFirstPerson()
                ? 0.68f : 1;
        float volume=gain*cabin;
        float power=Mth.clamp(rpm*1.35f+demand*0.27f,0,1);
        idle=play(manager,idle,SKY_IDLE.get(),volume*(0.41f-0.35f*power),0.94f+0.44f*rpm);
        load=play(manager,load,SKY_LOAD.get(),volume*power*(0.37f+0.31f*demand),0.59f+0.72f*rpm);
        tracks=play(manager,tracks,SKY_TRACKS.get(),volume*0.51f*(float)Math.sqrt(travel),0.54f+0.95f*travel);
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
            looping=sound!=SKY_START.get();
            belt=sound==SKY_TRACKS.get();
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
