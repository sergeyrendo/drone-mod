package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.Hornet;
import dev.kvn.IglaMissile;
import net.minecraft.world.entity.Entity;
import net.minecraft.core.Direction;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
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
    private static final Map<IglaMissile,MissileVoice> missiles=new IdentityHashMap<>();
    private static final Map<KvnMod.FlightSound,Integer> takes=new IdentityHashMap<>();
    private static final RandomSource random=RandomSource.create();
    private final FlightMix mix=new FlightMix();
    private Voice near, far, low, high, wind, transition, accent;
    private final float[] history=new float[16];
    private final Vec3[] positions=new Vec3[16];
    private final float[] velocities=new float[16];
    private Vec3 source;
    private final float tuning;
    private int cursor;
    private float cover;
    private boolean running, observed, obstructed;
    private int started;

    private DroneAudio(Drone drone) {
        tuning=1+((drone.getId()*31 & 63)-31.5f)*.00048f;
        motor = drone instanceof Hornet wing ? switch (wing.variant()) {
                    case HORNET -> KvnMod.HORNET_MOTOR;
                    case LANCET -> KvnMod.LANCET_MOTOR;
                    case BULAVA -> KvnMod.BULAVA_MOTOR;
                }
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

    static Vec3 ear(Minecraft mc) {
        return mc.player==null ? Vec3.ZERO : mc.player.getEyePosition();
    }

    // OpenAL normally follows the render camera. Project the player's own
    // ear-to-source vector into that listener's basis, including third person.
    private static Vec3 spatial(Minecraft mc,Vec3 p) {
        if (mc.player==null) return p;
        var listener=mc.getSoundManager().getListenerTransform();
        var offset=p.subtract(ear(mc));
        var look=mc.player.getLookAngle();
        var up=mc.player.getUpVector(1);
        return listener.position().add(listener.forward().scale(offset.dot(look)))
                .add(listener.up().scale(offset.dot(up)))
                .add(listener.right().scale(offset.dot(look.cross(up))));
    }

    private static boolean blocked(Minecraft mc, Vec3 eye, Vec3 source) {
        return mc.player!=null && eye.distanceToSqr(source)>1
                && mc.level.clip(new ClipContext(eye,source,ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE,mc.player)).getType()==HitResult.Type.BLOCK;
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

    static boolean surface(Minecraft mc,Vec3 p,double distance) {
        if (mc.player==null) return false;
        for (var side:Direction.values()) {
            if (mc.level.clip(new ClipContext(p,p.relative(side,distance),ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,mc.player)).getType()==HitResult.Type.BLOCK) return true;
        }
        return false;
    }

    static void explosion(Minecraft mc,KvnMod.FlightSound pair,Vec3 p,float scale,boolean air) {
        if (mc.player==null) return;
        double range=ear(mc).distanceTo(p);
        float variation=random.nextFloat()*.06f-.03f;
        float pitch=Mth.clamp(1.19f-.19f*scale,.88f,1.12f);
        float gain=Mth.clamp(.56f+.44f*scale,.55f,1.08f)/(1+(float)range/320);
        playAt(mc,air ? KvnMod.AIR_BLAST : pair,p,SoundSource.BLOCKS,gain,pitch*(1+variation));
        if (pair==KvnMod.HORNET_BLAST && range<KvnMod.HORNET_BREAK.radius())
            playAt(mc,KvnMod.HORNET_BREAK,p,SoundSource.BLOCKS,.68f,1-variation*2);
    }

    // Each blast event contains three equally weighted entries. Vanilla draws
    // nextInt(totalWeight) first. Keep both perspectives on the same take.
    static long takeSeed(RandomSource source,int previous) {
        long seed;
        do seed=source.nextLong(); while (RandomSource.create(seed).nextInt(3)==previous);
        return seed;
    }

    private static long seed(KvnMod.FlightSound pair) {
        if (pair!=KvnMod.AIR_BLAST && pair!=KvnMod.DROP_BLAST && pair!=KvnMod.HORNET_BLAST
                && pair!=KvnMod.KVN_BLAST && pair!=KvnMod.FPV_BLAST) return random.nextLong();
        long seed=takeSeed(random,takes.getOrDefault(pair,-1));
        takes.put(pair,RandomSource.create(seed).nextInt(3));
        return seed;
    }

    static void playAt(Minecraft mc,KvnMod.FlightSound pair,Vec3 p,SoundSource source,float volume,float pitch) {
        var eye=ear(mc);
        double range=eye.distanceTo(p);
        if (range>=pair.radius()) return;
        boolean wall=blocked(mc,eye,p);
        float blend=farMix(range,pair.radius(),wall?1:0);
        float gain=volume*(wall?.45f:1f);
        int wait=delay(range);
        // Pick the same take from the two matching sound banks at crossfade distances.
        long seed=seed(pair);
        play(mc,p,source,pair.near().get(),gain*Mth.sqrt(1-blend),pitch,wait,seed);
        play(mc,p,source,pair.far().get(),gain*Mth.sqrt(blend),pitch,wait,seed);
    }

    private static void play(Minecraft mc,Vec3 p,SoundSource source,SoundEvent sound,float gain,float pitch,int wait,long seed) {
        if (gain<.003f) return;
        p=spatial(mc,p);
        var cue=new SimpleSoundInstance(sound,source,gain,pitch,
                RandomSource.create(seed),p.x,p.y,p.z);
        if (wait==0) mc.getSoundManager().play(cue);
        else mc.getSoundManager().playDelayed(cue,wait);
    }

    private void mix(Drone drone,float rpm) {
        var mc=Minecraft.getInstance();
        var eye=ear(mc);
        Vec3 here=drone.position().add(0,drone.getBbHeight()*.5,0);
        double direct=here.distanceTo(eye);
        boolean audible=mc.player!=null && !drone.isSilent() && !drone.isRemoved()
                && direct<motor.radius()+32
                && mc.options.getSoundSourceVolume(SoundSource.MASTER)>0
                && mc.options.getSoundSourceVolume(SoundSource.NEUTRAL)>0;
        if (!audible) {
            if (observed) silence();
            observed=false;
            running=rpm>120;
            return;
        }

        float velocity=(float)drone.getDeltaMovement().length();
        if (!observed || here.distanceToSqr(positions[(cursor+15)&15])>100) {
            java.util.Arrays.fill(history,rpm);
            java.util.Arrays.fill(positions,here);
            java.util.Arrays.fill(velocities,velocity);
        }
        history[cursor]=rpm;
        positions[cursor]=here;
        velocities[cursor]=velocity;
        // Interpolate delay so that crossing a 17-block boundary never repeats
        // or skips a full frame of travel. Apply the same delay to rotor load.
        double lag=Math.min(14.99,direct*20/343);
        int recent=(cursor-(int)lag)&15;
        int older=(recent+15)&15;
        float fraction=(float)(lag-(int)lag);
        source=positions[recent].lerp(positions[older],fraction);
        rpm=Mth.lerp(fraction,history[recent],history[older]);
        velocity=Mth.lerp(fraction,velocities[recent],velocities[older]);
        cursor=(cursor+1)&15;
        double range=source.distanceTo(eye);
        boolean rotating=rpm>(running ? 120 : 360);
        boolean changed=rotating!=running;
        running=rotating;
        float target=Mth.clamp(rpm/motor.maxRpm(),0,1);
        float response=motor==KvnMod.FPV_MOTOR ? .43f : motor==KvnMod.MAVIC_MOTOR ? .21f : .31f;
        mix.update(target,velocity,range,response);
        if (!observed || (drone.tickCount+drone.getId())%6==0 || changed) {
            obstructed=range<motor.radius() && (running || mix.air>.01f) && blocked(mc,eye,source);
        }
        cover=Mth.lerp(observed?.21f:1f,cover,obstructed?1f:0f);
        float blend=farMix(range,motor.radius(),cover);
        float gain=FlightMix.gain(range,motor.radius())*(1-.64f*cover);
        if (changed && (observed || drone.tickCount<=2 || target<.28f)) {
            var sample=running ? motor.start() : motor.stop();
            transition=replace(transition,drone,(blend<.5f ? sample.near() : sample.far()).get(),
                    (running ? .48f : .42f)*gain,mix.rate*tuning,this);
            if (running) started=drone.tickCount;
        }
        observed=true;
        var bands=motor.thrust();
        if (mix.pass && gain>.05f) {
            accent=replace(accent,drone,motor.pass().get(),.26f*gain*mix.air,mix.rate,this);
        } else if (bands!=null && mix.surge!=0 && running && drone.tickCount-started>8 && blend<.75f) {
            accent=replace(accent,drone,(mix.surge>0 ? bands.up() : bands.cut()).get(),
                    .32f*gain*(1-blend),mix.rate*tuning,this);
        }
        // Obstruction and distance affect the wash before the motor tone.
        float air=.29f*mix.air;
        float rush=.83f+.31f*mix.air;
        wind=layer(drone,wind,motor.air().get(),air*gain*(1-.95f*blend),rush*mix.rate,this);
        if (!running && mix.drive<.026f) {
            stopMotor();
            return;
        }
        float fade=started==0 ? 1 : Mth.clamp((drone.tickCount-started+1)/10f,0,1);
        if (!running) fade*=Math.min(1,mix.drive*4);
        float volume=(motor==KvnMod.MAVIC_MOTOR ? .42f : .62f)*(.28f+.72f*mix.drive)*fade*gain;
        float pitch=motor==KvnMod.MAVIC_MOTOR ? .87f+.25f*mix.drive
                : bands!=null ? .84f+.31f*mix.drive : .78f+.38f*mix.drive;
        float close=volume*Mth.sqrt(1-blend);
        float worldPitch=pitch*mix.rate*tuning;
        if (bands!=null) {
            low=layer(drone,low,bands.low().get(),close*mix.low,worldPitch*1.05f,this);
            high=layer(drone,high,bands.high().get(),close*mix.high,worldPitch*.96f,this);
            close*=mix.mid;
        }
        near=layer(drone,near,motor.flight().near().get(),close,worldPitch,this);
        far=layer(drone,far,motor.flight().far().get(),volume*Mth.sqrt(blend),worldPitch,this);
    }

    private static Voice replace(Voice old,Entity entity,SoundEvent sound,float gain,float pitch,DroneAudio craft) {
        if (old!=null) old.finish();
        if (gain<.001f) return null;
        var v=new Voice(entity,sound,false,craft);
        v.set(gain,pitch);
        Minecraft.getInstance().getSoundManager().play(v);
        return v;
    }

    private static Voice layer(Entity entity,Voice voice,SoundEvent sound,float volume,float pitch,DroneAudio craft) {
        if (volume<.0008f) {
            if (voice!=null) voice.finish();
            return null;
        }
        var manager=Minecraft.getInstance().getSoundManager();
        if (voice==null || entity.tickCount%20==0 && !manager.isActive(voice)) {
            voice=new Voice(entity,sound,true,craft);
            voice.set(volume,pitch);
            manager.play(voice);
        } else voice.set(volume,pitch);
        return voice;
    }

    private void stopMotor() {
        if (near!=null) near.finish();
        if (far!=null) far.finish();
        if (low!=null) low.finish();
        if (high!=null) high.finish();
        near=far=low=high=null;
    }

    private void silence() {
        stopMotor();
        if (transition!=null) transition.finish();
        if (accent!=null) accent.finish();
        if (wind!=null) wind.finish();
        transition=accent=wind=null;
    }

    public static void missile(IglaMissile entity) {
        var mc=Minecraft.getInstance();
        if (mc.player==null || entity.isSilent() || entity.isRemoved()) {
            var old=missiles.remove(entity);
            if (old!=null) old.finish();
            return;
        }
        double range=entity.position().distanceTo(ear(mc));
        var src=missiles.computeIfAbsent(entity,k->new MissileVoice());
        src.mix.update(1,(float)entity.getDeltaMovement().length(),range,.32f);
        float gain=.68f*src.mix.drive*FlightMix.gain(range,128);
        src.motor=layer(entity,src.motor,KvnMod.IGLA_MOTOR.get(),gain,src.mix.rate,null);
        if (src.mix.pass)
            src.pass=replace(src.pass,entity,KvnMod.IGLA_PASS.get(),.45f*gain,src.mix.rate,null);
    }

    private static final class MissileVoice {
        final FlightMix mix=new FlightMix();
        Voice motor,pass;
        void finish() {
            if (motor!=null) motor.finish();
            if (pass!=null) pass.finish();
        }
    }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) {
        if (!event.getLevel().isClientSide()) return;
        if (event.getEntity() instanceof Drone drone) {
            var audio=voices.remove(drone);
            if (audio!=null) audio.silence();
        } else if (event.getEntity() instanceof IglaMissile missile) {
            var audio=missiles.remove(missile);
            if (audio!=null) audio.finish();
        }
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) clear();
    }

    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> clear());
    }

    private static void clear() {
        voices.values().forEach(DroneAudio::silence);
        missiles.values().forEach(MissileVoice::finish);
        voices.clear();
        missiles.clear();
        takes.clear();
        IglaView.clearAudio();
    }

    private static final class Voice extends AbstractTickableSoundInstance {
        private final Entity entity;
        private final DroneAudio craft;
        private float targetGain,targetPitch;
        Voice(Entity entity,SoundEvent sound,boolean repeat,DroneAudio craft) {
            super(sound,SoundSource.NEUTRAL,SoundInstance.createUnseededRandom());
            this.entity=entity;
            this.craft=craft;
            looping=repeat;
            // Distance is applied exactly once in FlightMix. Preserve 3D panning.
            attenuation=SoundInstance.Attenuation.NONE;
            position();
        }
        void set(float gain,float rate) {
            if (targetGain==0) { volume=gain; pitch=rate; }
            targetGain=gain;
            targetPitch=rate;
        }
        private void position() {
            var p=spatial(Minecraft.getInstance(),craft==null ? entity.position() : craft.source);
            x=p.x; y=p.y; z=p.z;
        }
        void finish() {
            stop();
            Minecraft.getInstance().getSoundManager().stop(this);
        }
        @Override public void tick() {
            if (entity.isRemoved()) { stop(); return; }
            position();
            volume=Mth.lerp(.58f,volume,targetGain);
            pitch=Mth.lerp(.72f,pitch,targetPitch);
        }
    }
}
