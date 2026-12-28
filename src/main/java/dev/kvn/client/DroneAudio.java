package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.Hornet;
import dev.kvn.KvnMod;
import dev.kvn.Mavic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.util.IdentityHashMap;
import java.util.Map;

/** Mix positional recordings at the listener. Motor RPM comes from the existing rotor packets. */
@EventBusSubscriber(modid=KvnMod.ID, value=Dist.CLIENT)
public final class DroneAudio {
    private static final Map<Drone,DroneAudio> voices = new IdentityHashMap<>();
    private final KvnMod.Motor motor;
    private Voice near, far, transition;
    private final float[] history=new float[8];
    private int cursor;
    private double previousRange;
    private float speed, cover, rate=1;
    private boolean running, observed, obstructed;
    private int started;

    private DroneAudio(Drone drone) {
        motor = drone instanceof Hornet ? KvnMod.HORNET_MOTOR
                : drone instanceof Mavic ? KvnMod.MAVIC_MOTOR
                : drone.getType() == KvnMod.FLYING_DRONE.get() ? KvnMod.KVN_MOTOR : KvnMod.FPV_MOTOR;
    }

    public static void update(Drone drone, float rpm) {
        var audio=voices.computeIfAbsent(drone, DroneAudio::new);
        audio.mix(drone, rpm);
    }

    static float farMix(double range, int radius, float cover) {
        float t=Math.clamp(((float)range-5)/(Math.min(radius,120)*.52f-5),0,1);
        float blend=t*t*(3-2*t);
        return blend+(1-blend)*.95f*cover;
    }

    static int delay(double range) {
        return Math.max(0,(int)Math.round(range*20/343));
    }

    static float doppler(double change) {
        // Discard jumps from teleporting or switching cameras.
        if (Math.abs(change)>6) return 1;
        return (float)Math.clamp(343/(343+20*change),.82,1.21);
    }

    private static boolean blocked(Minecraft mc, Vec3 eye, Vec3 source) {
        return mc.getCameraEntity()!=null && eye.distanceToSqr(source)>1
                && mc.level.clip(new ClipContext(eye,source,ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE,mc.getCameraEntity())).getType()==HitResult.Type.BLOCK;
    }

    // A server event carries one position. Each listener hears their own mix and arrival time.
    @SubscribeEvent public static void impulse(PlayLevelSoundEvent.AtPosition event) {
        if (!event.getLevel().isClientSide() || event.getSound()==null) return;
        SoundEvent sound=event.getSound().value();
        if (!KvnMod.ID.equals(sound.getLocation().getNamespace())) return;
        var pair=sound==KvnMod.AIRFRAME_HIT.near().get() ? KvnMod.AIRFRAME_HIT
                : sound==KvnMod.LOCATOR.near().get() ? KvnMod.LOCATOR : null;
        var mc=Minecraft.getInstance();
        if (pair==null || mc.level!=event.getLevel()) return;
        event.setCanceled(true);
        playAt(mc,pair,event.getPosition(),event.getSource(),event.getNewVolume(),event.getNewPitch());
    }

    // Use the same snapshot as the flash. Observers can be outside normal entity
    // tracking range, and a pilot's remote camera may disappear on the next tick.
    static void explosion(Minecraft mc,KvnMod.FlightSound pair,Vec3 p,float pitch) {
        double range=mc.gameRenderer.getMainCamera().getPosition().distanceTo(p);
        boolean remote=range<4 && mc.player!=null && mc.player.distanceToSqr(p)>16*16;
        float variation=SoundInstance.createUnseededRandom().nextFloat()*.06f-.03f;
        blastLayer(mc,pair,p,1/(1+(float)range/320),pitch*(1+variation),remote);
        // Keep the fracture in the pilot's final camera frame. Ground contacts
        // and close flybys are spatial events at each piece's real position.
        if (pair==KvnMod.HORNET_BLAST && range<KvnMod.HORNET_BREAK.radius())
            blastLayer(mc,KvnMod.HORNET_BREAK,p,.82f,1-variation*2,remote);
    }

    private static void blastLayer(Minecraft mc,KvnMod.FlightSound pair,Vec3 p,float gain,float pitch,boolean remote) {
        if (remote) {
            mc.getSoundManager().play(new SimpleSoundInstance(pair.near().get().getLocation(),SoundSource.BLOCKS,
                    .95f*gain,pitch,SoundInstance.createUnseededRandom(),false,0,SoundInstance.Attenuation.NONE,0,0,0,true));
            return;
        }
        playAt(mc,pair,p,SoundSource.BLOCKS,gain,pitch);
    }

    static void playAt(Minecraft mc,KvnMod.FlightSound pair,Vec3 p,SoundSource source,float volume,float pitch) {
        var eye=mc.gameRenderer.getMainCamera().getPosition();
        double range=eye.distanceTo(p);
        if (range>=pair.radius()) return;
        boolean wall=blocked(mc,eye,p);
        float blend=farMix(range,pair.radius(),wall?1:0);
        float gain=volume*(wall?.45f:1f);
        int wait=delay(range);
        // Pick the same take from the two matching sound banks at crossfade distances.
        long seed=SoundInstance.createUnseededRandom().nextLong();
        play(mc,p,source,pair.near().get(),gain*Mth.sqrt(1-blend),pitch,wait,seed);
        play(mc,p,source,pair.far().get(),gain*Mth.sqrt(blend),pitch,wait,seed);
    }

    private static void play(Minecraft mc,Vec3 p,SoundSource source,SoundEvent sound,float gain,float pitch,int wait,long seed) {
        if (gain<.003f) return;
        var cue=new SimpleSoundInstance(sound,source,gain,pitch,
                RandomSource.create(seed),p.x,p.y,p.z);
        if (wait==0) mc.getSoundManager().play(cue);
        else mc.getSoundManager().playDelayed(cue,wait);
    }

    private void mix(Drone drone, float rpm) {
        var mc=Minecraft.getInstance();
        var eye=mc.gameRenderer.getMainCamera().getPosition();
        double range=drone.distanceToSqr(eye);
        boolean audible = !drone.isSilent() && !drone.isRemoved()
                && range < motor.radius()*motor.radius()
                && mc.options.getSoundSourceVolume(SoundSource.MASTER)>0
                && mc.options.getSoundSourceVolume(SoundSource.NEUTRAL)>0;
        if (!audible) {
            if (observed) silence();
            observed=false;
            running=rpm>120;
            return;
        }
        range=Math.sqrt(range);
        history[cursor]=rpm;
        if (!observed && drone.tickCount>2) java.util.Arrays.fill(history,rpm);
        rpm=history[(cursor-Math.min(7,delay(range)))&7];
        cursor=(cursor+1)&7;
        boolean rotating=rpm>(running ? 120 : 360);
        boolean changed=rotating!=running;
        running=rotating;
        float target=Mth.clamp(rpm/motor.maxRpm(),0,1);
        speed=Mth.lerp(.33f,speed,target);
        if (!observed || (drone.tickCount+drone.getId())%6==0 || changed) {
            obstructed=(running || changed) && blocked(mc,eye,drone.position().add(0,drone.getBbHeight()*.5,0));
        }
        cover=Mth.lerp(observed?.32f:1f,cover,obstructed?1f:0f);
        rate=observed ? Mth.lerp(.38f,rate,doppler(range-previousRange)) : 1;
        previousRange=range;
        float blend=farMix(range,motor.radius(),cover);
        float gain=(1-.58f*cover)/(1+(float)range/motor.radius());
        var manager=mc.getSoundManager();
        if (changed && (observed || drone.tickCount<=2 && target<.28f)) {
            if (transition!=null) transition.finish();
            var sample=running ? motor.start() : motor.stop();
            transition=new Voice(drone,(blend<.5f ? sample.near() : sample.far()).get(),false);
            transition.set((running ? .51f : .43f)*gain,rate);
            manager.play(transition);
            if (running) started=drone.tickCount;
        }
        observed=true;
        if (!running) {
            stopLoops();
            return;
        }
        float fade=started==0 ? 1 : Mth.clamp((drone.tickCount-started+1)/10f,0,1);
        float volume=(motor==KvnMod.MAVIC_MOTOR ? .43f : .59f) * (.22f+.78f*speed) * fade * gain;
        float pitch=pitch()*rate;
        near=layer(drone,near,motor.flight().near().get(),volume*Mth.sqrt(1-blend),pitch);
        far=layer(drone,far,motor.flight().far().get(),volume*Mth.sqrt(blend),pitch);
    }

    private static Voice layer(Drone drone,Voice voice,SoundEvent sound,float volume,float pitch) {
        if (volume<.002f) {
            if (voice!=null) voice.finish();
            return null;
        }
        var manager=Minecraft.getInstance().getSoundManager();
        if (voice==null || drone.tickCount%20==0 && !manager.isActive(voice)) {
            voice=new Voice(drone,sound,true);
            voice.set(volume,pitch);
            manager.play(voice);
        } else voice.set(volume,pitch);
        return voice;
    }

    private float pitch() {
        if (motor==KvnMod.MAVIC_MOTOR) return .73f+.53f*speed;
        if (motor==KvnMod.HORNET_MOTOR) return .64f+.69f*speed;
        return .57f+.90f*speed;
    }

    private void stopLoops() {
        if (near!=null) near.finish();
        if (far!=null) far.finish();
        near=far=null;
    }

    private void silence() {
        stopLoops();
        if (transition!=null) transition.finish();
        transition=null;
    }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide() && event.getEntity() instanceof Drone drone) {
            var audio=voices.remove(drone);
            if (audio!=null) audio.silence();
        }
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (!event.getLevel().isClientSide()) return;
        voices.values().forEach(DroneAudio::silence);
        voices.clear();
    }

    private static final class Voice extends AbstractTickableSoundInstance {
        private final Drone drone;
        Voice(Drone drone, SoundEvent sound, boolean repeat) {
            super(sound,SoundSource.NEUTRAL,SoundInstance.createUnseededRandom());
            this.drone=drone;
            looping=repeat;
            tick();
        }
        void set(float gain, float rate) { volume=gain; pitch=rate; }
        void finish() {
            stop();
            Minecraft.getInstance().getSoundManager().stop(this);
        }
        @Override public void tick() {
            if (drone.isRemoved()) { stop(); return; }
            x=drone.getX(); y=drone.getY(.5); z=drone.getZ();
        }
    }
}
