package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.FlightNoise;
import dev.kvn.IglaMissile;
import net.minecraft.world.entity.Entity;
import net.minecraft.core.Direction;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import dev.kvn.KvnMod;
import dev.kvn.SkyBurst;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.HashMap;
import java.util.PriorityQueue;
import java.util.Comparator;

/** Mix positional recordings at the listener. Motor RPM comes from the existing rotor packets. */
@EventBusSubscriber(modid=KvnMod.ID, value=Dist.CLIENT)
public final class DroneAudio {
    // One voice per server entity id, including the handoff across the chunk boundary.
    private static final Map<Integer,DroneAudio> voices = new HashMap<>();
    private static final Map<KvnMod.FlightSound,Integer> takes=new IdentityHashMap<>();
    private static final RandomSource random=RandomSource.create();
    // Server world time is periodically corrected and may jump between client ticks.
    private static long clock;
    // Power-of-two circular history, sized only for the aircraft using it.
    private final int mask;
    private final boolean geran;
    private static final int TIMEOUT=FlightNoise.INTERVAL*3;
    private static final SoundSource CHANNEL=SoundSource.BLOCKS;
    private static Ring ring;
    private final FlightMix mix=new FlightMix();
    private Voice near, middle, far, low, high, wind, transition, distantTransition, accent;
    private final float[] history, velocities;
    private final Vec3[] positions;
    private Voice dive, whistle;
    // The recorded whistle begins this long before the aircraft is abeam.
    private static final int WHISTLE_LEAD=60, WHISTLE_TICKS=128;
    private int whistled=-WHISTLE_TICKS;
    private double clearance;
    private final FlightNoise.Source kind;
    private final int id;
    private final float tuning;
    private int cursor,ticks,started;
    private float cover;
    private boolean running,observed,obstructed;
    private Vec3 source,remote,goal;
    private float remoteRpm;
    private long sampled=-TIMEOUT,tracked=-TIMEOUT;

    private DroneAudio(int id,FlightNoise.Source kind) {
        this.id=id;
        this.kind=kind;
        geran=kind==FlightNoise.Source.GERAN_2 || kind==FlightNoise.Source.GERAN_4;
        int capacity=Integer.highestOneBit(delay(kind.radius()+32)+2)<<1;
        mask=capacity-1;
        positions=new Vec3[capacity];
        history=new float[capacity];
        velocities=new float[capacity];
        tuning=1+((id*31 & 63)-31.5f)*.00048f;
    }

    private static DroneAudio voice(int id, FlightNoise.Source kind) {
        var sound=voices.get(id);
        if (sound==null || sound.kind!=kind) {
            if (sound!=null) sound.silence();
            sound=new DroneAudio(id,kind);
            voices.put(id,sound);
        }
        return sound;
    }

    public static void update(Drone drone, float rpm) {
        track(drone,FlightNoise.Source.of(drone),rpm);
    }

    public static void missile(IglaMissile entity) {
        track(entity,FlightNoise.Source.IGLA,0);
    }

    private static void track(Entity entity, FlightNoise.Source kind,float rpm) {
        var audio=voice(entity.getId(),kind);
        audio.tracked=clock;
        if (entity.isSilent() || entity.isRemoved()) {
            audio.goal=null;
            audio.silence();
            return;
        }
        audio.remote=entity.position().add(0,entity.getBbHeight()*.5,0);
        audio.mix(audio.remote,rpm,(float)entity.getDeltaMovement().length(),1,entity.tickCount<=2);
    }

    public static void receive(FlightNoise.Engine sample) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null || !Double.isFinite(sample.point().lengthSqr())) return;
        var audio=voice(sample.id(),sample.source());
        audio.goal=sample.point();
        if (audio.remote==null || audio.remote.distanceToSqr(audio.goal)>64*64) audio.remote=audio.goal;
        audio.remoteRpm=sample.rpm();
        audio.sampled=clock;
    }

    public static void receive(FlightNoise.Report report) {
        var mc=Minecraft.getInstance();
        if (mc.level!=null && Float.isFinite(report.scale()) && Double.isFinite(report.point().lengthSqr()))
            explosion(mc,report.sound(),report.point(),report.scale(),false);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null || mc.isPaused()) return;
        BlastShock.listener.tick();
        long now=++clock;
        var it=voices.values().iterator();
        while (it.hasNext()) {
            var audio=it.next();
            // Local rotor packets have priority. Never start a second loop for the same drone.
            if (now-audio.tracked<=1) continue;
            long age=now-audio.sampled;
            // Finish playing sound already in flight after the last distant packet.
            if (audio.geran && audio.observed && audio.goal!=null && age>=FlightNoise.INTERVAL)
                age=Math.max(FlightNoise.INTERVAL,age-delay(ear(mc).distanceTo(audio.goal)));
            if (audio.goal==null || age>=TIMEOUT) {
                audio.silence();
                it.remove();
                continue;
            }
            // clock increments before consuming a packet. The first sample
            // therefore has age 1. Use all five ticks, without a parked tick
            // at every packet boundary and a corresponding dip in airspeed.
            var next=audio.remote.lerp(audio.goal,1.0/Math.max(1,FlightNoise.INTERVAL+1-age));
            float fade=Math.clamp((TIMEOUT-age)/(float)FlightNoise.INTERVAL,0,1);
            audio.mix(next,audio.remoteRpm,(float)next.distanceTo(audio.remote),fade,false);
            audio.remote=next;
        }
        while (!waves.isEmpty() && waves.peek().arrival<=now) hear(mc,waves.remove());
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void afterShock(RenderGuiEvent.Post event) {
        float dark=BlastShock.listener.darkness(event.getPartialTick().getGameTimeDeltaPartialTick(false));
        if (dark<=0) return;
        var mc=Minecraft.getInstance();
        if (mc.player==null || !mc.player.isAlive() || mc.level==null) return;
        int alpha=(int)Math.round(255*dark*mc.options.darknessEffectScale().get());
        var gui=event.getGuiGraphics();
        if (alpha>0) gui.fill(0,0,gui.guiWidth(),gui.guiHeight(),alpha<<24);
    }

    public static void shock(Vec3 point) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null || !mc.player.isAlive()) return;
        // Measure from the player, including ground-level blasts, even while
        // their camera is attached to a vehicle or a distant FPV feed.
        var eye=ear(mc);
        double dy=point.y-Math.clamp(point.y,mc.player.getY(),eye.y);
        double dx=point.x-eye.x, dz=point.z-eye.z;
        double squared=dx*dx+dy*dy+dz*dz;
        if (!(squared<=BlastShock.RADIUS*BlastShock.RADIUS)) return;
        BlastShock.listener.hit(Math.sqrt(squared),blocked(mc,eye,point));
        if (ring==null || ring.isStopped()) {
            ring=new Ring();
            mc.getSoundManager().play(ring);
        }
    }

    private static final class Ring extends AbstractTickableSoundInstance {
        Ring() {
            super(SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"concussion_ring")),
                    CHANNEL,SoundInstance.createUnseededRandom());
            relative=true;
            looping=true;
            attenuation=SoundInstance.Attenuation.NONE;
            volume=BlastShock.listener.ringing()*.3f;
        }
        @Override public void tick() {
            if (!BlastShock.muffled()) stop();
            else volume=Math.min(volume+.035f,BlastShock.listener.ringing());
        }
    }

    static float farMix(double range, int radius, float cover) {
        float t=Math.clamp(((float)range-5)/(Math.min(radius,260)*.52f-5),0,1);
        float blend=t*t*(3-2*t);
        return blend+(1-blend)*.95f*cover;
    }

    // Fractional recording index. Use equal-power crossfades at both joins.
    static float jetMix(double range, float cover) {
        float a=Math.clamp(((float)range-12)/188,0,1);
        float b=Math.clamp(((float)range-200)/340,0,1);
        float band=a*a*(3-2*a)+b*b*(3-2*b);
        return band+(2-band)*.95f*cover;
    }

    static int delay(double range) {
        return Math.max(0,(int)Math.round(range*20/343));
    }

    // Find the two emission times bracketing the sound arriving now.
    // Using current range alone time-shifts fast flybys toward the listener.
    static double travelTime(Vec3[] path, int head, Vec3 eye) {
        int mask=path.length-1;
        int lo=0, hi=mask;
        while (hi-lo>1) {
            int mid=(lo+hi)>>>1;
            double distance=mid*(343./20);
            if (path[(head-mid)&mask].distanceToSqr(eye)>distance*distance) lo=mid;
            else hi=mid;
        }
        double a=path[(head-lo)&mask].distanceTo(eye)*20/343-lo;
        double b=hi-path[(head-hi)&mask].distanceTo(eye)*20/343;
        return lo+Math.clamp(a/Math.max(.00001,a+b),0,.999999);
    }

    static float doppler(double change) {
        // Discard jumps from teleporting or switching cameras.
        if (Math.abs(change)>FlightMix.CUT_DISTANCE) return 1;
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

    // OpenAL relative coordinates use +X right, +Y up and -Z forward.
    // The drone render camera can move independently between sound ticks.
    static Vec3 playerSpace(Vec3 offset, Vec3 forward, Vec3 up) {
        return new Vec3(offset.dot(forward.cross(up)),offset.dot(up),-offset.dot(forward));
    }

    private static Vec3 playerSpace(Minecraft mc,Vec3 point) {
        if (mc.player==null) return Vec3.ZERO;
        return playerSpace(point.subtract(ear(mc)),mc.player.getLookAngle(),mc.player.getUpVector(1));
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
        var pair=sound==KvnMod.GERAN_BOOSTER.near().get() ? KvnMod.GERAN_BOOSTER
                : sound==KvnMod.AIRFRAME_HIT.near().get() ? KvnMod.AIRFRAME_HIT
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

    static SkyBurst.Kind contact(Minecraft mc,Vec3 p,double reach) {
        if (mc.player==null || mc.level==null || !VoxyView.loaded(mc.level,p.x,p.z))
            return SkyBurst.Kind.AIRBURST;
        SkyBurst.Kind result=SkyBurst.Kind.AIRBURST;
        double nearest=reach*reach+.0001;
        for (var side:Direction.values()) {
            var hit=mc.level.clip(new ClipContext(p,p.relative(side,reach),ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,mc.player));
            if (hit.getType()!=HitResult.Type.BLOCK) continue;
            double d=p.distanceToSqr(hit.getLocation());
            if (d<nearest) {
                nearest=d;
                result=SkyBurst.material(mc.level,hit.getBlockPos());
            }
        }
        return result;
    }

    private record Wave(long arrival,Vec3 point,KvnMod.FlightSound sound,float gain,float pitch,SkyBurst.Kind material) {}
    private static final PriorityQueue<Wave> waves=new PriorityQueue<>(Comparator.comparingLong(Wave::arrival));

    static void explosion(Minecraft mc,KvnMod.FlightSound pair,Vec3 p,float scale,boolean air) {
        detonation(mc,air ? KvnMod.AIR_BLAST : pair,p,scale,SkyBurst.Kind.AIRBURST);
    }

    static void detonation(Minecraft mc,KvnMod.FlightSound sound,Vec3 p,float scale,SkyBurst.Kind material) {
        if (mc.player==null || mc.level==null) return;
        double range=ear(mc).distanceTo(p);
        if (range>=sound.radius()) return;
        int wait=delay(range);
        float pitch=Mth.clamp(1.19f-.19f*scale,.88f,1.12f)+random.nextFloat()*.06f-.03f;
        var wave=new Wave(clock+wait,p,sound,Mth.clamp(.56f+.44f*scale,.55f,1.08f),pitch,material);
        if (wait==0) hear(mc,wave);
        else if (waves.size()<256) waves.add(wave);
    }

    // Re-evaluate the listener and nearby cover when the wave actually arrives.
    private static void hear(Minecraft mc,Wave wave) {
        var eye=ear(mc);
        var p=wave.point;
        var sound=wave.sound;
        double distance=eye.distanceTo(p);
        float gain=wave.gain*FlightMix.blastGain(distance,sound.radius());
        if (gain<.003f) return;
        boolean wall=blocked(mc,eye,p);
        shock(p);
        if (wall) gain*=.48f;
        float t=Math.clamp(((float)distance-12)/80,0,1);
        float far=wall ? .97f+.03f*t : t*t*(3-2*t);
        long take=blastSeed(sound);
        // AIR/DROP are also used by Igla. Only the drone banks have contact mixes.
        float pressure=sound==KvnMod.AIR_BLAST || sound==KvnMod.DROP_BLAST ? 0 : BlastShock.proximity(distance);
        var nearId=sound.near().get().getLocation();
        if (pressure>0) {
            var closeId=nearId.withSuffix("_close");
            if (mc.getSoundManager().getSoundEvent(closeId)!=null)
                blast(mc,p,closeId,gain*(1-far)*pressure,wave.pitch,take);
            else pressure=0;
        }
        // Aligned takes share one attack, one clock and one echo. Crossfade
        // linearly so the normal and contact versions never double the transient.
        blast(mc,p,nearId,gain*(1-far)*(1-pressure),wave.pitch,take);
        blast(mc,p,sound.far().get(),gain*far,wave.pitch,take);
        // Delay and diffusion are in the recording. Play one shared return
        // per arrival, independent of the drone's lifetime and near/far mix.
        float reflected=wall ? .62f : .43f+.09f*far;
        if (sound==KvnMod.VOG_BLAST || sound==KvnMod.VOG17_BLAST) reflected*=.66f;
        blast(mc,p,KvnMod.BLAST_ECHO.get(),gain*reflected,wave.pitch,take);
        if (sound==KvnMod.AIR_BLAST || sound==KvnMod.DROP_BLAST) return;
        if (wall || distance>=48) return;
        var debris=switch (wave.material) {
            case WOOD,SOIL -> KvnMod.BLAST_SOIL;
            case STONE,GLASS -> KvnMod.BLAST_STONE;
            case METAL -> KvnMod.BLAST_METAL;
            default -> null;
        };
        float close=FireDetail.fade(distance*distance,48);
        if (debris!=null) {
            float scatter=sound==KvnMod.SWIFT_OFSP || sound==KvnMod.MAVIC_OFSP ? .35f :
                    sound==KvnMod.SWIFT_TBG || sound==KvnMod.FPV_BLAST ? .13f : .23f;
            blast(mc,p,debris.get(),gain*close*scatter,wave.pitch,take);
        }
        if (sound==KvnMod.HORNET_BLAST)
            playAt(mc,KvnMod.HORNET_BREAK,p,CHANNEL,.22f*close,1,0);
    }

    private static void blast(Minecraft mc,Vec3 p,SoundEvent sound,float gain,float pitch,long seed) {
        blast(mc,p,sound.getLocation(),gain,pitch,seed);
    }

    private static void blast(Minecraft mc,Vec3 p,ResourceLocation sound,float gain,float pitch,long seed) {
        if (gain<.003f) return;
        p=spatial(mc,p);
        // The custom rolloff already includes distance. Leave positional stereo enabled.
        mc.getSoundManager().play(new SimpleSoundInstance(sound,CHANNEL,gain,pitch,
                RandomSource.create(seed),false,0,SoundInstance.Attenuation.NONE,p.x,p.y,p.z,false));
    }

    // Each blast event contains three equally weighted entries. Vanilla draws
    // nextInt(totalWeight) first. Keep both perspectives on the same take.
    static long takeSeed(RandomSource source,int previous) {
        long seed;
        do seed=source.nextLong(); while (RandomSource.create(seed).nextInt(3)==previous);
        return seed;
    }

    private static long blastSeed(KvnMod.FlightSound pair) {
        long seed=takeSeed(random,takes.getOrDefault(pair,-1));
        takes.put(pair,RandomSource.create(seed).nextInt(3));
        return seed;
    }

    static void playAt(Minecraft mc,KvnMod.FlightSound pair,Vec3 p,SoundSource source,float volume,float pitch) {
        playAt(mc,pair,p,source,volume,pitch,delay(ear(mc).distanceTo(p)));
    }

    private static void playAt(Minecraft mc,KvnMod.FlightSound pair,Vec3 p,SoundSource source,float volume,float pitch,int wait) {
        var eye=ear(mc);
        double range=eye.distanceTo(p);
        if (range>=pair.radius()) return;
        boolean wall=blocked(mc,eye,p);
        double distance=pair==KvnMod.GERAN_BOOSTER ? Math.max(0,range-38)*.66 : range;
        float blend=farMix(distance,pair.radius(),wall?1:0);
        float gain=volume*(wall?.45f:1f);
        // Pick the same take from the two matching sound banks at crossfade distances.
        long seed=random.nextLong();
        play(mc,p,source,pair.near().get(),gain*Mth.sqrt(1-blend),pitch,wait,seed);
        play(mc,p,source,pair.far().get(),gain*Mth.sqrt(blend),pitch,wait,seed);
    }

    private static void play(Minecraft mc,Vec3 p,SoundSource source,SoundEvent sound,float gain,float pitch,int wait,long seed) {
        if (gain<.003f) return;
        boolean booster=sound==KvnMod.GERAN_BOOSTER.near().get() || sound==KvnMod.GERAN_BOOSTER.far().get();
        p=booster ? playerSpace(mc,p) : spatial(mc,p);
        var cue=new SimpleSoundInstance(sound.getLocation(),source,gain,pitch,
                RandomSource.create(seed),false,0,SoundInstance.Attenuation.LINEAR,p.x,p.y,p.z,booster);
        if (wait==0) mc.getSoundManager().play(cue);
        else mc.getSoundManager().playDelayed(cue,wait);
    }

    private void mix(Vec3 here,float rpm,float velocity,float signal,boolean justSpawned) {
        ticks++;
        var mc=Minecraft.getInstance();
        var eye=ear(mc);
        double direct=here.distanceTo(eye);
        boolean audible=mc.player!=null && direct<kind.radius()+32
                && mc.options.getSoundSourceVolume(SoundSource.MASTER)>0
                && mc.options.getSoundSourceVolume(CHANNEL)>0;
        if (!audible) {
            if (observed) silence();
            observed=false;
            running=rpm>120;
            return;
        }

        if (!observed || here.distanceToSqr(positions[(cursor-1)&mask])>100) {
            java.util.Arrays.fill(history,rpm);
            java.util.Arrays.fill(positions,here);
            java.util.Arrays.fill(velocities,velocity);
        }
        history[cursor]=rpm;
        positions[cursor]=here;
        velocities[cursor]=velocity;
        // Interpolate delay so that crossing a 17-block boundary never repeats
        // or skips a full frame of travel. Apply the same delay to rotor load.
        double lag=geran ? travelTime(positions,cursor,eye) : Math.min(mask-.01,direct*20/343);
        int recent=(cursor-(int)lag)&mask;
        int older=(recent-1)&mask;
        float fraction=(float)(lag-(int)lag);
        source=positions[recent].lerp(positions[older],fraction);
        rpm=Mth.lerp(fraction,history[recent],history[older]);
        velocity=Mth.lerp(fraction,velocities[recent],velocities[older]);
        cursor=(cursor+1)&mask;
        double range=source.distanceTo(eye);
        if (kind==FlightNoise.Source.IGLA) {
            mix.update(1,velocity,range,.32f);
            float gain=.68f*mix.drive*FlightMix.gain(range,kind.radius())*signal;
            near=layer(near,KvnMod.IGLA_MOTOR.get(),gain,mix.rate);
            if (mix.pass) accent=replace(accent,KvnMod.IGLA_PASS.get(),.45f*gain,mix.rate);
            observed=true;
            return;
        }
        var motor=kind.motor();
        boolean rotating=rpm>(running ? 120 : 360);
        boolean changed=rotating!=running;
        running=rotating;
        float target=Mth.clamp(rpm/motor.maxRpm(),0,1);
        var bands=motor.thrust();
        boolean jet=motor==KvnMod.GERAN_4_MOTOR;
        boolean prop=motor==KvnMod.GERAN_2_MOTOR;
        if (geran) {
            // Use a short segment to smooth interpolation and packet corrections.
            double fall=(positions[(recent-3)&mask].y-positions[recent].y)/3;
            mix.descend(running ? fall : 0,velocity);
        }
        if (bands!=null) mix.updateFpv(target,velocity,range);
        else if (jet) mix.updateJet(target,velocity,range);
        else mix.update(target,velocity,range,motor==KvnMod.MAVIC_MOTOR ? .21f : .31f);
        if (!observed || (ticks+id)%6==0 || changed) {
            // Trace cover in the listener's vicinity, not kilometres of unloaded terrain.
            Vec3 end=geran && range>256 ? eye.lerp(source,256/range) : source;
            obstructed=range<motor.radius() && (running || mix.air>.01f) && blocked(mc,eye,end);
        }
        cover=Mth.lerp(observed?.21f:1f,cover,obstructed?1f:0f);
        float band=geran ? jetMix(range,cover) : 0;
        float blend=geran ? band*.5f : farMix(range,motor.radius(),cover);
        float distanceGain=geran ? FlightMix.geranGain(range,motor.radius())
                : FlightMix.droneGain(range,motor.radius());
        float gain=distanceGain*(1-.64f*cover)*signal;
        if (changed && (observed || justSpawned || target<.28f)) {
            var sample=running ? motor.start() : motor.stop();
            float level=(bands!=null ? .075f : running ? .48f : .42f)*gain;
            if (geran) {
                transition=replace(transition,sample.near().get(),level*Mth.sqrt(1-blend),mix.rate*tuning);
                distantTransition=replace(distantTransition,sample.far().get(),level*Mth.sqrt(blend),mix.rate*tuning);
            } else transition=replace(transition,(blend<.5f ? sample.near() : sample.far()).get(),level,mix.rate*tuning);
            if (running) started=ticks;
        }
        observed=true;
        // No separate pass for either Geran. The jet has its whistle, and over
        // the piston motor a second recording rattled right in the ear.
        if (mix.pass && gain>.05f && !geran) {
            accent=replace(accent,motor.pass().get(),.26f*gain*mix.air,mix.rate);
        } else if (bands!=null && mix.surge!=0 && running && ticks-started>12 && blend<.75f) {
            accent=replace(accent,(mix.surge>0 ? bands.up() : bands.cut()).get(),
                    .14f*gain*(1-blend),mix.rate*tuning);
        }
        if (jet) passWhistle(source.subtract(eye),positions[recent].subtract(positions[(recent-3)&mask]).scale(1./3),signal);
        // Obstruction and distance affect the wash before the motor tone.
        float air=(geran ? .15f : .29f)*mix.air;
        float wash=geran ? Math.max(0,1-band)*mix.drive : 1-blend;
        float rush=.83f+.31f*mix.air;
        wind=layer(wind,motor.air().get(),air*gain*wash,rush*mix.rate);
        if (!running && mix.drive<.026f) {
            stopMotor();
            return;
        }
        float fade=started==0 ? 1 : Mth.clamp((ticks-started+1)/(jet ? 18f : 10f),0,1);
        if (!running) fade*=Math.min(1,mix.drive*4);
        float volume=(motor==KvnMod.MAVIC_MOTOR ? .63f : .89f)*(.28f+.72f*mix.drive)*fade*gain;
        float pitch=jet ? .84f+.21f*mix.drive : prop ? .83f+.22f*mix.drive
                : motor==KvnMod.MAVIC_MOTOR ? .87f+.25f*mix.drive
                : bands!=null ? mix.rotorPitch() : .78f+.38f*mix.drive;
        // The airflow spins the propeller up in a dive.
        if (prop) pitch=Mth.lerp(mix.dive,pitch,1.11f);
        if (!geran) {
            // A quadcopter keeps correcting its revs, a single propeller hunts slowly.
            volume*=FlightMix.drift(range,ticks,id);
            pitch*=1+(bands!=null ? .012f*FlightMix.hunting(ticks*3,id)
                    : motor==KvnMod.MAVIC_MOTOR ? .007f*FlightMix.hunting(ticks*2,id)
                    : .005f*FlightMix.hunting(ticks,id));
        }
        float close=volume*Mth.sqrt(1-blend);
        float worldPitch=pitch*mix.rate*tuning;
        if (geran) {
            if (prop) {
                volume*=FlightMix.drift(range,ticks,id);
                worldPitch*=1+.006f*FlightMix.hunting(ticks,id);
            }
            float level=mix.dive*gain*(1-cover*.8f)*FlightMix.whistle(range*(jet ? 1 : .82));
            var note=jet ? KvnMod.GERAN_4_DIVE : KvnMod.GERAN_2_DIVE;
            // The Geran-2 dive was cut from the motor recording and carries the same
            // blade tone. At any other pitch it is heard as a second aircraft.
            float sweep=jet ? (.91f+.14f*mix.dive)*mix.rate : worldPitch;
            dive=layer(dive,note.get(),level*fade,sweep);
            volume*=1-.14f*mix.dive;
            float local=Mth.sqrt(Math.max(0,1-band));
            float mid=Mth.sqrt(1-Math.abs(band-1));
            float distant=Mth.sqrt(Math.max(0,band-1));
            near=layer(near,motor.flight().near().get(),volume*local,worldPitch);
            middle=layer(middle,motor.frame().get(),volume*1.08f*mid,worldPitch);
            far=layer(far,motor.flight().far().get(),volume*1.20f*distant,worldPitch);
            return;
        }
        if (bands!=null) {
            // All three loops hold the same blade tone (KVN 240 Hz, Swift 385 Hz),
            // so the crossovers never sound like a second aircraft.
            low=layer(low,bands.low().get(),close*mix.low,worldPitch);
            high=layer(high,bands.high().get(),close*mix.high,worldPitch);
            close*=mix.mid;
        }
        near=layer(near,motor.flight().near().get(),close,worldPitch);
        far=layer(far,motor.flight().far().get(),volume*1.16f*Mth.sqrt(blend),worldPitch);
    }

    // The falling pitch is already in the recording. Start it ahead of the pass,
    // so that the drop is heard just as the aircraft goes by.
    private void passWhistle(Vec3 offset,Vec3 velocity,float signal) {
        double arrival=FlightMix.passArrival(offset,velocity);
        boolean moving=velocity.lengthSqr()>.65*.65;
        int age=ticks-whistled;
        if (age>=WHISTLE_TICKS) {
            whistle=null;
            if (!running || !moving || mix.dive>.1f || arrival>WHISTLE_LEAD || arrival<WHISTLE_LEAD*.6) return;
            clearance=FlightMix.clearance(offset,velocity);
            float gain=whistleGain(signal);
            if (gain<.01f) return;
            whistle=replace(null,KvnMod.GERAN_4_WHISTLE.get(),gain,tuning);
            whistled=ticks;
        } else if (whistle!=null) {
            // Follow a turn on the way in. Past the listener the level is the recording's.
            if (moving && arrival>0) clearance=FlightMix.clearance(offset,velocity);
            whistle.set(running ? whistleGain(signal) : 0,tuning);
        }
    }

    private float whistleGain(float signal) {
        // A dive has a whistle of its own. Two at once sound like two aircraft.
        float level=Math.max(0,1-3*mix.dive);
        return .65f*FlightMix.whistlePassGain(clearance)*(1-.7f*cover)*mix.air*signal*level;
    }

    private Voice replace(Voice old,SoundEvent sound,float gain,float pitch) {
        if (old!=null) old.finish();
        if (gain<.001f) return null;
        var v=new Voice(sound,false);
        v.set(gain,pitch);
        Minecraft.getInstance().getSoundManager().play(v);
        return v;
    }

    private Voice layer(Voice voice,SoundEvent sound,float volume,float pitch) {
        if (volume<.0008f) {
            if (voice!=null && voice.getVolume()>.001f) {
                voice.set(0,pitch);
                return voice;
            }
            if (voice!=null) voice.finish();
            return null;
        }
        var manager=Minecraft.getInstance().getSoundManager();
        if (voice==null || ticks%20==0 && !manager.isActive(voice)) {
            voice=new Voice(sound,true);
            voice.set(volume,pitch);
            manager.play(voice);
        } else voice.set(volume,pitch);
        return voice;
    }

    private void stopMotor() {
        if (near!=null) near.finish();
        if (middle!=null) middle.finish();
        if (far!=null) far.finish();
        if (low!=null) low.finish();
        if (high!=null) high.finish();
        if (dive!=null) dive.finish();
        if (whistle!=null) whistle.finish();
        near=middle=far=low=high=dive=whistle=null;
        mix.dive=0;
    }

    private void silence() {
        observed=false;
        stopMotor();
        if (transition!=null) transition.finish();
        if (distantTransition!=null) distantTransition.finish();
        if (accent!=null) accent.finish();
        if (wind!=null) wind.finish();
        transition=distantTransition=accent=wind=null;
    }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) {
        var e=event.getEntity();
        if (!e.level().isClientSide() || !(e instanceof Drone || e instanceof IglaMissile)) return;
        var audio=voices.get(e.getId());
        if (audio==null) return;
        if (audio.goal!=null && clock-audio.sampled<TIMEOUT
                && e.getRemovalReason()==Entity.RemovalReason.UNLOADED_TO_CHUNK) return;
        voices.remove(e.getId());
        audio.silence();
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) clear();
    }

    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> clear());
    }

    private static void clear() {
        voices.values().forEach(DroneAudio::silence);
        voices.clear();
        waves.clear();
        if (ring!=null) {
            Minecraft.getInstance().getSoundManager().stop(ring);
            ring=null;
        }
        BlastShock.listener.clear();
        clock=0;
        takes.clear();
        IglaView.clearAudio();
    }

    private final class Voice extends AbstractTickableSoundInstance {
        private float targetGain,targetPitch;
        private boolean primed;
        private final float follow;
        Voice(SoundEvent sound,boolean repeat) {
            super(sound,CHANNEL,SoundInstance.createUnseededRandom());
            looping=repeat;
            follow=repeat ? .32f : .58f;
            relative=true;
            // Distance is applied exactly once in FlightMix. Preserve 3D panning.
            attenuation=SoundInstance.Attenuation.NONE;
            position();
        }
        void set(float gain,float rate) {
            if (!primed) {
                volume=looping ? gain*.25f : gain;
                pitch=rate;
                primed=true;
            }
            targetGain=gain;
            targetPitch=rate;
        }
        private void position() {
            var p=playerSpace(Minecraft.getInstance(),DroneAudio.this.source);
            x=p.x; y=p.y; z=p.z;
        }
        void finish() {
            stop();
            Minecraft.getInstance().getSoundManager().stop(this);
        }
        @Override public void tick() {
            position();
            volume=Mth.lerp(follow,volume,targetGain);
            pitch=Mth.lerp(looping ? .44f : .72f,pitch,targetPitch);
        }
    }
}
