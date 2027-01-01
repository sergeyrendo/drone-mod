package dev.kvn;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.util.HashSet;

/** Optional isolated visual smoke test. Only included on the development classpath. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class PantsirClientCheck {
    private static final boolean ENABLED=Boolean.getBoolean("kvn.pantsir.benchmark");
    private static final boolean CREW=Boolean.getBoolean("kvn.crew.check");
    private static final boolean VOXY=Boolean.getBoolean("kvn.voxy.benchmark");
    private static final boolean ROOF=Boolean.getBoolean("kvn.roof.check");
    private static Drone remoteDrone;
    private static SkyRanger remoteSky;
    private static int flightFrames;
    private static int plumeFrame;
    private static volatile boolean ready,done;
    private static volatile String capture;
    private static volatile int tick;
    private static int plumeAge;
    private static volatile int beltAge;
    private static long deadline;
    private static Pantsir truck;

    // The bench runs muted. Resolve the actual sound events after resource
    // reload and use the same decoder as the game for every variant.
    private static void checkSounds(Minecraft mc,SoundEvent event,String prefix,int count,int range) {
        var paths=new HashSet<String>();
        for (int i=0;i<count;i++) paths.add("kvn:pantsir/"+prefix+(i==0 && prefix.equals("shell_far") ? "" : i));
        decode(mc,event,paths,range);
    }

    private static void checkFlight(Minecraft mc,KvnMod.FlightSound pair,String name,int count) {
        for (boolean far:new boolean[]{false,true}) {
            var paths=new HashSet<String>();
            for (int i=1;i<=count;i++) paths.add("kvn:flight/"+name+(i==1 ? "" : i)+(far ? "_far" : ""));
            decode(mc,(far ? pair.far() : pair.near()).get(),paths,pair.radius());
        }
    }

    private static void decode(Minecraft mc,SoundEvent event,HashSet<String> remaining,int range) {
        int count=remaining.size();
        var bank=mc.getSoundManager().getSoundEvent(event.getLocation());
        if (bank==null || bank.getWeight()!=count)
            throw new AssertionError("Expected "+count+" sounds for "+event.getLocation());
        var random=RandomSource.create(4827);
        for (int i=0;i<512 && !remaining.isEmpty();i++) {
            var sample=bank.getSound(random);
            if (!remaining.remove(sample.getLocation().toString())) continue;
            try (var input=mc.getResourceManager().open(sample.getPath());
                 var stream=new JOrbisAudioStream(input)) {
                if (sample.getAttenuationDistance()!=range || stream.getFormat().getChannels()!=1
                        || stream.getFormat().getSampleRate()!=48000 || !stream.readAll().hasRemaining())
                    throw new AssertionError("Invalid sound sample "+sample.getPath());
            } catch (IOException e) {
                throw new AssertionError("Cannot decode "+sample.getPath(),e);
            }
        }
        if (!remaining.isEmpty()) throw new AssertionError("Missing sounds "+remaining);
        com.mojang.logging.LogUtils.getLogger().info("Pantsir check decoded {} variants of {}",count,event.getLocation());
    }

    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if (!ENABLED) return;
        var mc=Minecraft.getInstance();
        if (deadline==0) deadline=System.nanoTime()+180_000_000_000L;
        if (done || System.nanoTime()>deadline) {
            mc.stop();
            return;
        }
        if (mc.player==null || mc.level==null || mc.screen!=null || mc.getOverlay()!=null) return;
        if (!ready) {
            checkSounds(mc,KvnMod.PANTSIR_GUN.get(),"live/near",12,768);
            checkSounds(mc,KvnMod.PANTSIR_GUN_FAR.get(),"live/far",6,768);
            checkSounds(mc,KvnMod.PANTSIR_SHELL.get(),"shell",3,2048);
            checkSounds(mc,KvnMod.PANTSIR_SHELL_FAR.get(),"shell_far",3,2048);
            checkSounds(mc,KvnMod.PANTSIR_CASE.get(),"case",4,16);
            for (var profile:FlightNoise.Blast.values()) {
                var pair=profile.sound();
                String name=pair.near().get().getLocation().getPath().substring("flight_".length());
                checkFlight(mc,pair,name,3);
            }
            for (var layer:java.util.List.of(KvnMod.BLAST_SOIL,KvnMod.BLAST_STONE,KvnMod.BLAST_METAL,KvnMod.BLAST_ECHO)) {
                String name="kvn:flight/"+layer.get().getLocation().getPath().substring("flight_".length());
                decode(mc,layer.get(),new HashSet<>(java.util.List.of(name,name+"2",name+"3")),
                        layer==KvnMod.BLAST_ECHO ? 3072 : 48);
            }
            checkFlight(mc,KvnMod.HORNET_BREAK,"hornet_break",1);
            checkFlight(mc,KvnMod.HORNET_PASS,"hornet_pass",1);
            checkFlight(mc,KvnMod.HORNET_PANEL,"hornet_panel",2);
            checkFlight(mc,KvnMod.HORNET_CHIP,"hornet_chip",3);
            if (CREW) {
                dev.kvn.client.CrewPoseCheck.limbs();
                dev.kvn.client.CrewPoseCheck.belts();
            }
            ready=true;
        }
        if (VOXY) {
            mc.options.hideGui=true;
            if (tick>=181 && tick<=212) {
                for (var key:mc.options.keyMappings) if (key.getName().equals("justzoom.keybinds.keybind.zoom"))
                    key.setDown(Boolean.getBoolean("kvn.wave.check") && tick>=191 && tick<210);
            }
            if (Boolean.getBoolean("kvn.plume.frames")) {
                mc.getEntityRenderDispatcher().setRenderHitBoxes(false);
                // Hold the repeatable wide shots steady in the recording world.
                if (tick>=380 && tick<=449 || tick>=1010 && tick<=1145) {
                    mc.player.setYRot(90);
                    mc.player.yRotO=90;
                    mc.player.setXRot(tick<450 ? 3 : 9);
                    mc.player.xRotO=mc.player.getXRot();
                }
            }
            int fov=ROOF ? 70 : tick>=365 && tick<451 || tick>=548 ? 52 : tick>=212 ? 68 : 30;
            if (mc.options.fov().get()!=fov) mc.options.fov().set(fov);
            boolean third=tick>=212 && tick<312 || tick>=487 && tick<548;
            if (third && mc.options.getCameraType()!=net.minecraft.client.CameraType.THIRD_PERSON_BACK)
                mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            if (!third && !mc.options.getCameraType().isFirstPerson())
                mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            if (capture!=null && capture.startsWith("heat-")) {
                var actor=new net.minecraft.world.entity.monster.Zombie(mc.level);
                actor.setPos(8,90,0);
                actor.xo=6;
                actor.yo=90;
                actor.zo=0;
                for (int i=0;i<=4;i++) {
                    double head=dev.kvn.client.FireHeat.shadow(actor,i*.25f).getFirst().getCenter().x;
                    if (Math.abs(head-(6+i*.5))>1e-5) throw new AssertionError("Shadow jumped at "+i+": "+head);
                }
                var shadows=dev.kvn.client.FireHeat.shadow(mc.player);
                int fires=ru.player.firesystem.client.BlockFireClient.fireLights().size();
                if (fires==0 || shadows==null || shadows.size()!=6) throw new AssertionError(
                        capture+" lights="+fires+" shadows="+shadows);
                com.mojang.logging.LogUtils.getLogger().info("Heat check {} lights, {} player boxes",fires,shadows.size());
            }
            if ("flash-lancet.png".equals(capture))
                dev.kvn.client.BlastFlowCheck.run(mc.level,BlockPos.containing(truck.getX()+544,90,truck.getZ()).offset(0,0,-40));
            if ("house-above.png".equals(capture) || "heat-shadow.png".equals(capture))
                dev.kvn.client.BlastFlowCheck.fire(capture);
            if ("vents-open.png".equals(capture) || "vents-closed.png".equals(capture))
                dev.kvn.client.BlastFlowCheck.vents(mc.level,BlockPos.containing(truck.getX()+544,92,truck.getZ()).offset(0,0,24),
                        "vents-closed.png".equals(capture));
            int frame=tick;
            if (Boolean.getBoolean("kvn.wave.check") && frame!=plumeFrame &&
                    ((frame>=121 && frame<=141) || (frame>=177 && frame<=211))) {
                plumeFrame=frame;
                Screenshot.grab(mc.gameDirectory,"range-"+frame+".png",mc.getMainRenderTarget(),m->{});
            }
            if (Boolean.getBoolean("kvn.plume.frames") && frame!=plumeFrame &&
                    ((frame>=310 && frame<=337) || (frame>=387 && frame<=447) ||
                            (frame>=498 && frame<=547) || (frame>=570 && frame<=627) ||
                            (frame>=842 && frame<=996) || (frame>=1015 && frame<=1145)
                            || (frame>=1170 && frame<=1350))) {
                plumeFrame=frame;
                Screenshot.grab(mc.gameDirectory,"plumes-"+frame+".png",mc.getMainRenderTarget(),m->{});
            }
            if (tick>=65 && tick<110) {
                for (var e:mc.level.entitiesForRendering()) {
                    if (e instanceof PantsirMissile && e.tickCount>2 && !mc.level.getChunkSource().hasChunk(e.chunkPosition().x,e.chunkPosition().z))
                        flightFrames++;
                }
            }
            if (capture!=null && capture.startsWith("voxy-")) {
                for (var source:java.util.List.of(truck,remoteSky,remoteDrone)) {
                    var e=mc.level.getEntity(source.getId());
                    if (!dev.kvn.client.VoxyView.active() || e==null || e.tickCount<5 || mc.level.getChunkSource().hasChunk(e.chunkPosition().x,e.chunkPosition().z))
                        throw new AssertionError("Voxy outside vanilla view "+capture+" active="+dev.kvn.client.VoxyView.active()
                                +" entity="+source.getType()+" client="+e+" ticks="+(e==null ? 0 : e.tickCount));
                }
                com.mojang.logging.LogUtils.getLogger().info("Voxy check {} paired truck, Skyranger, drone; remote missile frames {}",
                        capture,flightFrames);
                if (tick>115 && flightFrames==0) throw new AssertionError("No missile interpolation outside vanilla chunks");
            }
        }
        // Vanilla skips the first-person hand pass when the GUI is hidden.
        mc.options.hideGui=VOXY || tick<20 || tick>=85;
        if (!VOXY && tick>=270 && mc.player.getVehicle() instanceof Pantsir p) {
            if (!mc.options.getCameraType().isFirstPerson())
                mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            mc.player.setYRot(p.heading(1)+(tick==289 ? 0 : tick<342 ? 30 : 0));
            mc.player.setXRot(tick==289 ? 72 : tick<342 ? 41 : 34);
            if (CREW) dev.kvn.client.CrewPoseCheck.levers(p);
            if (CREW && tick<289) {
                mc.player.setYRot(p.heading(1)+(tick<281 ? 0 : -29));
                mc.player.setXRot(tick<281 ? 34 : 58);
            }
        }
        if (CREW && tick>=375 && mc.player.getVehicle() instanceof SkyRanger sky) {
            mc.player.setYRot(sky.heading(1));
            mc.player.setXRot(tick<398 ? 36 : 68);
        }
        if (capture!=null) {
            if (ROOF && ("roof-145.png".equals(capture) || "roof-166.png".equals(capture)))
                checkRoof(mc,capture);
            var held=mc.player.getMainHandItem();
            if (("held-pantsir.png".equals(capture) && !held.is(KvnMod.PANTSIR.get())) ||
                    ("held-skyranger.png".equals(capture) && !held.is(KvnMod.SKYRANGER.get())))
                throw new AssertionError("Unexpected held model "+held+" at "+capture);
            Screenshot.grab(mc.gameDirectory,capture,mc.getMainRenderTarget(),
                    m->com.mojang.logging.LogUtils.getLogger().info("Pantsir check {}",m.getString()));
            capture=null;
        }
    }

    @SubscribeEvent public static void drive(net.neoforged.neoforge.event.tick.EntityTickEvent.Pre event) {
        if (!ENABLED || event.getEntity()!=truck || tick<325 || tick>=358) return;
        if (truck.getFirstPassenger() instanceof net.minecraft.server.level.ServerPlayer player)
            truck.controls(player,new FlightControl.Crew(0,1,1,false,false,false,false,false,0,false,false));
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var server=event.getServer();
        if (!ENABLED || !ready || done || server.isDedicatedServer() || server.getPlayerCount()!=1
                || !server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString().equals("FlightBench")) return;
        var level=server.overworld();
        var player=server.getPlayerList().getPlayers().getFirst();
        if (ROOF) {
            roof(level,player);
            return;
        }
        if (tick==0) {
            player.stopRiding();
            for (var e:level.getAllEntities()) if (e instanceof Pantsir || e instanceof PantsirMissile) e.discard();
            int x=VOXY ? 112 : player.getBlockX()+46, z=VOXY ? 224 : player.getBlockZ();
            level.setDayTime(3000);
            for (int i=-20;i<=20;i++) for (int k=-20;k<=26;k++) {
                level.setBlock(new BlockPos(x+i,84,z+k),Blocks.GRASS_BLOCK.defaultBlockState(),2);
                level.setBlock(new BlockPos(x+i,83,z+k),Blocks.STONE.defaultBlockState(),2);
            }
            for (int i=-3;i<=3;i++) for (int y=85;y<=(VOXY ? 97 : 91);y++) {
                if (VOXY) level.setBlock(new BlockPos(x+i,y,z+19),Blocks.AIR.defaultBlockState(),2);
                level.setBlock(new BlockPos(x+i,y,z+(VOXY ? 56 : 19)),Blocks.BEDROCK.defaultBlockState(),2);
            }
            player.teleportTo(level,x+7.5,88,z+6.5,130,13);
            player.setNoGravity(true);
            level.setBlockAndUpdate(new BlockPos(x+7,87,z+6),Blocks.STONE.defaultBlockState());
            truck=KvnMod.PANTSIR_ENTITY.get().create(level);
            truck.setPos(x+0.5,85,z+0.5);
            level.addFreshEntity(truck);
            if (CREW) {
                truck.toggleHatch(1);
                tick=250;
                plumeAge=405;
            }
        }
        if (VOXY) {
            var p=truck.position();
            var pad=BlockPos.containing(p.x+544,90,p.z);
            switch (++tick) {
                case 1 -> {
                    remoteSky=KvnMod.SKYRANGER_ENTITY.get().create(level);
                    remoteSky.setPos(p.add(0,0,-12));
                    level.addFreshEntity(remoteSky);
                    remoteDrone=KvnMod.MAVIC_ENTITY.get().create(level);
                    remoteDrone.setPos(p.add(0,1,8));
                    level.addFreshEntity(remoteDrone);
                    // Only in this disposable test world: keep the remote set active
                    // while the observer leaves the normal six-chunk client view.
                    level.getChunkSource().addRegionTicket(net.minecraft.server.level.TicketType.PORTAL,
                            truck.chunkPosition(),3,truck.blockPosition());
                }
                case 34,110,168 -> {
                    double range=tick==34 ? 192 : tick==110 ? 544 : 1024;
                    int y=tick==34 ? 115 : tick==110 ? 136 : 176;
                    player.teleportTo(level,p.x+range,y,p.z,90,tick==34 ? 9 : 5);
                    level.setBlockAndUpdate(BlockPos.containing(p.x+range,y-1,p.z),Blocks.STONE.defaultBlockState());
                }
                case 43 -> {
                    if (!Boolean.getBoolean("kvn.wave.check")) break;
                    for (int side:new int[]{-1,1}) {
                        var id=side<0 ? SkyBurst.pantsirRound(truck,0) : SkyBurst.key(remoteSky,123);
                        var point=p.add(0,11,side*9);
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new SkyBurst(id,SkyBurst.Kind.AIRBURST,point,new Vec3(1,0,0)));
                    }
                }
                case 47,64,73,88 -> {
                    if (Boolean.getBoolean("kvn.wave.check")) capture="shell-pair-"+(tick-43)+".png";
                }
                case 65 -> capture="voxy-192.png";
                case 105 -> {
                    if (!Boolean.getBoolean("kvn.wave.check")) break;
                    var fire=ru.player.firesystem.fire.WorldFire.get(level);
                    for (int i=0;i<4;i++) fire.igniteSurface(level,truck.blockPosition().offset(6,0,9+i),140,(byte)0);
                }
                case 69,143 -> truck.salvo(level,player,4,null);
                case 70 -> capture="voxy-guns.png";
                case 78,150 -> truck.launch(player);
                case 90 -> capture="voxy-missile.png";
                case 97 -> capture="voxy-blast.png";
                case 140 -> capture="voxy-544.png";
                case 160 -> capture="voxy-trail.png";
                case 124,180,201 -> {
                    if (tick==201) capture="voxy-1024.png";
                    if (!Boolean.getBoolean("kvn.wave.check")) break;
                    var hit=new SkyBurst(SkyBurst.key(truck,-4000-tick),SkyBurst.Kind.MISSILE_BLAST,
                            p.add(0,.35,tick==201 ? -18 : 14),new Vec3(0,1,0));
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                            new GroundBurst(hit.point().add(0,-.34,0),SkyBurst.Kind.SOIL,2.35f));
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,hit);
                }
                case 128,184,205 -> {
                    if (Boolean.getBoolean("kvn.wave.check"))
                        capture=tick==128 ? "wave-544.png" : tick==184 ? "wave-1024.png" : "wave-zoom.png";
                }
                case 212 -> {
                    truck.discard();
                    remoteSky.discard();
                    remoteDrone.discard();
                    level.setDayTime(13400);
                    level.setWeatherParameters(2000,0,false,false);
                    // A previous bench may have left a partially burned surface
                    // suspended here while this chunk was outside simulation.
                    ru.player.firesystem.fire.WorldFire.get(level).clearNear(pad,10);
                    for (int x=-11;x<=11;x++) for (int z=-7;z<=14;z++) {
                        level.setBlock(pad.offset(x,-1,z), (x>=-1 && x<=3 ? Blocks.STONE_BRICKS : Blocks.GRASS_BLOCK).defaultBlockState(),3);
                        for (int y=0;y<6;y++) level.setBlock(pad.offset(x,y,z),Blocks.AIR.defaultBlockState(),3);
                    }
                    for (int z=-3;z<=6;z++) for (int y=0;y<5;y++)
                        level.setBlock(pad.offset(4,y,z), (z%3==0 ? Blocks.STRIPPED_SPRUCE_LOG : Blocks.BRICKS).defaultBlockState(),3);
                    for (int i=-2;i<=2;i++) {
                        level.setBlock(pad.offset(-3+i,0,5),Blocks.OAK_FENCE.defaultBlockState(),3);
                        level.setBlock(pad.offset(-4,0,i),Blocks.DANDELION.defaultBlockState(),3);
                    }
                    player.teleportTo(level,pad.getX()+.5,90,pad.getZ()+.5,0,22);
                }
                case 224 -> {
                    for (int z=-1;z<=2;z++) ru.player.firesystem.fire.WorldFire.get(level)
                            .igniteSurface(level,pad.offset(3,0,z),260,(byte)0);
                }
                case 267 -> capture="heat-fire.png";
                case 273 -> player.teleportTo(level,pad.getX()+1.65,90,pad.getZ()-.8,-24,25);
                case 299 -> capture="heat-shadow.png";
                case 312 -> player.teleportTo(level,pad.getX()+1.9,90,pad.getZ()-.85,-44,4);
                case 332 -> capture="heat-close.png";
                case 339 -> {
                    for (int z=-3;z<=4;z++) for(int y=0;y<=4;y++)
                        level.setBlock(pad.offset(2,y,z),Blocks.STONE_BRICKS.defaultBlockState(),3);
                    player.teleportTo(level,pad.getX()+.5,90,pad.getZ()+.5,-90,0);
                }
                case 342 -> {
                    var p0=net.minecraft.world.phys.Vec3.atCenterOf(pad.offset(3,1,0));
                    FlightControl.broadcast(level,new GrenadeBurst(p0,Grenade.Kind.VOG,java.util.List.of()));
                }
                case 347 -> capture="wall-burst.png";
                case 356 -> capture="heat-wall.png";
                case 365 -> {
                    ru.player.firesystem.fire.WorldFire.get(level).clearNear(pad,10);
                    level.setDayTime(15500);
                    for (int x=-24;x<=20;x++) for (int z=17;z<=63;z++)
                        level.setBlock(pad.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
                    // A textured backdrop makes the refracting front visible.
                    for (int z=21;z<=61;z+=5) {
                        int h=4+z%3;
                        var tree=pad.offset(-10-z%4,0,z);
                        for (int y=0;y<h;y++) level.setBlock(tree.above(y),Blocks.OAK_LOG.defaultBlockState(),2);
                        var leaves=Blocks.OAK_LEAVES.defaultBlockState().setValue(
                                net.minecraft.world.level.block.LeavesBlock.PERSISTENT,true);
                        for (int y=h-2;y<=h+1;y++) {
                            int r=y<h ? 2 : 1;
                            for (int a=-r;a<=r;a++) for (int b=-r;b<=r;b++)
                                if (a*a+b*b<=r*r+1 && (y>=h || a!=0 || b!=0))
                                    level.setBlock(tree.offset(a,y,b),leaves,2);
                        }
                    }
                    player.teleportTo(level,pad.getX()+20.5,93,pad.getZ()+40.5,90,3);
                }
                case 393 -> {
                    var hornet=KvnMod.HORNET_ENTITY.get().create(level);
                    hornet.setPos(pad.getX()+.5,90.04,pad.getZ()+40.5);
                    hornet.setDeltaMovement(.6,-.1,0);
                    level.addFreshEntity(hornet);
                    hornet.shatter();
                }
                case 395 -> capture="flash-hornet.png";
                case 398 -> capture="flash-hornet-rise.png";
                case 411 -> capture="flash-hornet-ember.png";
                case 428 -> capture="flash-hornet-smoke.png";
                case 403 -> capture="dust-front.png";
                case 434 -> capture="dust-haze.png";
                case 451 -> player.teleportTo(level,pad.getX()+7.5,98,pad.getZ()+52.5,150,30);
                case 478 -> capture="dust-above.png";
                case 487 -> {
                    // Low village path beside grass, a stone corner and a column.
                    // A fire on the grass must light the path without grid marks.
                    for (int x=-9;x<=9;x++) for (int z=-8;z<=12;z++) {
                        var ground=x>=-1 && x<=1 ? Blocks.DIRT_PATH : x==3 ? Blocks.STONE_BRICKS : Blocks.GRASS_BLOCK;
                        level.setBlock(pad.offset(x,-1,z),ground.defaultBlockState(),2);
                        for (int y=0;y<5;y++) level.setBlock(pad.offset(x,y,z),Blocks.AIR.defaultBlockState(),2);
                    }
                    for (int z=-2;z<7;z++) for (int y=0;y<4;y++)
                        level.setBlock(pad.offset(4,y,z),(z==-2 ? Blocks.OAK_LOG : Blocks.COBBLESTONE).defaultBlockState(),2);
                    for(int y=0;y<2;y++) level.setBlock(pad.offset(2,y,3),Blocks.STONE.defaultBlockState(),2);
                    player.teleportTo(level,pad.getX()-.7,90,pad.getZ()-1.3,-40,42);
                }
                case 497,510,530 -> {
                    for (int z=-1;z<=2;z++) ru.player.firesystem.fire.WorldFire.get(level)
                            .igniteSurface(level,pad.offset(3,0,z),360,(byte)0);
                }
                case 520 -> capture="heat-path.png";
                case 523 -> level.setDayTime(14400);
                case 544 -> capture="heat-path-night.png";
                case 548 -> {
                    ru.player.firesystem.fire.WorldFire.get(level).clearNear(pad,10);
                    level.setDayTime(3800);
                    for (int x=-14;x<=20;x++) for (int z=-58;z<=-15;z++) {
                        int h=z<-43 ? 2 : z<-41 ? 1 : 0;
                        if (x==-3 && z>=-44 && z<=-36) h=5;
                        for (int y=-1;y<=5;y++) level.setBlock(pad.offset(x,y,z),
                                (y>=h ? Blocks.AIR : h==5 ? Blocks.STONE_BRICKS :
                                        y==h-1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState(),2);
                    }
                    player.teleportTo(level,pad.getX()+10.5,97,pad.getZ()-31.5,128,30);
                }
                case 576,647 -> {
                    var wing=(tick==576 ? WingVariant.LANCET : WingVariant.BULAVA).aircraftType().create(level);
                    wing.setPos(pad.getX()+.5,tick==576 ? 90.04 : 96,pad.getZ()-(tick==576 ? 39.5 : 23.5));
                    level.addFreshEntity(wing);
                    wing.shatter();
                }
                case 579 -> capture="flash-lancet.png";
                case 584 -> capture="flash-lancet-rise.png";
                case 606 -> capture="smoke-slope.png";
                case 625 -> capture="smoke-slope-late.png";
                case 631 -> player.teleportTo(level,pad.getX()+10.5,95,pad.getZ()-23.5,90,-13);
                case 651 -> capture="flash-bulava.png";
                case 665 -> player.teleportTo(level,pad.getX()+10.5,93,pad.getZ()-50.5,90,9);
                case 683,726 -> {
                    Drone craft=tick==683 ? KvnMod.SWIFT_ENTITY.get().create(level) : KvnMod.FLYING_DRONE.get().create(level);
                    craft.setPos(pad.getX()+.5,tick==683 ? 92.19 : 90.19,pad.getZ()-(tick==683 ? 50.5 : 31.5));
                    FlightControl.broadcast(level,GrenadeBurst.droneImpact(level,craft,craft.position(),Grenade.Kind.OFSP_25));
                }
                case 687 -> capture="flash-swift.png";
                case 710 -> player.teleportTo(level,pad.getX()+10.5,92,pad.getZ()-31.5,90,13);
                case 730 -> capture="flash-kvn.png";
                case 750 -> player.teleportTo(level,pad.getX()+7.5,92,pad.getZ()-17.5,90,17);
                case 772 -> {
                    var p0=net.minecraft.world.phys.Vec3.atBottomCenterOf(pad.offset(0,0,-18)).add(0,.12,0);
                    GroundBurst.send(level,player,p0,.86f,.45,96);
                    FlightControl.broadcast(level,new GrenadeBurst(p0,Grenade.Kind.VOG,java.util.List.of()));
                }
                case 775 -> capture="flash-mavic.png";
                case 787 -> {
                    var point=net.minecraft.world.phys.Vec3.atBottomCenterOf(pad.offset(0,2,-18));
                    FlightControl.broadcast(level,new GrenadeBurst(point,Grenade.Kind.OFSP_25,java.util.List.of()));
                }
                case 790 -> capture="flash-igla.png";
                case 807 -> {
                    if (!Boolean.getBoolean("kvn.plume.frames")) {
                        player.teleportTo(level,112,90,224,0,0);
                        done=true;
                        break;
                    }
                    var house=pad.offset(0,0,8);
                    ru.player.firesystem.fire.WorldFire.get(level).clearNear(house,12);
                    level.setDayTime(5400);
                    for (int x=-13;x<=18;x++) for (int z=-13;z<=11;z++) {
                        level.setBlock(house.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
                        for (int dy=-2;dy>=-5;dy--) level.setBlock(house.offset(x,dy,z),Blocks.DIRT.defaultBlockState(),2);
                        for (int y=0;y<9;y++) level.setBlock(house.offset(x,y,z),Blocks.AIR.defaultBlockState(),2);
                    }
                    for (int x=-7;x<=1;x++) for (int z=-5;z<=5;z++) for (int y=0;y<=7;y++) {
                        boolean wall=x==-6 || x==0 || Math.abs(z)==4;
                        var material=Blocks.AIR;
                        if (y<5 && x>=-6 && x<=0 && Math.abs(z)<=4 && wall) {
                            material=y==0 ? Blocks.COBBLESTONE : (x==0 || x==-6) && Math.abs(z)==4 ?
                                    Blocks.SPRUCE_LOG : Blocks.OAK_PLANKS;
                            if (x==0 && Math.abs(z)==2 && (y==2 || y==3)) material=Blocks.GLASS;
                        }
                        if (y==5+(5-Math.abs(z))/2) material=Blocks.DARK_OAK_PLANKS;
                        level.setBlock(house.offset(x,y,z),material.defaultBlockState(),2);
                    }
                    player.teleportTo(level,house.getX()+13.5,92,house.getZ()-4.5,69,4);
                }
                case 852 -> {
                    var craft=KvnMod.FLYING_DRONE.get().create(level);
                    craft.setPos(pad.getX()+1.20,92,pad.getZ()+8.5);
                    level.addFreshEntity(craft);
                    var rule=level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DOFIRETICK);
                    boolean old=rule.get();
                    try {
                        rule.set(true,null);
                        craft.detonate(level,0,craft.position(),null);
                        int count=ru.player.firesystem.fire.WorldFire.get(level).burningNear(pad.offset(0,2,8),5);
                        if (count<1) throw new AssertionError("No surviving wall caught fire");
                        com.mojang.logging.LogUtils.getLogger().info("House check {} burning blocks after drone impact",count);
                    } finally { rule.set(old,null); }
                }
                case 855 -> capture="house-flash.png";
                case 913 -> capture="house-fire.png";
                case 915 -> player.teleportTo(level,pad.getX()+9.5,97,pad.getZ()+.5,50,27);
                case 931 -> capture="house-above.png";
                case 935 -> player.teleportTo(level,pad.getX()+7.2,91,pad.getZ()+11.5,115,-2);
                case 985 -> capture="house-close.png";
                case 1000 -> {
                    ru.player.firesystem.fire.WorldFire.get(level).clearNear(pad.offset(0,0,8),12);
                    level.setDayTime(14000);
                    player.teleportTo(level,pad.getX()+14.5,91,pad.getZ()+40.5,90,9);
                }
                case 1025,1058,1090 -> {
                    var hit=switch (tick) {
                        case 1025 -> new SkyBurst(SkyBurst.pantsirRound(truck,0),SkyBurst.Kind.SOIL,
                                Vec3.atBottomCenterOf(pad.offset(5,0,42)).add(0,.04,0),new Vec3(0,1,0));
                        case 1058 -> new SkyBurst(SkyBurst.key(remoteSky,42),SkyBurst.Kind.AIRBURST,
                                Vec3.atCenterOf(pad.offset(4,1,38)),new Vec3(1,0,0));
                        default -> new SkyBurst(SkyBurst.key(truck,-3289),SkyBurst.Kind.MISSILE_BLAST,
                                Vec3.atBottomCenterOf(pad.offset(-2,0,40)).add(0,.12,0),new Vec3(0,1,0));
                    };
                    if (hit.kind()==SkyBurst.Kind.MISSILE_BLAST)
                        GroundBurst.send(level,player,hit.point(),2.35f,.15,SkyBurst.VIEW_RANGE);
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,hit);
                }
                case 1027 -> capture="aa-pantsir.png";
                case 1060 -> capture="aa-skyranger.png";
                case 1093 -> capture="aa-missile.png";
                case 1148 -> {
                    var room=pad.offset(0,2,24);
                    level.setDayTime(4000);
                    for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) for (int y=-2;y<=2;y++) {
                        boolean edge=Math.abs(x)==2 || Math.abs(y)==2 || Math.abs(z)==2;
                        level.setBlock(room.offset(x,y,z),(edge ? Blocks.STONE_BRICKS : Blocks.AIR).defaultBlockState(),2);
                    }
                    var door=Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING,
                            net.minecraft.core.Direction.EAST);
                    level.setBlock(room.west(2).below(),door,2);
                    level.setBlock(room.west(2),door.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                            net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER),2);
                    player.teleportTo(level,room.getX()+10.5,96,room.getZ()-6.5,55,22);
                }
                case 1176 -> {
                    var room=pad.offset(0,2,24);
                    level.setBlock(room.east(2),Blocks.AIR.defaultBlockState(),2);
                    level.setBlock(room.above(2),Blocks.AIR.defaultBlockState(),2);
                    level.setBlock(room.north(2),Blocks.STONE_SLAB.defaultBlockState(),2);
                    ru.player.firesystem.fire.WorldFire.get(level).igniteSurface(level,room.below(),260,(byte)0);
                }
                case 1187,1227,1268 -> FlightControl.broadcast(level,new GrenadeBurst(
                        Vec3.atCenterOf(pad.offset(0,2,24)),Grenade.Kind.VOG,java.util.List.of()));
                case 1219 -> capture="vents-open.png";
                case 1259 -> {
                    var room=pad.offset(0,2,24);
                    for (var pos:java.util.List.of(room.east(2),room.above(2),room.north(2)))
                        level.setBlock(pos,Blocks.STONE_BRICKS.defaultBlockState(),2);
                }
                case 1349 -> capture="vents-closed.png";
                case 1354 -> {
                    ru.player.firesystem.fire.WorldFire.get(level).clearNear(pad.offset(0,2,24),5);
                    player.teleportTo(level,112,90,224,0,0);
                    done=true;
                }
            }
            return;
        }
        // Keep exactly the same view for the full plume lifetime.
        if (tick==255 && ++plumeAge<=405) {
            if (plumeAge==63) capture="smoke-5s.png";
            if (plumeAge==163) capture="smoke-10s.png";
            if (plumeAge==223) capture="smoke-13s.png";
            if (plumeAge==265) capture="smoke-15s.png";
            if (plumeAge==303) capture="smoke-16s.png";
            if (plumeAge==395) capture="smoke-cleared.png";
            return;
        }
        if (tick==289 && ++beltAge<=61) {
            switch (beltAge) {
                case 3,37 -> truck.controls(player,new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,true));
                case 12 -> capture="belt-reach.png";
                case 19 -> capture="belt-pull.png";
                case 26 -> capture="belt-latch.png";
                case 34 -> capture="belt-on.png";
                case 60 -> capture="belt-off.png";
            }
            return;
        }
        switch (++tick) {
            case 20 -> player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(KvnMod.PANTSIR.get()));
            case 45 -> capture="held-pantsir.png";
            case 52 -> player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(KvnMod.SKYRANGER.get()));
            case 77 -> capture="held-skyranger.png";
            case 85 -> player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            case 95 -> capture="vehicle.png";
            case 100 -> { for (int i=1;i<=4;i++) truck.toggleHatch(i); }
            case 125 -> capture="doors.png";
            case 132 -> truck.salvo(level,player,4,null);
            case 134 -> capture="guns.png";
            case 139 -> capture="cases.png";
            case 140 -> {
                var hot=new net.minecraft.nbt.CompoundTag();
                truck.writeWeapon(hot);
                hot.putInt("BarrelHeat",-250);
                truck.readWeapon(hot);
            }
            case 144 -> {
                var p=truck.position();
                player.teleportTo(level,p.x+10,88,p.z+4,95,8);
                level.setBlockAndUpdate(BlockPos.containing(p.x+10,87,p.z+4),Blocks.STONE.defaultBlockState());
                level.removeBlock(BlockPos.containing(p.x+7,87,p.z+6),false);
            }
            case 161 -> capture="heat.png";
            case 166 -> truck.launch(player);
            case 170 -> capture="launch.png";
            case 172 -> capture="rocket.png";
            case 174 -> capture="flight.png";
            case 176 -> capture="trail.png";
            case 178 -> capture="smoke.png";
            case 188 -> {
                var p=truck.position();
                player.teleportTo(level,p.x+29,91,p.z+11,78,5);
                level.setBlockAndUpdate(BlockPos.containing(p.x+29,90,p.z+11),Blocks.STONE.defaultBlockState());
            }
            case 218 -> truck.launch(player);
            case 233 -> capture="blast.png";
            case 244 -> {
                // Frame the trails and blast against the cloud layer.
                var p=truck.position();
                player.teleportTo(level,p.x+22,85,p.z+10,86,-11);
                level.setBlockAndUpdate(BlockPos.containing(p.x+22,84,p.z+10),Blocks.STONE.defaultBlockState());
            }
            case 256 -> {
                if (!player.startRiding(truck,true) || truck.seat(player)!=SkyRanger.DRIVER)
                    throw new AssertionError("Cannot mount test driver's seat");
                player.setNoGravity(false);
            }
            case 279 -> { if (CREW) capture="driver.png"; }
            case 288 -> capture="cabin.png";
            case 295,311 -> truck.toggleParking(player);
            case 301 -> capture="parking.png";
            case 309 -> { if (CREW) capture="parked.png"; }
            case 317 -> capture="release.png";
            case 324 -> { if (CREW) capture="released.png"; }
            case 331 -> capture="shifting.png";
            case 334 -> capture="gear.png";
            case 352 -> capture="steering.png";
            case 365 -> {
                player.stopRiding();
                truck.discard();
                if (!CREW) done=true;
                else {
                    remoteSky=KvnMod.SKYRANGER_ENTITY.get().create(level);
                    remoteSky.setPos(truck.position());
                    level.addFreshEntity(remoteSky);
                }
            }
            case 371 -> {
                if (!player.startRiding(remoteSky,true) || remoteSky.seat(player)!=SkyRanger.DRIVER)
                    throw new AssertionError("Cannot mount Skyranger driver's seat");
            }
            case 395 -> capture="sky-driver.png";
            case 405 -> capture="sky-pedals.png";
            case 408 -> remoteSky.controls(player,new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,true));
            case 441 -> capture="sky-belt.png";
            case 447 -> {
                player.stopRiding();
                remoteSky.discard();
                done=true;
            }
        }
    }

    private static void checkRoof(Minecraft mc,String frame) {
        // In the wide shot the top sixth is sky and smoke. Small embers
        // are fine. The old shader put a whole extra sheet of fire here.
        boolean collapsed=frame.equals("roof-166.png");
        int hot=0,sky=0;
        try (var shot=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            for (int y=0;y<shot.getHeight();y++) for (int x=0;x<shot.getWidth();x++) {
                int c=shot.getPixelRGBA(x,y);
                int r=c&255,g=(c>>8)&255,b=(c>>16)&255;
                if (r>178 && r>g+26 && g>b+22) {
                    hot++;
                    if (y<shot.getHeight()/6) sky++;
                }
            }
            int area=shot.getWidth()*shot.getHeight();
            System.out.println("ROOF_CHECK "+frame+" hot="+hot+" sky="+sky);
            if (collapsed ? hot>area/500 : hot<area/50 || sky>area/2000) {
                try { shot.writeToFile(mc.gameDirectory.toPath().resolve("screenshots/failed-"+frame)); }
                catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
                throw new AssertionError("Unexpected flame at "+frame+" hot="+hot+" sky="+sky);
            }
        }
    }

    // Exercise the underside of burning eaves against open sky, with
    // adjacent fire sources on several levels and a partially collapsed roof.
    private static void roof(net.minecraft.server.level.ServerLevel level,net.minecraft.server.level.ServerPlayer player) {
        var base=new BlockPos(672,90,262);
        var fire=ru.player.firesystem.fire.WorldFire.get(level);
        switch (++tick) {
            case 1 -> {
                player.stopRiding();
                level.setDayTime(2800);
                level.setWeatherParameters(2000,0,false,false);
                fire.clearNear(base,18);
                for (int x=-7;x<=12;x++) for (int z=-10;z<=10;z++) {
                    level.setBlock(base.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
                    for (int y=0;y<=12;y++) {
                        var state=Blocks.AIR.defaultBlockState();
                        if (x>=-5 && x<=0 && (x==0 || Math.abs(z)==4) && Math.abs(z)<=4 && y<4)
                            state=Blocks.OAK_PLANKS.defaultBlockState();
                        if (x>=-6 && x<=1 && Math.abs(z)<=5 && y==4+(5-Math.abs(z))/2)
                            state=Blocks.OAK_PLANKS.defaultBlockState();
                        level.setBlock(base.offset(x,y,z),state,2);
                    }
                }
                player.setNoGravity(true);
                player.teleportTo(level,base.getX()+7.5,91,base.getZ()+9.5,144,-15);
            }
            case 30 -> {
                for (int x=-4;x<=1;x++) for (int z=0;z<=5;z++)
                    fire.igniteBlock(level,base.offset(x,4+(5-z)/2,z),1);
            }
            case 70,85,107,126,145,166,182 -> capture="roof-"+tick+".png";
            case 74 -> player.teleportTo(level,base.getX()+2.9,91,base.getZ()+6.6,145,-48);
            case 96 -> player.teleportTo(level,base.getX()+1.6,91,base.getZ()+6.3,165,-60);
            case 112 -> player.teleportTo(level,base.getX()+7.5,94,base.getZ()+8.5,128,-6);
            case 132 -> player.teleportTo(level,base.getX()+5.5,96,base.getZ()+10.5,143,12);
            case 150 -> {
                for (int x=-5;x<=1;x++) for (int z=-1;z<=5;z++)
                    for (int y=4;y<=6;y++) level.setBlock(base.offset(x,y,z),Blocks.AIR.defaultBlockState(),3);
                player.teleportTo(level,base.getX()+2.9,91,base.getZ()+6.6,145,-48);
            }
            case 188 -> {
                fire.clearNear(base,18);
                done=true;
            }
        }
    }
}
