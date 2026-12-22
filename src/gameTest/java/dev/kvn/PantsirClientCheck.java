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
    private static volatile boolean ready,done;
    private static volatile String capture;
    private static volatile int tick;
    private static int plumeAge;
    private static long deadline;
    private static Pantsir truck;

    // The bench runs muted. Resolve the actual sound events after resource
    // reload and use the same decoder as the game for every variant.
    private static void checkGuns(Minecraft mc,SoundEvent event,String prefix,int count) {
        var bank=mc.getSoundManager().getSoundEvent(event.getLocation());
        if (bank==null || bank.getWeight()!=count)
            throw new AssertionError("Expected "+count+" sounds for "+event.getLocation());
        var remaining=new HashSet<String>();
        for (int i=0;i<count;i++) remaining.add("kvn:pantsir/live/"+prefix+i);
        var random=RandomSource.create(4827);
        for (int i=0;i<512 && !remaining.isEmpty();i++) {
            var sample=bank.getSound(random);
            if (!remaining.remove(sample.getLocation().toString())) continue;
            try (var input=mc.getResourceManager().open(sample.getPath());
                 var stream=new JOrbisAudioStream(input)) {
                if (sample.getAttenuationDistance()!=768 || stream.getFormat().getChannels()!=1
                        || stream.getFormat().getSampleRate()!=48000 || !stream.readAll().hasRemaining())
                    throw new AssertionError("Invalid cannon sample "+sample.getPath());
            } catch (IOException e) {
                throw new AssertionError("Cannot decode "+sample.getPath(),e);
            }
        }
        if (!remaining.isEmpty()) throw new AssertionError("Missing cannon sounds "+remaining);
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
            checkGuns(mc,KvnMod.PANTSIR_GUN.get(),"near",12);
            checkGuns(mc,KvnMod.PANTSIR_GUN_FAR.get(),"far",6);
            ready=true;
        }
        // Vanilla skips the first-person hand pass when the GUI is hidden.
        mc.options.hideGui=tick<20 || tick>=85;
        if (tick>=270 && mc.player.getVehicle() instanceof Pantsir p) {
            mc.player.setYRot(p.heading(1)+(tick<342 ? 30 : 0));
            mc.player.setXRot(tick<342 ? 41 : 34);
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
            int x=player.getBlockX()+46, z=player.getBlockZ();
            level.setDayTime(3000);
            for (int i=-20;i<=20;i++) for (int k=-20;k<=26;k++) {
                level.setBlock(new BlockPos(x+i,84,z+k),Blocks.GRASS_BLOCK.defaultBlockState(),2);
                level.setBlock(new BlockPos(x+i,83,z+k),Blocks.STONE.defaultBlockState(),2);
            }
            for (int i=-3;i<=3;i++) for (int y=85;y<=91;y++)
                level.setBlock(new BlockPos(x+i,y,z+19),Blocks.BEDROCK.defaultBlockState(),2);
            player.teleportTo(level,x+7.5,88,z+6.5,130,13);
            player.setNoGravity(true);
            level.setBlockAndUpdate(new BlockPos(x+7,87,z+6),Blocks.STONE.defaultBlockState());
            truck=KvnMod.PANTSIR_ENTITY.get().create(level);
            truck.setPos(x+0.5,85,z+0.5);
            level.addFreshEntity(truck);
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
                player.startRiding(truck,true);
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
