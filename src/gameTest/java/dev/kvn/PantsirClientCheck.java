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
    private static final boolean VOXY=Boolean.getBoolean("kvn.voxy.benchmark");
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
            checkFlight(mc,KvnMod.HORNET_BLAST,"hornet_blast",3);
            checkFlight(mc,KvnMod.FPV_BLAST,"fpv_blast",3);
            checkFlight(mc,KvnMod.KVN_BLAST,"kvn_blast",3);
            checkFlight(mc,KvnMod.AIR_BLAST,"air_blast",3);
            checkFlight(mc,KvnMod.DROP_BLAST,"drop_blast",3);
            checkFlight(mc,KvnMod.HORNET_BREAK,"hornet_break",1);
            checkFlight(mc,KvnMod.HORNET_PASS,"hornet_pass",1);
            checkFlight(mc,KvnMod.HORNET_PANEL,"hornet_panel",2);
            checkFlight(mc,KvnMod.HORNET_CHIP,"hornet_chip",3);
            ready=true;
        }
        if (VOXY) {
            mc.options.hideGui=true;
            int fov=tick>=365 && tick<451 || tick>=548 ? 52 : tick>=212 ? 68 : 30;
            if (mc.options.fov().get()!=fov) mc.options.fov().set(fov);
            boolean third=tick>=212 && tick<312 || tick>=487 && tick<548;
            if (third && mc.options.getCameraType()!=net.minecraft.client.CameraType.THIRD_PERSON_BACK)
                mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            if (!third && !mc.options.getCameraType().isFirstPerson())
                mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            if (capture!=null && capture.startsWith("heat-")) {
                var shadows=dev.kvn.client.FireHeat.shadow(mc.player);
                int fires=ru.player.firesystem.client.BlockFireClient.fireLights().size();
                if (fires==0 || shadows==null || shadows.size()!=6) throw new AssertionError(
                        capture+" lights="+fires+" shadows="+shadows);
                com.mojang.logging.LogUtils.getLogger().info("Heat check {} lights, {} player boxes",fires,shadows.size());
            }
            if ("flash-lancet.png".equals(capture))
                dev.kvn.client.BlastFlowCheck.run(mc.level,BlockPos.containing(truck.getX()+544,90,truck.getZ()).offset(0,0,-40));
            int frame=tick;
            if (Boolean.getBoolean("kvn.plume.frames") && frame!=plumeFrame &&
                    ((frame>=387 && frame<=447) || (frame>=570 && frame<=627))) {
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
        }
        if (capture!=null) {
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
                case 65 -> capture="voxy-192.png";
                case 69,143 -> truck.salvo(level,player,4,null);
                case 70 -> capture="voxy-guns.png";
                case 78,150 -> truck.launch(player);
                case 90 -> capture="voxy-missile.png";
                case 97 -> capture="voxy-blast.png";
                case 140 -> capture="voxy-544.png";
                case 160 -> capture="voxy-trail.png";
                case 201 -> capture="voxy-1024.png";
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
                case 356 -> capture="heat-wall.png";
                case 365 -> {
                    ru.player.firesystem.fire.WorldFire.get(level).clearNear(pad,10);
                    level.setDayTime(3700);
                    for (int x=-24;x<=20;x++) for (int z=17;z<=63;z++)
                        level.setBlock(pad.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
                    player.teleportTo(level,pad.getX()+15.5,90,pad.getZ()+40.5,90,3);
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
            case 288 -> capture="cabin.png";
            case 295,311 -> truck.toggleParking(player);
            case 301 -> capture="parking.png";
            case 317 -> capture="release.png";
            case 331 -> capture="shifting.png";
            case 334 -> capture="gear.png";
            case 352 -> capture="steering.png";
            case 365 -> {
                player.stopRiding();
                truck.discard();
                done=true;
            }
        }
    }
}
