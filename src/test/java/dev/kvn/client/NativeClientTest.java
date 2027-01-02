package dev.kvn.client;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.minecraft.util.RandomSource;
import net.minecraft.client.ParticleStatus;
import net.minecraft.world.phys.Vec3;
import dev.kvn.SkyBurst.Kind;
import dev.kvn.SkyBurst;
import dev.kvn.SkyBallistics;
import dev.kvn.MavicCamera;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.nio.FloatBuffer;
import java.util.Properties;
import java.util.zip.GZIPInputStream;

/** JNI checks use the shipped library and mesh without starting a game or an OpenGL context. */
public final class NativeClientTest {
    public static void main(String[] args) throws IOException {
        camera();
        wingCamera();
        directMarking();
        dartsControls();
        wingIcons();
        swiftHorizon();
        pilotSettings();
        tracks();
        meshAndSling();
        fiber();
        controlsAndRadar();
        soundAndTerrain();
        flightAudio();
        blastShock();
        shellAudio();
        blastSmoke();
        dustAndPowder();
        movingMuzzle();
        fires();
        smokeOrder();
        heatArea();
    }

    private static void wingIcons() throws IOException {
        var sprites = new java.util.HashSet<Integer>();
        for (var name : new String[]{"geran_2_black", "geran_2_white", "geran_4", "geran_4_launcher",
                "darts_black", "darts_white", "darts_twin_black", "darts_twin_white", "molniya_1_lite"}) {
            var path = "/assets/kvn/textures/item/" + name + ".png";
            try (var stream = NativeClientTest.class.getResourceAsStream(path)) {
                assert stream != null : path;
                var icon = javax.imageio.ImageIO.read(stream);
                assert icon.getWidth() == 16 && icon.getHeight() == 16 : path;
                var pixels = icon.getRGB(0, 0, 16, 16, null, 0, 16);
                assert Arrays.stream(pixels).anyMatch(p -> (p >>> 24) == 0) : path;
                assert Arrays.stream(pixels).anyMatch(p -> (p >>> 24) == 255) : path;
                assert sprites.add(Arrays.hashCode(pixels)) : "Duplicate artwork " + path;
            }
        }
    }

    private static void blastShock() {
        assert BlastShock.proximity(0)==1 && BlastShock.proximity(4)==1;
        assert BlastShock.proximity(14)==.5f && BlastShock.proximity(24)==0;
        for (int i=0;i<300;i++)
            assert BlastShock.proximity(i/10.)>=BlastShock.proximity((i+1)/10.);
        var shock=new BlastShock();
        shock.hit(15.001,false);
        assert shock.worldGain()==1 && shock.darkness(0)==0 && shock.ringing()==0;
        shock.hit(15,false);
        assert shock.worldGain()<.5f && shock.darkness(0)>.5f && shock.ringing()>0;
        shock.clear();
        shock.hit(1,true);
        assert shock.worldGain()>.5f && shock.darkness(0)<.45f;
        shock.hit(1,false);
        assert shock.worldGain()<.13f && shock.darkness(0)>.8f;
        for (int i=0;i<68;i++) {
            float gain=shock.worldGain(), light=shock.darkness(0);
            if (i==4) shock.hit(15,false);
            assert shock.darkness(.5f)<=light;
            shock.tick();
            assert shock.worldGain()>=gain && shock.darkness(0)<=light;
            if (i==27) assert shock.darkness(0)==0 && shock.worldGain()<1;
        }
        assert shock.worldGain()==1 && shock.ringing()==0;
        shock.hit(1,false);
        shock.clear();
        assert shock.worldGain()==1 && shock.darkness(0)==0;
    }

    private static void flightAudio() {
        for (int radius:new int[]{16,18,26,44,48,52,54,64,90,512,SkyBurst.VIEW_RANGE}) {
            float previous=0;
            assert DroneAudio.farMix(5,radius,0)==0;
            for (int range=0;range<=radius;range++) {
                float blend=DroneAudio.farMix(range,radius,0);
                assert blend>=previous && blend<=1;
                assert DroneAudio.farMix(range,radius,1)>=blend;
                previous=blend;
            }
            assert previous==1;
        }
        assert DroneAudio.delay(4)==0 && DroneAudio.delay(86)==5;
        assert DroneAudio.delay(205)==12 && DroneAudio.farMix(205,SkyBurst.VIEW_RANGE,0)==1;
        assert DroneAudio.doppler(-1)>1 && DroneAudio.doppler(1)<1;
        assert DroneAudio.doppler(-7)>1 && DroneAudio.doppler(7)<1;
        assert DroneAudio.jetMix(5,0)==0 && DroneAudio.jetMix(200,0)==1 && DroneAudio.jetMix(540,0)==2;
        for (int radius:new int[]{4400,5500}) {
            float previous=1;
            for (int i=0;i<=radius;i++) {
                float gain=FlightMix.geranGain(i,radius);
                assert gain<=previous && previous-gain<.014f;
                previous=gain;
            }
            assert previous==0 && FlightMix.geranGain(radius*10/11,radius)>.08;
        }
        // Uneven revs and gusts stay gentle and never step between ticks.
        for (int id:new int[]{1,77,4096}) for (int tick=1;tick<4000;tick++) {
            assert Math.abs(FlightMix.hunting(tick,id))<=1;
            assert Math.abs(FlightMix.hunting(tick,id)-FlightMix.hunting(tick-1,id))<.15f;
            assert Math.abs(FlightMix.drift(0,tick,id)-1)<=.031f && Math.abs(FlightMix.drift(5000,tick,id)-1)<=.221f;
        }
        assert FlightMix.whistle(0)==1 && FlightMix.whistle(500)>.1 && FlightMix.whistle(650)==0;
        assert FlightMix.whistlePassGain(100)==1 && FlightMix.whistlePassGain(150)>.5f
                && FlightMix.whistlePassGain(260)==0;
        // The prediction must agree with the delayed path that is actually heard.
        for (double speed : new double[]{1.5,4.5,7}) for (int miss : new int[]{5,40,120}) {
            var at=new Vec3(-60*speed,miss,0);
            var flight=new Vec3(speed,0,0);
            double expected=60+(miss-at.length())*20/343;
            assert Math.abs(FlightMix.passArrival(at,flight)-expected)<1e-6;
            assert Math.abs(FlightMix.clearance(at,flight)-miss)<1e-6;
            assert FlightMix.passArrival(new Vec3(60*speed,miss,0),flight)<0;
        }
        for (int clearance : new int[]{8,40,80,112}) {
            var jet=new FlightMix();
            var prop=new FlightMix();
            int jetPasses=0, propPasses=0;
            for (int i=-40; i<=40; i++) {
                double range=Math.hypot(6*i,clearance);
                jet.updateJet(1,6,range);
                prop.update(1,6,range,.31f);
                if (jet.pass) jetPasses++;
                if (prop.pass) propPasses++;
            }
            assert jetPasses==(clearance<96 ? 1 : 0);
            assert propPasses==(clearance<14 ? 1 : 0);
        }
        var path=new Vec3[512];
        for (double speed:new double[]{-6,0,6}) {
            for (int i=0;i<512;i++) path[(32-i)&511]=new Vec3(5000-speed*i,0,0);
            double lag=DroneAudio.travelTime(path,32,Vec3.ZERO);
            assert Math.abs(lag-5000/(343./20+speed))<.00001;
        }
        var offset=new Vec3(3,1,5);
        assert DroneAudio.playerSpace(offset,new Vec3(0,0,1),new Vec3(0,1,0)).equals(new Vec3(-3,1,-5));
        assert DroneAudio.playerSpace(offset,new Vec3(-1,0,0),new Vec3(0,1,0)).equals(new Vec3(-5,1,3));
        var falling=new FlightMix();
        falling.descend(0,2.5f);
        falling.descend(.15,2.5f);
        assert falling.dive==0;
        float shallower=0;
        for (int angle : new int[]{25,45,60,75,90}) {
            var steady=new FlightMix();
            for (int i=0;i<80;i++) {
                float before=steady.dive;
                steady.descend(2.5*Math.sin(Math.toRadians(angle)),2.5f);
                assert steady.dive-before<=.101f : "Roar jumped in";
            }
            assert angle==25 ? steady.dive==0 : steady.dive>shallower+.1f : angle+" "+steady.dive;
            assert angle==90 == steady.dive>.99f : angle+" "+steady.dive;
            shallower=steady.dive;
        }
        for (int i=0;i<60;i++) falling.descend(2.5,2.5f);
        assert falling.dive>.99f;
        for (int i=0;i<60;i++) falling.descend(-1,2.5f);
        assert falling.dive==0;
        float lastBand=0;
        for (int block=0; block<=1536; block++) {
            float band=DroneAudio.jetMix(block,0);
            assert band>=lastBand && band-lastBand<.016f;
            assert DroneAudio.jetMix(block,1)>=band && DroneAudio.jetMix(block,1)<=2;
            lastBand=band;
        }
        // The jet is a leaf: a wide flat root, a belly at a third of the length and a sharp tip.
        assert JetPlume.outline(0)==1 && JetPlume.outline(1)==0;
        float widest=0, belly=0, width=0;
        for (int i=0; i<=200; i++) {
            float half=JetPlume.outline(i/200f);
            if (half>widest) { widest=half; belly=i/200f; }
            if (i>0) assert Math.abs(half-width)<.016f;
            width=half;
        }
        assert widest>1.3f && widest<1.45f && belly>.22f && belly<.34f;
        assert JetPlume.outline(.6f)<1 && JetPlume.outline(.9f)<.3f;
        assert JetPlume.length(1,0,1)==0;
        for (float revs=.35f, last=0; revs<=1; revs+=.05f) {
            float reach=JetPlume.length(revs,1,.2f);
            assert reach>last;
            last=reach;
        }
        assert Math.abs(JetPlume.length(.764f,1,.718f)/(2*JetPlume.NOZZLE)-4.28f)<.05f;
        // Fuel answers the throttle before the shaft does and throws a longer flame.
        assert JetPlume.length(.5f,1,1)>JetPlume.length(.5f,1,.4f);
        assert DroneAudio.doppler(0)==1 && DroneAudio.doppler(-12)==1;
        var generator=RandomSource.create(3124);
        int previous=-1;
        for (int i=0;i<300;i++) {
            long seed=DroneAudio.takeSeed(generator,previous);
            int next=RandomSource.create(seed).nextInt(3);
            assert next!=previous;
            previous=next;
        }
        for (float response:new float[]{.33f,.55f}) {
            var mix=new FlightMix();
            for (int i=0;i<1200;i++) {
                mix.update(.44f,0,5,response);
                assert mix.drive>0 && mix.air==0 && !mix.pass && mix.surge==0;
                assert Math.abs(mix.low*mix.low+mix.mid*mix.mid+mix.high*mix.high-1)<1e-5;
            }
            mix.update(.95f,1.4f,4,response);
            assert mix.surge==1;
            for (int i=0;i<20;i++) mix.update(.95f,1.4f,4,response);
            mix.update(.18f,1,4,response);
            assert mix.surge==-1;
        }
        var pilot=new FlightMix();
        var observer=new FlightMix();
        int passes=0;
        for (int i=0;i<3;i++) {
            for (int x=-36;x<=36;x++) {
                double distance=Math.hypot(x,4);
                observer.update(.7f,1,distance,.33f);
                pilot.update(.7f,1,distance,.33f);
                if (observer.pass) passes++;
                assert pilot.pass==observer.pass && pilot.rate==observer.rate;
                if (x==-5) assert observer.rate>1;
                if (x==5) assert observer.rate<1;
            }
        }
        assert passes==3;
        var fpv=new FlightMix();
        for (int i=0;i<40;i++) fpv.updateFpv(0,0,3);
        for (int i=0;i<50;i++) {
            float before=fpv.drive;
            float pitch=fpv.rotorPitch();
            fpv.updateFpv(1,0,3);
            assert fpv.drive>before && fpv.drive-before<.043f;
            assert fpv.rotorPitch()>pitch && fpv.rotorPitch()/pitch<1.034f;
            if (i==0) assert fpv.drive<.011f;
            if (i==9) assert fpv.drive>.27f && fpv.drive<.32f;
            if (i==27) assert fpv.drive>.91f && fpv.drive<.95f;
        }
        for (int i=0;i<50;i++) {
            float before=fpv.drive;
            fpv.updateFpv(0,0,3);
            assert fpv.drive<before && before-fpv.drive<.049f;
        }
        assert fpv.drive<.001f;
        int limit=dev.kvn.KvnMod.DRONE_AUDIO_RANGE;
        float prior=1;
        for (int i=0;i<=limit*10;i++) {
            float gain=FlightMix.droneGain(i*.1,limit);
            assert gain>=0 && gain<=prior && prior-gain<.002f;
            prior=gain;
        }
        assert FlightMix.droneGain(10,limit)>.8f && FlightMix.droneGain(128,limit)>.5f;
        assert FlightMix.droneGain(256,limit)>.33f && FlightMix.droneGain(512,limit)>.19f;
        assert FlightMix.droneGain(1024,limit)>.11f && prior==0;
        assert DroneAudio.delay(1024)==60 && DroneAudio.delay(2048)==119;
        assert FlightMix.gain(500,768)>.09f && FlightMix.gain(850,1024)>.05f;
        assert FlightMix.blastGain(1024,3072)>.25f && FlightMix.blastGain(2048,3072)>.13f;
        for (int radius:new int[]{384,640,768,1024,2048,3072}) {
            float last=FlightMix.gain(0,radius);
            float blast=FlightMix.blastGain(0,radius);
            assert last==1;
            for (int i=1;i<=radius*10;i++) {
                float gain=FlightMix.gain(i*.1,radius);
                assert gain>=0 && gain<=last && last-gain<.01f;
                last=gain;
                float next=FlightMix.blastGain(i*.1,radius);
                assert next>=0 && next<=blast && blast-next<.01f;
                blast=next;
            }
            assert last==0 && blast==0 && FlightMix.gain(radius+1,radius)==0;
        }
        for (int i=0;i<50;i++) {
            pilot.update(0,1.1f,6,.33f);
            assert !pilot.pass;
        }
        assert pilot.drive<.001f && pilot.air>.5f;
    }

    private static void movingMuzzle() {
        var tip=new Vec3(12,76,-3);
        var bore=new Vec3(0,0.14,-1).normalize();
        var motion=new Vec3(0.81,-0.12,0.15);
        var serverTip=tip.add(2.1,0.24,0.46);
        var velocity=bore.yRot(0.07f).scale(SkyBallistics.SPEED).add(motion);
        for (float start:new float[]{0,0.5f,0.94f}) {
            var launch=new SkyParticles.Launch(tip,bore,motion,start);
            var first=launch.head(serverTip.add(velocity.scale(start)),start,null);
            assert first.distanceTo(tip.add(bore.scale(0.16)))<1e-6;
            double previous=0;
            for (int i=0;i<=100;i++) {
                float time=start+(2-start)*i/100;
                var predicted=serverTip.add(velocity.scale(time));
                var head=launch.head(predicted,time,null);
                double along=head.subtract(tip).dot(bore);
                assert along>previous;
                previous=along;
                if (i==100) assert head.distanceTo(predicted)<1e-6;
            }
            var hit=tip.add(bore.scale(0.09));
            assert launch.head(serverTip,start,hit).equals(hit);
            assert launch.head(serverTip,start,tip).equals(tip);
        }
    }

    // Repeat the two hit tests of heat.fsh over the screen. No pixel that they
    // touch may fall outside the copied rectangle.
    private static void heatArea() {
        var random=new java.util.Random(17);
        int touched=0,partial=0,h=540;
        for (int n=0;n<600;n++) {
            float fov=(float)Math.toRadians(n%5==0 ? 12 : 40+random.nextInt(60));
            var view=new org.joml.Matrix4f().perspective(fov,16/9f,.05f,1500)
                    .rotateX(random.nextFloat()*2-1).rotateY(random.nextFloat()*6);
            var inverse=new org.joml.Matrix4f(view).invert();
            float pixel=2*(float)Math.tan(fov/2)/h;
            double range=n%2==0 ? 260+random.nextInt(700) : 2+random.nextInt(22);
            var ahead=inverse.transformProject(new org.joml.Vector3f(random.nextFloat()*2.4f-1.2f,random.nextFloat()*2.4f-1.2f,.9f)).normalize();
            var at=new Vec3(ahead).scale(range);
            boolean shock=n%2==0;
            var wave=new FireHeat.Wave(at,.5f+random.nextFloat()*25,1);
            var light=new ru.player.firesystem.client.FireLighting.Light(at,1,10);
            float[] area=FireHeat.affected(view,shock ? java.util.List.of() : java.util.List.of(light),Vec3.ZERO,shock ? wave : null,null,pixel);
            if (area!=null && (area[2]-area[0])*(area[3]-area[1])<2) partial++;
            var p=new org.joml.Vector3f();
            for (int i=0;i<160;i++) for (int j=0;j<90;j++) {
                float u=(i+.5f)/80-1,v=(j+.5f)/45-1;
                var ray=new Vec3(inverse.transformProject(p.set(u,v,1)).normalize());
                boolean hit;
                if (shock) {
                    double along=at.dot(ray),outer=wave.radius()+Math.max(.15+.19*wave.radius(),1.65*along*pixel);
                    hit=along+outer>0 && outer*outer>ray.scale(along).subtract(at).lengthSqr();
                } else {
                    var centre=at.add(0,1.15,0);
                    var stretched=ray.multiply(1,.52,1);
                    double t=stretched.dot(centre.multiply(1,.52,1))/stretched.lengthSqr();
                    hit=t>0 && ray.scale(t).subtract(centre).multiply(1,.52,1).lengthSqr()<1.24;
                }
                if (!hit) continue;
                touched++;
                assert area!=null && u>=area[0]-1e-3 && u<=area[2]+1e-3 && v>=area[1]-1e-3 && v<=area[3]+1e-3
                        : "Cut "+(shock ? "wave" : "heat")+" at "+u+" "+v+" "+java.util.Arrays.toString(area);
            }
        }
        assert touched>10000 && partial>200 : touched+" "+partial;
    }

    private static void smokeOrder() {
        var random=new java.util.Random(41);
        var look=new org.joml.Vector3f(.3f,-.2f,-.9f).normalize();
        for (int quads:new int[]{1,2,500,9000,20000}) {
            var source=new com.mojang.blaze3d.vertex.ByteBufferBuilder(1024);
            var out=new com.mojang.blaze3d.vertex.BufferBuilder(source,com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS,
                    com.mojang.blaze3d.vertex.DefaultVertexFormat.PARTICLE);
            for (int i=0;i<quads;i++) {
                // Every seventh puff repeats a position, and some are behind the camera.
                float x=i%7==0 ? 3 : random.nextFloat()*60-30, y=i%7==0 ? 1 : random.nextFloat()*20, z=i%7==0 ? -9 : random.nextFloat()*80-60;
                for (int j=0;j<4;j++) out.addVertex(x+(j&1),y+(j>>1),z).setUv(0,0).setColor(-1).setLight(0);
            }
            try (var mesh=out.buildOrThrow();
                 var vanilla=new com.mojang.blaze3d.vertex.ByteBufferBuilder(64);
                 var ours=new com.mojang.blaze3d.vertex.ByteBufferBuilder(64)) {
                mesh.sortQuads(vanilla,com.mojang.blaze3d.vertex.VertexSorting.byDistance(look::dot));
                try (var result=SmokeOrder.indices(mesh,ours,look,.2f)) {
                    assert result.byteBuffer().equals(mesh.indexBuffer()) : "Different smoke order for "+quads;
                }
                if (quads<9000) continue;
                long a=0,b=0;
                for (int i=0;i<60;i++) {
                    long t=System.nanoTime();
                    mesh.sortQuads(vanilla,com.mojang.blaze3d.vertex.VertexSorting.byDistance(look::dot));
                    long u=System.nanoTime();
                    SmokeOrder.indices(mesh,ours,look,.2f).close();
                    if (i>=30) { a+=u-t; b+=System.nanoTime()-u; }
                }
                System.out.printf(java.util.Locale.ROOT,"Smoke order of %d quads: %.2f ms before, %.2f ms now%n",quads,a/3e7,b/3e7);
            }
            source.close();
        }
        // Fresh smoke never changes. Old and distant puffs go first, in small steps.
        for (float phase=0;phase<6;phase+=.3f) {
            assert SmokeLoad.thin(1,60,0,phase)==0 && SmokeLoad.thin(0,400,1e4,phase)==0;
            assert SmokeLoad.thin(1,260,0,phase)==1;
            assert SmokeLoad.thin(.5f,300,64*64,phase)>=SmokeLoad.thin(.5f,120,10,phase);
            for (float age=60;age<400;age++) assert SmokeLoad.thin(.8f,age+1,400,phase)-SmokeLoad.thin(.8f,age,400,phase)<.12f;
        }
        float level=0;
        for (int i=0;i<100;i++) level=SmokeLoad.step(level,3);
        assert level==1 && SmokeLoad.step(level,.8f)==1;
        for (int i=0;i<101;i++) level=SmokeLoad.step(level,.2f);
        assert level==0;
    }

    private static void fires() throws IOException {
        assert SwiftHud.loss(0)==0 && SwiftHud.loss(256)==0 && SwiftHud.loss(257)>0;
        assert SwiftHud.loss(512)<.1f && SwiftHud.loss(1200)>.2f && SwiftHud.loss(1200)<.35f;
        assert SwiftHud.loss(2900)>.9f && SwiftHud.loss(3000)==.99f;
        for (int i=1;i<=3100;i++) {
            float loss=SwiftHud.loss(i);
            assert loss>=SwiftHud.loss(i-1) && loss<=.99f && loss-SwiftHud.loss(i-1)<.003f;
        }
        var order = new FireOrder();
        for (int size : new int[]{3000, 33, 1, 5000}) {
            order.begin();
            var candidates = new java.util.ArrayList<Object>();
            for (int i=size; i>0; i--) {
                order.record((double)i*i);
                candidates.add(i);
            }
            order.nearest(candidates, (a,b) -> Integer.compare((int)a,(int)b), 120);
            assert candidates.size() == Math.min(size,120);
            for (int i=0; i<candidates.size(); i++) assert (int)candidates.get(i)==i+1;
        }
        assert FireDetail.fade(0, 0) == 0;
        for (int i=0;i<=8192;i++) {
            double x=i/1024.;
            assert Math.abs(FireDetail.attenuation(x)-Math.exp(-x))<.000008;
        }
        assert FireDetail.flashFade(0,8)==1 && FireDetail.flashFade(1,8)==1;
        assert FireDetail.impactFade(0,26)==1 && FireDetail.impactFade(26,26)==0;
        assert FireDetail.impactFade(4,26)>.2f && FireDetail.impactFade(12,26)<.1f;
        assert FireDetail.waveScale(.38f,.03f)==.38f;
        assert FireDetail.waveScale(1.62f,.12f)==1.62f;
        assert FireDetail.waveRadius(4,FireDetail.waveScale(1.62f,2.7f))/2.7f>7;
        assert FireDetail.waveRadius(3,FireDetail.waveScale(.38f,2.7f))/2.7f>2;
        for (float s:new float[]{.38f,.43f,SkyParticles.MISSILE_SCALE,SkyParticles.AIRFRAME_BLAST_SCALE}) {
            assert FireDetail.waveRadius(0,s)==0 && FireDetail.waveGain(0,s)==0;
            float speed=Float.MAX_VALUE;
            for (int n=1;n<=4*FireDetail.waveTicks(s);n++) {
                float t=n*.25f;
                float step=FireDetail.waveRadius(t,s)-FireDetail.waveRadius(t-.25f,s);
                assert step>0 && step<speed;
                speed=step;
                float gain=FireDetail.waveGain(t,s);
                assert gain>=0 && gain<=1;
                if (t>2) assert gain<=FireDetail.waveGain(t-.25f,s);
            }
            assert FireDetail.waveGain(FireDetail.waveTicks(s),s)==0;
        }
        for (int i=1;i<=104;i++) assert FireDetail.impactFade(i*.25f,26)<=FireDetail.impactFade((i-1)*.25f,26);
        assert FireDetail.flashFade(-1,8)==0 && FireDetail.flashFade(4,8)>.25f;
        assert FireDetail.flashFade(8,8)==0 && FireDetail.flashFade(9,8)==0;
        for (int i=1;i<=32;i++) assert FireDetail.flashFade(i*.25f,8)<=FireDetail.flashFade((i-1)*.25f,8);
        for (int range : new int[]{8, 24, 32, 64, 144}) {
            assert FireDetail.fade(0, range) == 1;
            float last = 1;
            for (int d = 0; d <= range + 1; d++) {
                float fade = FireDetail.fade(d*d, range);
                assert fade >= 0 && fade <= last;
                assert (fade > 0) == (d < range);
                last = fade;
            }
        }
        assert FireDetail.layers(0,7)==8 && FireDetail.layers(0,0)==1;
        assert FireDetail.layers(16*16,7)==4 && FireDetail.layers(32*32,7)==2;
        assert FireDetail.layers(48*48,7)==1;
        assert FireDetail.soundGain(0)==0 && FireDetail.soundGain(1)<FireDetail.soundGain(8);
        assert FireDetail.soundGain(3000)<1;
        try(var stream=NativeClientTest.class.getResourceAsStream("/assets/kvn/textures/particle/burn/volume.png")) {
            var volume=javax.imageio.ImageIO.read(stream);
            assert volume.getWidth()==576 && volume.getHeight()==576;
            for(int y=0;y<576;y+=24) for(int x=0;x<576;x+=192) {
                int layers=0;
                for(int k=0;k<8;k++) {
                    int sum=0;
                    for(int i=0;i<576;i++) sum+=volume.getRGB(x+k*24+i%24,y+i/24)>>>24;
                    if(sum>500) layers++;
                }
                assert layers>=4 : "Flat fire volume";
            }
        }
        assert FireDetail.flameHeight(4, 1) == 2.75f;
        assert FireDetail.flameHeight(1, 0.2f) < FireDetail.flameHeight(1, 1);
        assert FireDetail.keepShadowGrid(-8, 0, 8);
        assert !FireDetail.keepShadowGrid(0, 16, 0);
        assert FireDetail.smokeLife(500, 0) == 240;
        assert FireDetail.smokeLife(500, 48*48) == 180;
        assert FireDetail.smokeLife(500, 80*80) == 120;
        assert FireDetail.smokeLife(95, 80*80) == 95;
        int ambient = 0xb00020;
        assert FireDetail.smokeLight(ambient,1,0,0) == 0xb000e0;
        assert FireDetail.smokeLight(ambient,1,45,0) == ambient;
        assert FireDetail.smokeLight(ambient,1,0,6) == ambient;
        assert FireDetail.smokeLight(ambient,0,0,0) == ambient;
        assert FireDetail.smokeLight(0xf000f0,1,0,0) == 0xf000f0;
        try (var stream = NativeClientTest.class.getResourceAsStream("/assets/kvn/textures/particle/burn/front.png")) {
            assert stream != null;
            var atlas = javax.imageio.ImageIO.read(stream);
            assert atlas.getWidth() == 256 && atlas.getHeight() == 256;
            var hashes = new java.util.HashSet<Integer>();
            for (int frame=0; frame<64; frame++) {
                int white=0, orange=0, clear=0, hash=0;
                for (int x=0;x<32;x++) for (int y=0;y<32;y++) {
                    int pixel = atlas.getRGB((frame%8)*32+x,(frame/8)*32+y);
                    hash = hash*31 + pixel;
                    if (pixel==0) clear++;
                    else if ((pixel&255)>=175 && y>=16) white++;
                    else if ((pixel>>16&255)>200 && (pixel>>8&255)<180) orange++;
                }
                assert hashes.add(hash) : "Repeated frame "+frame;
                assert white>5 && orange>15 && clear>240 : "Flame palette "+frame+" "+white+" "+orange+" "+clear;
            }
        }
        assert FireDetail.budget(ParticleStatus.ALL, 240) == 240;
        assert FireDetail.budget(ParticleStatus.DECREASED, 240) == 120;
        assert FireDetail.budget(ParticleStatus.MINIMAL, 240) == 60;

        for (String tile : new String[]{"log_%da", "log_%db", "log_top_%d", "planks_%da", "planks_%db"}) {
            int previous = Integer.MAX_VALUE;
            for (int stage = 0; stage < 3; stage++) {
                String path = "/assets/firesystem/textures/block/charred_" + tile.formatted(stage) + ".png";
                try (var stream = NativeClientTest.class.getResourceAsStream(path)) {
                    assert stream != null : path;
                    var png = javax.imageio.ImageIO.read(stream);
                    assert png.getWidth() == 16 && png.getHeight() == 16 : path;
                    int amount = 0;
                    int ash = 0, charred = 0;
                    for (int i = 0; i < 256; i++) {
                        int rgb = png.getRGB(i & 15, i >> 4);
                        assert rgb >>> 24 == 255;
                        amount += (rgb >>> 8) & 255;
                        if ((rgb & 255) >= 100) ash++;
                        if ((rgb >>> 16 & 255) < 30) charred++;
                    }
                    if (stage == 2) {
                        assert ash > 0 && ash < 40 : path;
                        assert charred == 0 : "deep recess in " + path;
                    }
                    assert amount < previous && amount > 32 * 256 : path;
                    previous = amount;
                }
            }
        }
    }

    private static void dustAndPowder() {
        int kept=0;
        for (int count=1;count<=512;count++) {
            if (HornetDebris.keepFragment(count-1)) kept++;
            assert kept==Math.round(count/3f);
        }
        assert PlumeDeck.COUNT==48;
        var rng=RandomSource.create(7734);
        for (var deck : java.util.List.of(PlumeDeck.SMOKE,PlumeDeck.DUST)) {
            PlumeDeck.Shape priorShape=null;
            for (int run=0;run<100;run++) {
                var seen=new java.util.HashSet<PlumeDeck.Card>();
                for (int draw=0;draw<PlumeDeck.COUNT;draw++) {
                    var card=deck.draw(rng);
                    assert seen.add(card) && !card.shape().equals(priorShape);
                    priorShape=card.shape();
                }
            }
        }
        assert DronePlume.temperature(1)==DronePlume.temperature(2);
        assert DronePlume.temperature(-1)==DronePlume.temperature(0);
        assert DronePlume.temperature(1)>DronePlume.temperature(.66f);
        assert DronePlume.temperature(.66f)>DronePlume.temperature(.1f);
        assert SkyDust.DURATION==20*18;
        assert SkyDust.mergeDust(true,4) && !SkyDust.mergeDust(true,5);
        assert !SkyDust.mergeDust(true,180);
        assert SkyDust.tint(Kind.STONE)>SkyDust.tint(Kind.SOIL);
        assert SkyDust.tint(Kind.SOIL)>SkyDust.tint(Kind.WOOD);
        assert SkyDust.tint(Kind.WOOD)>SkyDust.tint(Kind.METAL);
        assert SkyDust.tint(Kind.AIRBURST)==0 && SkyDust.tint(Kind.SOFT)==0;
        var normal=new Vec3(0,1,0);
        assert SkyDust.sameSurface(new Vec3(1.2,0,0),normal,normal);
        assert !SkyDust.sameSurface(new Vec3(0,1,0),normal,normal);
        assert !SkyDust.sameSurface(Vec3.ZERO,normal,normal.reverse());
        assert SkyDust.detail(1024,ParticleStatus.ALL)==2;
        assert SkyDust.frontCount(1024,1.62f,ParticleStatus.ALL)==24;
        assert SkyDust.frontCount(544,.38f,ParticleStatus.DECREASED)==5;
        assert SkyDust.frontCount(1024,1.62f,ParticleStatus.MINIMAL)==0;
        assert SkyDust.frontCount(1200,1.62f,ParticleStatus.ALL)==0;
        assert SkyDust.detail(1,ParticleStatus.MINIMAL)==2;
        assert SkyDust.detail(1,ParticleStatus.ALL)==8;
        assert SkyDust.density(100)>0.50f;
        int prior=15;
        for (int t=0;t<110;t++) {
            int light=SkyParticles.powderLight(0,t,true)>>4 & 15;
            assert light<=prior && light>=9;
            prior=light;
        }
        assert SkyParticles.powderLight(0,0,false)==SkyParticles.powderLight(0,40,true);
        assert SkyParticles.powderLight(0xf000f0,50,true)==0xf000f0;
        float previous=1;
        for (int remaining=SkyDust.DURATION;remaining>=0;remaining--) {
            float alpha=SkyDust.density(remaining);
            assert alpha<=previous;
            if (remaining>=24) assert alpha>0.1f;
            previous=alpha;
        }
        assert previous==0;
        assert SkyParticles.residualSmoke(2)==0;
        assert SkyParticles.residualSmoke(5)>SkyParticles.residualSmoke(48);
        assert SkyParticles.residualSmoke(48)>0 && SkyParticles.residualSmoke(80)==0;
        assert SkyParticles.powderFade(80/94f)*0.31f>0.1f;
        assert SkyParticles.powderFade(1)==0;
    }

    private static void blastSmoke() {
        assert PantsirSmoke.TRAIL_TICKS==300;
        assert PantsirSmoke.trailOpacity(150,0)==0.5f;
        assert PantsirSmoke.trailOpacity(200,0)==0;
        assert PantsirSmoke.trailOpacity(200,0.5f)==0.5f;
        assert PantsirSmoke.trailOpacity(200,1)==1;
        for (float along : new float[]{0,0.25f,0.5f,0.75f,1}) {
            assert PantsirSmoke.trailOpacity(100,along)==1;
            assert PantsirSmoke.trailOpacity(300,along)==0;
            for (int tick=1;tick<=300;tick++)
                assert PantsirSmoke.trailOpacity(tick,along)<=PantsirSmoke.trailOpacity(tick-1,along);
        }
        var rng=RandomSource.create(35L);
        var look=new Vector3f(0,0,1);
        var right=new Vector3f(1,0,0);
        var up=new Vector3f(0,1,0);
        for (int sample=0;sample<48;sample++) {
            var cloud=new SkyBlast.Cell(Vec3.ZERO,0.78f,false,rng,true);
            assert cloud.life==400;
            cloud.advance(370,1,look,right,up,0);
            assert cloud.opacity>0.1f && cloud.y>0;
            cloud.advance(400,1,look,right,up,0);
            assert cloud.opacity==0;
            var fire=new SkyBlast.Cell(Vec3.ZERO,0.63f,true,rng);
            fire.advance(30,1,look,right,up,0);
            assert fire.opacity>.15f : "Shell cooled too early";
            fire.advance(40,1,look,right,up,0);
            assert fire.opacity==0;
            var smoke=new SkyBlast.Cell(Vec3.ZERO,0.78f,false,rng);
            assert smoke.life>=130 && smoke.life<=150;
            assert FireDetail.debrisFade(3)==0 && FireDetail.debrisFade(10)==1;
            assert FireDetail.sootFade(5,false)==0 && FireDetail.sootFade(25,false)==1;
            smoke.advance(8,1,look,right,up,0);
            assert smoke.opacity==0;
            smoke.advance(20,1,look,right,up,0);
            assert smoke.opacity>.05f && smoke.opacity<.35f;
            float previous=1;
            for (int tick=40;tick<=150;tick++) {
                smoke.advance(tick,1,look,right,up,0);
                assert smoke.opacity<=previous : "Smoke became opaque again";
                if (tick==60) assert smoke.opacity>0.2f && smoke.y>1 && Math.abs(smoke.depth)<smoke.r;
                previous=smoke.opacity;
            }
            assert smoke.opacity==0;
        }
    }

    private static void shellAudio() {
        int[] ranges={0,100,400,1024};
        int[] delays={0,6,23,60};
        float[] expected={1,0.725f,0.358f,0.119f};
        float[] cue=new float[4];
        for (int i=0;i<ranges.length;i++) {
            int d=ranges[i];
            NativeClient.cue(d,false,true,cue);
            assert cue[0]==delays[i];
            float open=SkyAudio.shellGain(d,true,false);
            float ground=SkyAudio.shellGain(d,false,false);
            assert Math.abs(open*(1-d/2048f)-expected[i])<0.002f;
            assert open>ground && SkyAudio.shellGain(d,false,true)<0.30f*ground;
            assert SkyAudio.farMix(d,true)>=SkyAudio.farMix(d,false);
        }
        assert SkyAudio.farMix(0,false)==0 && SkyAudio.farMix(400,false)==1;
        assert SkyAudio.newImpact(new SkyBurst(0x40000000L,Kind.STONE,Vec3.ZERO,Vec3.ZERO));
        assert !SkyAudio.newImpact(new SkyBurst(0x40000002L,Kind.STONE,new Vec3(1,1,1),Vec3.ZERO));
        assert SkyAudio.newImpact(new SkyBurst(0x40000003L,Kind.STONE,new Vec3(5,0,0),Vec3.ZERO));
        assert SkyAudio.newImpact(new SkyBurst(0x40000004L,Kind.STONE,Vec3.ZERO,Vec3.ZERO));
        SkyAudio.clear();
    }

    private static void fiber() {
        double[] points = new double[6 * NativeClient.FIBER_NODES];
        double[] floors = new double[NativeClient.FIBER_NODES];
        points[1] = points[7] = points[10] = points[13] = 2;
        points[6] = points[9] = 0.45;
        points[12] = 0.9;
        points[18] = 142;
        NativeClient.fiber(points, floors, 3, 0.5);
        assert points[1] == 2 && points[13] == 2 && points[7] < 2;
        assert points[10] == 2 && points[12] == 0.9;
        assert points[18]==142;
        try {
            NativeClient.fiber(points, new double[1], 3, 0.5);
            throw new AssertionError("short floor array accepted");
        } catch (IllegalArgumentException expected) { }
    }

    private static void soundAndTerrain() {
        float[] engine = new float[13];
        int mode = NativeClient.engine(engine, false, true, false, 0, 0, 0);
        assert mode == 0;
        mode = NativeClient.engine(engine, true, true, false, 1, 0.4, -0.4);
        assert mode == 2;
        for (int i = 0; i < 50; i++) NativeClient.engine(engine, true, true, false, 1, 0.4, -0.4);
        assert engine[7] > 0 && engine[9] > 0 && engine[11] > 0;
        float[] cue = new float[4];
        NativeClient.cue(17.15, false, false, cue);
        assert Arrays.equals(cue, new float[]{1, 0, 0.86f, 0.66f});
        for (boolean shot : new boolean[]{true, false}) {
            NativeClient.cue(600, shot, false, cue);
            assert cue[0] == 35 && cue[1] == 1 && cue[2] > 0.7f && cue[3] == 0;
            NativeClient.cue(shot ? 768 : 1152, shot, false, cue);
            assert Arrays.equals(cue, new float[4]);
        }
        NativeClient.cue(1024, false, true, cue);
        assert cue[0] == 60 && cue[1] == 1 && cue[2] > 0 && cue[3] == 0;
        int size = NativeClient.MAP_WIDTH;
        int[] row = new int[3 * size];
        row[size] = 35;
        row[2 * size + 1] = -1;
        NativeClient.shade(row, 0, 0, 0.5, 192);
        assert row[0] == 35 && row[2 * size] == 0xff0d0c0a && row[2 * size + 1] == 0xff211912;
    }

    private static void camera() {
        float[] lens = new float[4];
        float rad = (float) Math.PI / 180;
        for (int yaw = -180; yaw <= 180; yaw += 30) {
            for (int pitch = -180; pitch <= 180; pitch += 15) {
                for (int roll = -180; roll <= 180; roll += 30) {
                    var craft = new Quaternionf().rotationYXZ(yaw * rad, pitch * rad, roll * rad);
                    NativeClient.lens(craft.x, craft.y, craft.z, craft.w, 1, lens);
                    // Camera.setRotation in 1.21 looks along -Z. Drone models face +Z.
                    var actual = new Quaternionf().rotationYXZ((float) Math.PI - lens[0] * rad,
                            -lens[1] * rad, -lens[2] * rad);
                    var expected = craft.rotateY((float) Math.PI);
                    assert Math.abs(actual.dot(expected)) > 0.99999f : Arrays.toString(lens);
                    assert Math.abs(lens[3] - 70 * rad) < 1e-5f;
                }
            }
        }
        var frame = new Quaternionf().rotationYXZ(-179 * rad, 12 * rad, -21 * rad);
        var camera = MavicCamera.stabilize(frame, -179, 90);
        var expected = new Quaternionf().rotationYXZ(179 * rad, 90 * rad, 0);
        assert Math.abs(expected.dot(camera)) > .999999f;
        var joint = MavicCamera.joint(frame, camera);
        var left = camera.transformPositiveX(new Vector3f());
        assert left.dot(joint.transformPositiveX(new Vector3f())) > .999999f;
        var bounded = MavicCamera.stabilize(new Quaternionf(), 125, -90);
        assert Math.abs(bounded.dot(new Quaternionf().rotationYXZ(-27 * rad, -35 * rad, 0))) > .999999f;
    }

    private static void swiftHorizon() {
        float rad = (float) Math.PI / 180;
        for (int yaw : new int[]{-160, 0, 70, 179}) {
            for (int pitch : new int[]{-90, -85, -20, 0, 20, 45, 85, 90}) {
                for (int roll : new int[]{-180, -90, -35, 0, 35, 90, 180}) {
                    var body = new Quaternionf().rotationYXZ(yaw * rad, -pitch * rad, roll * rad);
                    var original = new Quaternionf(body);
                    var line = FpvAttitude.horizon(body);
                    assert body.equals(original);
                    assert Math.abs(line.offset() - pitch / 90f) < 1e-5;
                    if (Math.abs(pitch) == 90) {
                        assert line.rotation() == 0;
                    } else {
                        // Screen roll opposes the bank, including past a knife edge.
                        assert Math.abs(Math.IEEEremainder(line.rotation() + roll * rad, 2 * Math.PI)) < 1e-5;
                    }
                }
            }
        }
    }

    private static void pilotSettings() throws IOException {
        var prefs = java.nio.file.Files.createTempFile("kvn-pitch-test-", ".properties");
        try {
            String existing = "# joystick calibration\npitchAxis=-4\nexpo=.55\n";
            java.nio.file.Files.writeString(prefs, existing);
            var client = new PilotSettings(new Properties());
            assert client.pitchSign() == 1;
            client.togglePitch(prefs);
            assert client.pitchSign() == -1;
            var loaded = new Properties();
            loaded.load(new java.io.StringReader(java.nio.file.Files.readString(prefs)));
            var restarted = new PilotSettings(loaded);
            assert restarted.pitchSign() == -1 && restarted.expo == .55f;
            restarted.togglePitch(prefs);
            assert restarted.pitchSign() == 1;
            assert java.nio.file.Files.readString(prefs).equals(existing+"\ninvertPitch=false\n");
        } finally {
            java.nio.file.Files.deleteIfExists(prefs);
        }
        float rad = (float) Math.PI / 180;
        var noseDown = new Quaternionf().rotateX(20 * rad).rotateZ(15 * rad);
        assert Math.abs(FpvAttitude.pitch(noseDown) + 20) < .001;
        assert Math.abs(FpvAttitude.pitch(new Quaternionf().rotateX(-10 * rad)) - 10) < .001;
        assert FpvAttitude.remainingMah(1) == 22_118;
        assert FpvAttitude.remainingMah(.5) == 11_059;
        assert FpvAttitude.remainingMah(0) == 0;
        assert FpvAttitude.remainingMah(-.1) == 0 && FpvAttitude.remainingMah(1.1) == 22_118;
        var config = new Properties();
        config.setProperty("kvnFov", "NaN");
        config.setProperty("swiftTilt", "-15");
        config.setProperty("ratePitch", "Infinity");
        config.setProperty("expo", "1.1");
        var settings = new PilotSettings(config);
        assert Math.abs(settings.kvnFov - Math.toRadians(75)) < 1e-6;
        assert Math.abs(settings.swiftTilt - Math.toRadians(-15)) < 1e-6;
        assert settings.ratePitch == 1 && settings.expo == .25f;
        var sample = FloatBuffer.wrap(new float[]{.2f, -1, .7f, -.3f});
        var channels = new float[4];
        assert settings.read(sample, channels);
        assert Arrays.equals(channels, new float[]{1, .2f, .3f, .7f});
        config.setProperty("gamepad", "false");
        config.setProperty("throttleAxis", "3");
        config.setProperty("rollAxis", "-2");
        settings = new PilotSettings(config);
        assert settings.read(sample, channels);
        assert Arrays.equals(channels, new float[]{.7f, .2f, .3f, 1});
        assert !settings.read(sample.limit(2), channels);
        assert !settings.read(sample.limit(4).put(0, Float.NaN), channels);
    }

    private static void tracks() throws IOException {
        try (var stream = NativeClientTest.class.getResourceAsStream("/assets/kvn/models/skyranger_35.mesh.gz");
             var input = new DataInputStream(new GZIPInputStream(stream))) {
            var path = new float[input.readInt() * 2];
            for (int i = 0; i < path.length; i++) path[i] = input.readFloat();
            var frame = new float[3 + NativeClient.SHOES * 3];
            NativeClient.belt(path, 0, 0, 0, 0, frame);
            assert frame[3] == path[0] && frame[4] == path[1];
            NativeClient.belt(path, 0, 0x050403020100ffL, 0.7f, -84000.75, frame);
            for (float value : frame) assert Float.isFinite(value);
        }
    }

    private static void meshAndSling() {
        float[] quad = new float[20];
        quad[5] = quad[11] = 1;
        assert Arrays.equals(NativeClient.normals(quad), new float[]{0, 0, 1});
        assert NativeClient.normals(new float[0]).length == 0;
        float[] rest = new float[42], points = new float[84];
        for (int i = 0; i < rest.length; i += 3) {
            rest[i] = i / 90f;
            rest[i + 1] = -0.1f;
        }
        System.arraycopy(rest, 0, points, 0, rest.length);
        System.arraycopy(rest, 0, points, rest.length, rest.length);
        NativeClient.sling(points, rest, 0, -0.01f, 0, 0, 0, 0, 1);
        assert points[1] == rest[1] && points[40] == rest[40];
        assert points[4] < rest[4];
    }

    private static void dartsControls() {
        var one = new WingControls(true);
        var many = new WingControls(true);
        assert one.manualFpv() && !one.cursor();
        one.move(16, -6, 1);
        for (int frame = 0; frame < 8; frame++) many.move(2, -.75f, 1);
        for (int tick = 0; tick < 36; tick++) {
            one.sampleFpv(true, 0, 0, false);
            many.sampleFpv(true, 0, 0, false);
            assert one.bank() == many.bank() && one.elevator() == many.elevator();
            if (tick == 0) assert one.bank() > 0 && one.bank() < .25f && one.elevator() < 0;
        }
        assert one.bank() < .002f && Math.abs(one.elevator() + 6f/58) < .001f;
        for (int tick = 0; tick < 16; tick++) one.sampleFpv(true, 0, 0, tick == 0);
        assert one.elevator() == 0 && one.bank() == 0;
        one.move(72, 74, 1);
        one.sampleFpv(false, 0, 0, false);
        one.sampleFpv(true, 0, 0, false);
        assert one.elevator() == 0 && one.bank() == 0 : "stored mouse input on rail";
        one.sampleFpv(true, -1, 1, false);
        assert one.elevator() < 0 && one.bank() > 0;
        one.toggleLook();
        assert one.cursor() && !one.manualFpv();
        one.toggleLook();
        assert one.manualFpv() && one.elevator() == 0 && one.bank() == 0;
    }

    private static void directMarking() {
        // The M3T draws a box straight from manual flight. The Geran-2 still needs X.
        assert !new WingControls(false,true).canSelect();
        var jet = new WingControls(false,true,true);
        var look = new float[4];
        assert jet.canSelect() && !jet.cursor() && jet.mode()==WingControls.Mode.SEARCH;
        jet.mouse(look,0,6,1);
        assert jet.elevator()==.25f;
        jet.beginBox(0,0);
        jet.mouse(look,29,7,1);
        assert jet.cursor() && Math.abs(look[2]-.5f)<.0001f && Math.abs(look[3]-.2f)<.0001f;
        assert jet.elevator()==.25f && !jet.holdHeading() : "box steered the aircraft";
        jet.cancelBox();
        assert !jet.cursor() && jet.mode()==WingControls.Mode.SEARCH;
        jet.mouse(look,0,0,1);
        assert look[2]==0 && look[3]==0 : "next box does not start at the reticle";
        jet.clearMark(false);
        assert !jet.holdHeading() && !jet.freeLook() : "X opened the look mode";
        jet.clearMark(true);
        assert jet.holdHeading() && !jet.holdHeading() && !jet.cursor();
    }

    private static void wingCamera() {
        var wing = new WingControls();
        wing.move(9, -6, 1);
        assert wing.bank() == .5f && wing.elevator() == -.25f;
        var view = new Quaternionf().rotationZ(.45f);
        var lens = new net.minecraft.world.phys.Vec3(1024, 20, 256);
        var camera = new WingCamera();
        camera.mount(view,lens,null,WingControls.Mode.SEARCH,false,1,0);
        assert view.equals(new Quaternionf().rotationZ(.45f), 1e-6f);
        wing.observe(true);
        wing.move(120, 0, 1);
        assert wing.bank() == 0 && wing.elevator() == 0;
        float mag = 1;
        for (int frame=1;frame<=210;frame++) {
            var before = new Quaternionf(view);
            var point = lens.add(frame<=90?-10:10,0,0);
            mag = camera.mount(view.identity(),lens,point,WingControls.Mode.LOCKED,false,10,frame/60.);
            assert view.transformPositiveZ(new Vector3f()).z >= -.00001f : "crossed the rear arc";
            assert Math.abs(before.dot(view)) >= Math.cos(Math.toRadians(2.02)/2);
            if (frame==1) assert mag>1 && mag<3;
            if (frame==90) assert view.transformPositiveZ(new Vector3f()).distance(-1,0,0)<.0001f;
            var again = new Quaternionf();
            assert camera.mount(again,lens,point,WingControls.Mode.LOCKED,false,10,frame/60.) == mag;
            assert view.equals(again,1e-6f);
        }
        assert mag==10 && view.transformPositiveZ(new Vector3f()).distance(1,0,0)<.0001f;
        var pan = new WingCamera();
        pan.mount(view.identity(),lens,null,WingControls.Mode.SEARCH,false,1,0);
        pan.pan(400,0,1);
        for (int i=1;i<=120;i++)
            pan.mount(view.identity(),lens,null,WingControls.Mode.ACQUIRE,false,1,i/60.);
        assert view.transformPositiveZ(new Vector3f()).distance(-1,0,0)<.0001f;
        pan.beginLook();
        pan.pan(120,0,1);
        pan.mount(view.identity(),lens,null,WingControls.Mode.ACQUIRE,false,1,2.01);
        assert view.transformPositiveZ(new Vector3f()).distance(-1,0,0)<.0001f;
        pan.pan(-180,0,2);
        for (int i=121;i<=240;i++)
            pan.mount(view.identity(),lens,null,WingControls.Mode.ACQUIRE,false,2,i/60.);
        assert view.transformPositiveZ(new Vector3f()).distance(-.707107f,0,.707107f)<.0001f;
        pan.pan(-400,0,1);
        for (int i=241;i<=360;i++)
            pan.mount(view.identity(),lens,null,WingControls.Mode.ACQUIRE,false,1,i/60.);
        assert view.transformPositiveZ(new Vector3f()).distance(1,0,0)<.0001f;
        for (int sign : new int[]{-1,1}) {
            var tracked = new WingCamera();
            tracked.mount(view.identity(),lens,null,WingControls.Mode.ACQUIRE,false,1,0);
            for (int frame=1;frame<=180;frame++) {
                var behind = lens.add(frame<=90 ? sign : -sign,0,-100);
                tracked.mount(view.identity(),lens,behind,WingControls.Mode.LOCKED,false,1,frame/60.);
                var facing = view.transformPositiveZ(new Vector3f());
                assert facing.z >= -.00001f && sign*facing.x > 0 : "rear wrap at frame "+frame;
            }
            assert tracked.atStop();
            var controls = new WingControls();
            controls.toggleLook();
            var pointer = new float[4];
            controls.mouse(pointer,sign*29,7,1);
            assert pointer[2]==sign*.5f && Math.abs(pointer[3]-.2f)<.0001f;
            assert controls.bank()==0 && controls.elevator()==0;
            controls.mouse(pointer,sign*400,0,1);
            controls.toggleLook();
            assert controls.freeLook() && controls.holdHeading() && controls.bank()==0;
            controls.mouse(pointer,-sign,-7,1);
            assert Math.abs(pointer[2])<.96f && Math.abs(pointer[3])<.0001f;
            controls.mouse(pointer,-sign*115,0,1);
            controls.toggleLook();
            assert controls.mode()==WingControls.Mode.SEARCH;
        }
        var projection = new org.joml.Matrix4f().perspective(1.2f,960f/590f,.04f,1184);
        var screen = projection.transformProject(new Vector3f(60,25,-512));
        assert Math.abs(WingDepth.unproject(projection,(screen.z+1)/2,screen.x,-screen.y)
                -new Vector3f(60,25,-512).length()) < 1;
        assert WingDepth.unproject(projection,1,0,0)==0;
        var farLens = new org.joml.Matrix4f().perspective(1.2f,960f/590f,.04f,dev.kvn.Hornet.RANGE*1.07f);
        for (int range : new int[]{300,1200,2400,5000,9000}) {
            var pixel = farLens.transformProject(new Vector3f(range*.1f,-range*.2f,-range));
            double expected = new Vector3f(range*.1f,-range*.2f,-range).length();
            double error = Math.abs(WingDepth.unproject(farLens,(pixel.z+1)/2,pixel.x,-pixel.y)-expected);
            // Within the slack used to settle the mark once the chunks arrive.
            assert error < 32+expected*expected/400_000 : range+" "+error;
        }
        assert WingDepth.unproject(farLens,Math.nextDown(1f),0,0)==0 : "Clamped sky marked";
        for (int fps : new int[]{30,60,144}) {
            var check = new WingCamera();
            check.mount(view.identity(),lens,null,WingControls.Mode.SEARCH,false,1,0);
            for (int i=1;i<=fps/6;i++) {
                check.mount(view.identity(),lens,lens.add(1,0,10),WingControls.Mode.LOCKED,false,1,i/(double)fps);
            }
            double wanted = Math.atan(.1)*(1-Math.exp(-1/(6*.072)));
            assert Math.abs(view.transformPositiveZ(new Vector3f()).x-Math.sin(wanted))<.0001;
        }
        float[] normal = new float[4], zoom = new float[4];
        NativeClient.lens(0, 0, 0, 1, 1, normal);
        NativeClient.lens(0, 0, 0, 1, 10, zoom);
        assert Math.abs(Math.tan(normal[3] / 2) / Math.tan(zoom[3] / 2) - 10) < .0001;
        wing.observe(false);
        wing.move(-9, 6, 1);
        assert wing.bank() < 0 && wing.elevator() > 0;
        for (int i = 0; i < 40; i++) wing.tick();
        assert wing.bank() == 0 && wing.elevator() == 0;
    }

    private static void controlsAndRadar() {
        float[] look = new float[4];
        NativeClient.routeLook(look, -16, 8, 4, false);
        NativeClient.routeLook(look, 29, -70, 4, true);
        assert Arrays.equals(look, new float[]{-2, -4, 0.5f, -0.95f});
        // Simulate one second of mouse travel split into uneven display frames.
        // The game consumes and clears accumulated deltas only on 20 Hz ticks.
        for (int frames : new int[]{30, 60, 120, 144, 240}) {
            Arrays.fill(look, 0);
            int lastTick = 0;
            float pitch = 0, roll = 0;
            for (int i = 1; i <= frames; i++) {
                NativeClient.routeLook(look, 12f / frames, -7f / frames, 2, false);
                int tick = i * 20 / frames;
                if (tick != lastTick) {
                    pitch += look[0];
                    roll += look[1];
                    look[0] = look[1] = 0;
                    lastTick = tick;
                }
            }
            assert Math.abs(pitch - 3.5f) < 1e-5f && Math.abs(roll - 6) < 1e-5f;
        }
        double[] contacts = {0, 0, 1, 0, 0, 0, 0, 2, 1, 3, 0, -4, 0, 1, 0, 1, 3, 0};
        int visible = NativeClient.radar(contacts, 0, 0, 0, 1, 5, true);
        assert visible == 1;
        assert contacts[1] == 37 && contacts[2] == 5 && contacts[4] == 20 && contacts[8] == 1;
    }
}
