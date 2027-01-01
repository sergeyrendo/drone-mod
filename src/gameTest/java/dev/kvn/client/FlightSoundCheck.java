package dev.kvn.client;

import dev.kvn.Drone;
import dev.kvn.FlightNoise;
import dev.kvn.SkyBurst;
import dev.kvn.Grenade;
import dev.kvn.GrenadeBurst;
import dev.kvn.IglaMissile;
import dev.kvn.KvnMod;
import dev.kvn.WingVariant;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

import java.io.IOException;
import java.util.HashSet;
import java.util.HashMap;

/** Opt-in test only. The actual client mixer is fed deterministic telemetry. No server entities. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class FlightSoundCheck {
    private static final boolean ENABLED=Boolean.getBoolean("kvn.sound.benchmark");
    private static final boolean DEPARTURE=Boolean.getBoolean("kvn.sound.departure");
    private static final boolean GERAN=Boolean.getBoolean("kvn.sound.geran");
    private static final boolean SHOCK=Boolean.getBoolean("kvn.sound.shock");
    private static net.minecraft.client.sounds.SoundEngine engine;
    private static final HashMap<String,Integer> starts=new HashMap<>();
    private static boolean driving;
    private static final IglaView.Signal signal=new IglaView.Signal();
    private static ItemStack tube;
    private static Drone[] fleet;
    private static IglaMissile missile;
    private static int clock;
    private static final int[] DISTANCES={3,128,256,512,1024};
    private static int beforeRange;
    private static long deadline;

    @SubscribeEvent public static void played(PlaySoundEvent event) {
        if (!ENABLED || event.getSound()==null) return;
        engine=event.getEngine();
        var key=event.getSound().getLocation();
        if (!key.getNamespace().equals(KvnMod.ID)) return;
        // An aircraft left in the test world, with its locator, is not under test here.
        if (GERAN && !driving && !key.getPath().startsWith("flight_geran_")) {
            System.out.println("SOUND_EXTERNAL "+clock+" "+key.getPath());
            return;
        }
        if (key.getPath().startsWith("flight_") && event.getSound().getSource()!=SoundSource.BLOCKS)
            throw new AssertionError("Wrong mixer category for "+key);
        // A real player may also fly a KVN in this test world. Only measure the
        // scripted sources, plus the one sound scheduled via playDelayed.
        if (GERAN && key.getPath().startsWith("flight_geran_") && !event.getSound().isRelative())
            throw new AssertionError("World camera anchor on "+key);
        if (GERAN && key.getPath().startsWith("flight_geran_") || SHOCK || DEPARTURE || driving || key.getPath().equals("igla_search") || key.getPath().equals("igla_locked")
                || ((key.getPath().equals("flight_kvn_blast_far") || key.getPath().equals("flight_blast_echo"))
                    && clock>=581 && clock<=590)
                || (clock>=1580 && key.getPath().startsWith("flight_"))) {
            starts.merge(key.getPath(),1,Integer::sum);
            System.out.println("SOUND_START "+clock+" "+key.getPath());
        } else System.out.println("SOUND_EXTERNAL "+clock+" "+key.getPath());
    }

    private static void decode(Minecraft mc) {
        int count=0;
        var rng=RandomSource.create(321);
        var ids=new HashSet<>(BuiltInRegistries.SOUND_EVENT.keySet());
        for (var kind:FlightNoise.Blast.values()) {
            if (kind!=FlightNoise.Blast.AIR && kind!=FlightNoise.Blast.DROP)
                ids.add(kind.sound().near().get().getLocation().withSuffix("_close"));
        }
        for (var id:ids) {
            if (GERAN && !id.getPath().startsWith("flight_geran_")) continue;
            if (SHOCK && !id.getPath().endsWith("_blast_close")) continue;
            if (!id.getNamespace().equals(KvnMod.ID) ||
                    !(id.getPath().startsWith("flight_") || id.getPath().startsWith("igla_"))) continue;
            var event=mc.getSoundManager().getSoundEvent(id);
            if (event==null || event.getWeight()==0) throw new AssertionError(id);
            var files=new HashSet<String>();
            for (int i=0;i<128 && files.size()<event.getWeight();i++) {
                var file=event.getSound(rng);
                if (!files.add(file.getPath().toString())) continue;
                try (var input=mc.getResourceManager().open(file.getPath()); var stream=new JOrbisAudioStream(input)) {
                    var data=stream.readAll();
                    if (!data.hasRemaining() || stream.getFormat().getChannels()!=1 ||
                            stream.getFormat().getSampleRate()!=48000) throw new AssertionError(file.getPath());
                    if (id.getPath().equals("flight_blast_echo")) {
                        double tail=0;
                        if (data.remaining()<48000*6) throw new AssertionError("Short echo "+id);
                        for (int j=96000;j<120000;j++) tail+=Math.pow(data.getShort(j*2),2);
                        if (Math.sqrt(tail/24000)<350) throw new AssertionError("Silent echo "+id);
                    }
                    if (id.getPath().matches("flight_.*_(fly|fly_far|air|low|high|frame|dive)|igla_(search|locked|motor)")) {
                        double diff=0;
                        int n=data.remaining()/2;
                        for (int j=1;j<n;j++) diff+=Math.pow(data.getShort(j*2)-data.getShort(j*2-2),2);
                        double seam=Math.abs(data.getShort(0)-data.getShort(n*2-2))/Math.sqrt(diff/(n-1));
                        System.out.printf(java.util.Locale.ROOT,"SOUND_LOOP %s %d %.3f%n",id,n,seam);
                        if (n<288000 || n>576000 || !Double.isFinite(seam) || seam>5) throw new AssertionError(id+" seam "+seam);
                    }
                    count++;
                } catch (IOException ex) { throw new AssertionError(file.getPath().toString(),ex); }
            }
            if (files.size()!=event.getWeight()) throw new AssertionError(id);
        }
        System.out.println("SOUND_DECODE_OK "+count);
    }

    private static void remove(Entity entity) {
        entity.discard();
        DroneAudio.leave(new EntityLeaveLevelEvent(entity,entity.level()));
    }

    private static void update(Drone drone,Vec3 p,double speed,float rpm) {
        drone.tickCount++;
        drone.setPos(p);
        drone.setDeltaMovement(speed,0,0);
        DroneAudio.update(drone,rpm);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (!ENABLED) return;
        var mc=Minecraft.getInstance();
        if (deadline==0) deadline=System.nanoTime()+220_000_000_000L;
        if (System.nanoTime()>deadline) {mc.stop();return;}
        if (mc.level==null || mc.player==null || mc.getOverlay()!=null || (clock==0 && mc.screen!=null)) return;
        driving=true;
        try {
            if (GERAN) geranPass(mc);
            else if (SHOCK) shock(mc);
            else if (DEPARTURE) departure(mc);
            else scenario(mc);
        } finally {
            driving=false;
        }
    }

    private static void geranPass(Minecraft mc) {
        if (clock==0) {
            decode(mc);
            fleet=new Drone[]{WingVariant.GERAN_2_WHITE.aircraftType().create(mc.level),
                    WingVariant.GERAN_2_BLACK.aircraftType().create(mc.level),
                    WingVariant.GERAN_4.aircraftType().create(mc.level), WingVariant.GERAN_4.aircraftType().create(mc.level)};
        }
        int index=clock/300, t=clock++%300-30;
        if (index>=fleet.length) return;
        boolean jet=index>=2, diving=index==1 || index==3;
        String prefix=jet ? "flight_geran_4_" : "flight_geran_2_";
        var drone=fleet[index];
        if (t<0) {
            if (t==-30) starts.clear();
            int range=jet ? 4000 : 5000;
            if (t%FlightNoise.INTERVAL==0)
                DroneAudio.receive(new FlightNoise.Engine(drone.getId(),FlightNoise.Source.of(drone),
                        mc.player.getEyePosition().add(0,0,range),7800));
            if (t==-1) {
                if (starts.getOrDefault(prefix+"fly_far",0)!=1)
                    throw new AssertionError("No distant motor "+range+" "+starts);
                System.out.println("GERAN_RANGE_OK "+index+" "+range);
                DroneAudio.leave(new EntityLeaveLevelEvent(drone,mc.level));
            }
            return;
        }
        if (t==0) starts.clear();
        double speed=jet ? 6 : 4.5;
        // Dive at 80 degrees, then pull out just short of the listener.
        double altitude=(jet && !diving ? 100 : 8)+(diving ? Math.max(0,125-t)*speed*.985 : 0);
        double along=diving && t<125 ? (t-125)*speed*.174-5*speed : (t-130)*speed;
        update(drone,mc.player.getEyePosition().add(along,altitude,0),speed,7800);
        if (t!=269) return;
        remove(drone);
        if (starts.getOrDefault(prefix+"dive",0)!=(diving ? 1 : 0))
            throw new AssertionError("Dive layer "+index+" "+starts);
        if (starts.getOrDefault(prefix+"whistle",0)!=(jet ? 1 : 0))
            throw new AssertionError("Pass whistle "+index+" "+starts);
        for (var part:new String[]{"fly_far","frame","fly","air","flyby"}) {
            int count=starts.getOrDefault(prefix+part,0);
            if (part.equals("flyby") ? count!=(jet ? 0 : 1) : count<1)
                throw new AssertionError(prefix+part+" starts "+starts);
        }
        if (starts.keySet().stream().anyMatch(name->!name.startsWith(prefix)))
            throw new AssertionError("Mixed Geran sounds "+starts);
        System.out.println("GERAN_SOUND_OK "+index+" "+starts);
        if (index==fleet.length-1) mc.stop();
    }

    private static void shock(Minecraft mc) {
        int t=clock++;
        var ear=mc.player.getEyePosition();
        if (t==0) decode(mc);
        if (t==30) DroneAudio.explosion(mc,KvnMod.AIR_BLAST,ear.add(0,15.1,0),1,true);
        if (t==40) {
            if (BlastShock.muffled()) throw new AssertionError("Concussion past 15 blocks");
            DroneAudio.explosion(mc,KvnMod.KVN_BLAST,ear.add(0,3,0),1,false);
        }
        if (t==36 || t==43 || t==54 || t==112) {
            net.minecraft.client.Screenshot.grab(mc.gameDirectory,"blast-"+t+".png",mc.getMainRenderTarget(),
                    message->System.out.println(message.getString()));
            var ambient=new net.minecraft.client.resources.sounds.SimpleSoundInstance(KvnMod.HORNET_BREAK.near().get(),
                    SoundSource.BLOCKS,1,1,RandomSource.create(1),ear.x,ear.y,ear.z);
            ambient.resolve(mc.getSoundManager());
            try {
                var volume=engine.getClass().getDeclaredMethod("calculateVolume",net.minecraft.client.resources.sounds.SoundInstance.class);
                volume.setAccessible(true);
                float ratio=(float)volume.invoke(engine,ambient)/ambient.getVolume();
                float dark=BlastShock.listener.darkness(0);
                System.out.println("BLAST_SHOCK "+t+" volume="+ratio+" darkness="+dark);
                if (Math.abs(ratio-BlastShock.listener.worldGain())>.001 || t==43 && (ratio>.2f || dark<.65f)
                        || (t==36 || t==112) && (ratio!=1 || dark!=0))
                    throw new AssertionError("Incorrect world gain or overlay at "+t);
            } catch (ReflectiveOperationException ex) {
                throw new AssertionError(ex);
            }
        }
        if (t==114) DroneAudio.explosion(mc,KvnMod.FPV_BLAST,ear.add(0,15,0),1,false);
        if (t==117) {
            if (!BlastShock.muffled() || BlastShock.listener.darkness(0)<.4f)
                throw new AssertionError("Missing shock at 15 blocks");
            DroneAudio.shock(ear);
        }
        if (t==126) {
            if (starts.getOrDefault("concussion_ring",0)!=2) throw new AssertionError("Missing or stacked ringing "+starts);
            for (String id:new String[]{"flight_kvn_blast_close","flight_fpv_blast_close","flight_fpv_blast"})
                if (starts.getOrDefault(id,0)!=1) throw new AssertionError(id);
            if (starts.containsKey("flight_kvn_blast") || starts.getOrDefault("flight_blast_echo",0)!=3)
                throw new AssertionError("Duplicate transient or return "+starts);
            System.out.println("BLAST_SHOCK_OK");
            mc.stop();
        }
    }

    // One continuous trip, including the change from a tracked entity to
    // sparse engine packets. There should only ever be one far motor loop.
    private static void departure(Minecraft mc) {
        int t=clock++;
        if (t==0) {
            fleet=new Drone[]{KvnMod.SWIFT_ENTITY.get().create(mc.level)};
            System.out.println("DEPARTURE_BEGIN");
        }
        var swift=fleet[0];
        double speed=Math.clamp((t-60)/20.,0,1)*1.65;
        double travel=Math.clamp(t-60,0,20);
        double distance=3+travel*(travel+1)*1.65/40+Math.max(t-80,0)*1.65;
        var point=mc.player.getEyePosition().add(0,1,distance);
        int rpm=t<28 ? 4600 : 14800;
        if (distance>=64 && distance<FlightNoise.Source.SWIFT.radius()+32 && t%FlightNoise.INTERVAL==0)
            DroneAudio.receive(new FlightNoise.Engine(swift.getId(),FlightNoise.Source.SWIFT,point,rpm));
        if (t<190) update(swift,point,speed,rpm);
        if (t==190) {
            swift.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            DroneAudio.leave(new EntityLeaveLevelEvent(swift,mc.level));
        }
        for (int d:DISTANCES) if (distance>=d && distance-speed<d)
            System.out.println("DEPARTURE_DISTANCE "+t+" "+d);
        if (t==1090) {
            if (starts.getOrDefault("flight_fpv_fly_far",0)!=1 ||
                    starts.getOrDefault("flight_fpv_air",0)!=1 ||
                    starts.getOrDefault("flight_fpv_start",0)!=1)
                throw new AssertionError("Loop interrupted during departure "+starts);
            System.out.println("DEPARTURE_OK "+starts);
            mc.stop();
        }
    }

    private static void scenario(Minecraft mc) {
        if (clock==0) {
            if (mc.options.getSoundSourceVolume(SoundSource.BLOCKS)!=1
                    || mc.options.getSoundSourceVolume(SoundSource.NEUTRAL)!=0)
                throw new AssertionError("Sound test must mute neutral mobs and enable blocks");
            decode(mc);
            fleet=new Drone[]{KvnMod.FLYING_DRONE.get().create(mc.level),KvnMod.SWIFT_ENTITY.get().create(mc.level),
                    WingVariant.LANCET.aircraftType().create(mc.level),WingVariant.BULAVA.aircraftType().create(mc.level),
                    KvnMod.HORNET_ENTITY.get().create(mc.level),KvnMod.MAVIC_ENTITY.get().create(mc.level)};
            missile=KvnMod.FLYING_MISSILE.get().create(mc.level);
            var remote=new RemotePlayer(mc.level,new GameProfile(UUID.randomUUID(),"Observer"));
            tube=new ItemStack(KvnMod.IGLA.get());
            signal.update(mc,remote,tube,true);
            if (signal.state()!=0) throw new AssertionError("Remote search audible");
            signal.update(mc,mc.player,tube,true);
            CustomData.update(DataComponents.CUSTOM_DATA,tube,tag->{
                tag.putInt("IglaTarget",7);
                tag.putBoolean("IglaLocked",true);
            });
            signal.update(mc,remote,tube,true);
            if (signal.state()!=-1) throw new AssertionError("Remote lock audible");
            signal.update(mc,mc.player,tube,true);
            if (signal.state()!=7) throw new AssertionError("Local lock missing");
            signal.update(mc,mc.player,tube,false);
            System.out.println("SOUND_LOCAL_SIGNALS_OK");
        }
        int t=clock++;
        // A pass dips below five blocks briefly. The far loop should fade
        // there without restarting, then a separate remote ID starts once.
        if (t==1579 || t==1761) {
            int expected=t==1579 ? 1 : 2;
            for (String motor:new String[]{"flight_kvn_fly_far","flight_hornet_fly_far"})
                if (starts.getOrDefault(motor,0)!=expected)
                    throw new AssertionError("Distant loop starts at "+t+" "+motor+" "+starts);
        }
        if (t==355) signal.update(mc,mc.player,new ItemStack(KvnMod.IGLA.get()),true);
        if (t==390) signal.update(mc,mc.player,tube,true);
        if (t==430) signal.clear(mc);
        if (t%200==0) System.out.println("SOUND_TICK "+t);
        var p=mc.player.getEyePosition().add(0,1,3);
        if (t>=655 && t<=1105 && (t-655)%50==0) {
            int i=(t-655)/50;
            var banks=java.util.List.of(KvnMod.VOG_BLAST,KvnMod.VOG17_BLAST,KvnMod.MAVIC_OFSP,KvnMod.FPV_BLAST,
                    KvnMod.SWIFT_VL,KvnMod.SWIFT_OFSP,KvnMod.SWIFT_TBG,KvnMod.LANCET_BLAST,KvnMod.HORNET_BLAST,KvnMod.BULAVA_BLAST);
            var ground=switch (i) {
                case 1,5 -> SkyBurst.Kind.STONE;
                case 4 -> SkyBurst.Kind.METAL;
                case 7,8,9 -> SkyBurst.Kind.AIRBURST;
                default -> SkyBurst.Kind.SOIL;
            };
            DroneAudio.detonation(mc,banks.get(i),p,1,ground);
        }
        if (t<1200) {
            if (t==630) mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            if (t==770) mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
            if (t==880) mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            for (int i=0;i<2;i++) update(fleet[i],p.add(i==0 ? -2 : 2,0,0),0,i==0 ? 5080 : 7600);
        } else if (t<1300) {
            float thrust=t<1230 ? .95f : t<1260 ? .15f : 0;
            for (int i=0;i<2;i++) update(fleet[i],p,thrust,thrust*(i==0 ? 11600 : 17300));
        }
        if (t>=40 && t<280) {
            int wing=2+(t-40)/80;
            double x=((t-40)%80-40)*1.46;
            update(fleet[wing],p.add(x,0,0),1.46,6100);
            if (t==119 || t==199) update(fleet[wing],p.add(300,0,0),0,0);
        } else if (t>=280 && t<340) {
            update(fleet[4],p,1.3,0);
        } else if (t>=340 && t<430) {
            for (int i=2;i<fleet.length;i++) update(fleet[i],p.add(i-2,1,0),.65,5200);
        } else if (t==430) {
            for (int i=2;i<fleet.length;i++) remove(fleet[i]);
            mc.level.playLocalSound(p.x,p.y,p.z,KvnMod.IGLA_FIRE.get(),SoundSource.PLAYERS,1,1,false);
        } else if (t>=442 && t<480) {
            missile.tickCount++;
            missile.setPos(p.add((t-460)*2.5,0,0));
            missile.setDeltaMovement(2.5,0,0);
            DroneAudio.missile(missile);
        } else if (t==480) {
            remove(missile);
            var burst=new GrenadeBurst(p,Grenade.Kind.OFSP_25,java.util.List.of());
            if (!burst.iglaImpact() || new GrenadeBurst(p,Grenade.Kind.VOG_17,java.util.List.of()).iglaImpact()
                    || new GrenadeBurst(p,Grenade.Kind.OFSP_25,java.util.List.of(Vec3.ZERO)).iglaImpact())
                throw new AssertionError("Igla and payload effects conflated");
            GrenadeParticles.play(burst);
        } else if (t==520 || t==580) {
            DroneAudio.explosion(mc,KvnMod.KVN_BLAST,p.add(t==520 ? 0 : 100,0,0),1,false);
        } else if (t==1300) {
            remove(fleet[1]);
        } else if (t>=1320 && t<1560) {
            // Solo pass, now audible over the entire 384-block trajectory.
            update(fleet[0],p.add((t-1440)*1.6,0,0),1.6,8100);
        } else if (t==1560) {
            remove(fleet[0]);
        } else if (t>=1580 && t<1660 && t%5==0) {
            // No entity, only the same few packets per second as a distant player receives.
            DroneAudio.receive(new FlightNoise.Engine(-100,FlightNoise.Source.KVN,p.add(550,0,0),8200));
        } else if (t>=1680 && t<1760 && t%5==0) {
            DroneAudio.receive(new FlightNoise.Engine(-101,FlightNoise.Source.HORNET,p.add(-900,0,0),7900));
        } else if (t==1770 || t==1820) {
            var which=t==1770 ? FlightNoise.Blast.SWIFT : FlightNoise.Blast.WING;
            DroneAudio.receive(new FlightNoise.Report(p.add(t==1770 ? 1024 : -2048,0,0),which,1));
        } else if (t==2060) {
            System.out.println("SOUND_EVENTS "+starts);
            for (String id:new String[]{"vog_blast","vog17_blast","mavic_ofsp_blast","fpv_blast","fpv_vl_blast",
                    "fpv_ofsp_blast","fpv_tbg_blast","lancet_blast","hornet_blast","bulava_blast"})
                if (starts.getOrDefault("flight_"+id+"_close",0)!=1) throw new AssertionError(id);
            if (starts.getOrDefault("flight_blast_metal",0)!=1) throw new AssertionError("Missing metal layer");
            if (starts.getOrDefault("flight_blast_soil",0)!=4 || starts.getOrDefault("flight_blast_stone",0)!=2)
                throw new AssertionError("Unexpected surface layer count");
            if (starts.getOrDefault("flight_blast_echo",0)!=15) throw new AssertionError("Missing or duplicated returns");
            if (starts.keySet().stream().anyMatch(k->k.endsWith("_frame")))
                throw new AssertionError("Unexpected sound from drone camera");
            for (String id:new String[]{"flight_hornet_flyby","flight_bulava_flyby","flight_lancet_flyby",
                    "igla_search","igla_locked","flight_kvn_flyby",
                    "igla_motor","igla_pass","igla_fire","flight_air_blast","flight_kvn_blast_close","flight_kvn_blast_far",
                    "flight_fpv_blast_far","flight_hornet_blast_far"}) {
                if (starts.getOrDefault(id,0)!=1) throw new AssertionError(id);
            }
            if (starts.getOrDefault("flight_kvn_low",0)!=2 || starts.getOrDefault("flight_fpv_low",0)!=2)
                throw new AssertionError("Unwanted restart during steady hover");
            fleet[1]=KvnMod.SWIFT_ENTITY.get().create(mc.level);
            System.out.println("SOUND_SOLO_FPV "+clock);
        } else if (t>2060 && t<2300) {
            // A single operator, a throttle step and continuous departure through
            // 10 blocks. No concurrent explosions or second engine in this pass.
            int dt=t-2061;
            float load=dt<30 ? .28f : dt<190 ? .89f : dt<212 ? .24f : 0;
            double distance=3+Math.clamp((dt-76)*.5,0,53);
            update(fleet[1],mc.player.getEyePosition().add(0,0,distance),
                    dt>76 && dt<=182 ? .5 : 0,17300*load);
        } else if (t==2300) {
            remove(fleet[1]);
            System.out.println("SOUND_RETURNS "+clock);
        } else if (t==2310 || t==2390 || t==2470) {
            DroneAudio.explosion(mc,t==2310 ? KvnMod.FPV_BLAST : t==2390 ? KvnMod.KVN_BLAST :
                    KvnMod.HORNET_BLAST,p,1,false);
        } else if (t>=2550 && t<2550+DISTANCES.length*60) {
            // Exercise the actual remote path and shared voice with constant
            // RPM. Hold each sample long enough to measure settled loudness.
            int i=(t-2550)/60;
            if (t==2550) beforeRange=starts.getOrDefault("flight_fpv_fly_far",0);
            if ((t-2550)%60==0) System.out.println("SOUND_DISTANCE "+clock+" "+DISTANCES[i]);
            if (t%FlightNoise.INTERVAL==0) DroneAudio.receive(new FlightNoise.Engine(-102,FlightNoise.Source.SWIFT,
                    mc.player.getEyePosition().add(0,1,DISTANCES[i]),14800));
        } else if (t==2880) {
            if (starts.getOrDefault("flight_fpv_fly_far",0)!=beforeRange+1)
                throw new AssertionError("Distant Swift loop missing or restarted");
            System.out.println("SOUND_BENCH_OK "+clock);
            mc.stop();
        }
    }
}
