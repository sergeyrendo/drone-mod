package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import java.util.function.Consumer;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public final class PantsirGameTests {
    @GameTest(template="steps",timeoutTicks=20,skyAccess=true)
    public static void pantsirShellWave(GameTestHelper test) {
        var level=test.getLevel();
        var truck=KvnMod.PANTSIR_ENTITY.get().create(level);
        var crew=KvnGameTests.crewMember(test);
        var wall=test.absolutePos(new BlockPos(5,9,10));
        var face=Vec3.atCenterOf(wall).add(0,0,-0.5);
        var ear=face.add(0,0,-5);
        var normal=new Vec3(0,0,-1);
        var burst=new SkyBurst(SkyBurst.pantsirRound(truck,0),SkyBurst.Kind.STONE,face,normal);
        level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
        test.assertTrue(!burst.behindCover(level,ear,crew),"Exposed hit face muffled");
        test.assertTrue(burst.behindCover(level,face.add(0,0,4),crew),"Wall did not obstruct sound");
        level.setBlockAndUpdate(wall.north(2),Blocks.STONE.defaultBlockState());
        test.assertTrue(burst.behindCover(level,ear,crew),"Intervening wall ignored");
        var air=face.add(0,6,0);
        var above=new SkyBurst(burst.round()+1,SkyBurst.Kind.AIRBURST,air,normal);
        test.assertTrue(!above.behindCover(level,ear,crew),"Clear path over wall muffled");
        var radii=new java.util.ArrayList<Float>();
        Consumer<ExplosionEvent.Start> listener=event->{
            if (event.getExplosion().getDirectSourceEntity()==truck) radii.add(event.getExplosion().radius());
        };
        NeoForge.EVENT_BUS.addListener(ExplosionEvent.Start.class,listener);
        try {
            var block=new net.minecraft.world.phys.BlockHitResult(face,net.minecraft.core.Direction.NORTH,wall,false);
            SkySight.impact(level,truck,crew,burst.round(),new SkySight.Hit(face,null,block),normal.reverse());
            SkySight.impact(level,truck,crew,above.round(),new SkySight.Hit(air,null,null),normal.reverse());
        } finally {
            NeoForge.EVENT_BUS.unregister(listener);
        }
        test.assertTrue(radii.equals(java.util.List.of(2f,2f)),"Expected 0.5 TNT on surface and in air, got "+radii);
        test.succeed();
    }

    @GameTest(template="steps",timeoutTicks=150,skyAccess=true)
    public static void pantsirPit(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,7));
        for (int x=-4;x<=4;x++) for (int z=-6;z<=18;z++) {
            test.getLevel().setBlock(base.offset(x,-1,z),Blocks.DIRT.defaultBlockState(),2);
            test.getLevel().setBlock(base.offset(x,0,z),z>=7 || z<0 ?
                    Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState(),2);
        }
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,3,7);
        truck.setYRot(0);
        var p=Vec3.atBottomCenterOf(base);
        truck.setPos(p.add(0,1,0));
        var driver=KvnGameTests.crewMember(test);
        driver.setPos(truck.position());
        driver.startRiding(truck,true);
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        for(int i=38;i<138;i++) test.runAtTickTime(i,()->truck.controls(driver,forward));
        test.runAtTickTime(138,()->{
            var delta=truck.position().subtract(p);
            test.assertTrue(delta.z>12 && delta.y>0.8,"Stuck in one-block pit "+delta);
            driver.stopRiding();
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=80,skyAccess=true)
    public static void pantsirDoors(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,7));
        var level=test.getLevel();
        for (int x=-4;x<=4;x++) for (int z=-6;z<=7;z++)
            level.setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,2,7);
        truck.setPos(Vec3.atBottomCenterOf(base));
        truck.setYRot(0);
        var player=KvnGameTests.crewMember(test);
        Runnable click=()->{
            var panel=truck.armor().boxes().stream().filter(b->b.index==1101).findFirst().orElseThrow();
            Vec3 from=panel.center.add(OrientedBox.rotate(panel.rotation,new Vec3(-1.4,0,0)));
            player.setPos(from.subtract(0,player.getEyeHeight(),0));
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,panel.center);
            truck.interact(player,net.minecraft.world.InteractionHand.MAIN_HAND);
            test.assertTrue(!player.isPassenger(),"Door click boarded vehicle");
        };
        test.runAtTickTime(4,click);
        test.runAtTickTime(19,()->{
            test.assertTrue(truck.hatchTime(1,1)==11,"Door did not open on right click");
            click.run();
        });
        test.runAtTickTime(33,()->{
            test.assertTrue(truck.hatchTime(1,1)==0,"Open panel did not respond to right click");
            player.setPos(truck.position());
            player.startRiding(truck,true);
            var panel=truck.armor().boxes().stream().filter(b->b.index==1104).findFirst().orElseThrow();
            Vec3 ray=panel.center.subtract(truck.seatEye(1,1));
            player.setYRot((float)Math.toDegrees(Math.atan2(-ray.x,ray.z)));
            player.setXRot((float)-Math.toDegrees(Math.atan2(ray.y,ray.horizontalDistance())));
            truck.controls(player,new FlightControl.Crew(0,0,0,false,false,true,false,false,0,true,false));
            truck.toggleHatch(2);
        });
        test.runAtTickTime(48,()->{
            test.assertTrue(truck.hatchTime(4,1)==11 && truck.hatchTime(1,1)==0,"Interior selected the wrong door");
            var panel=truck.armor().boxes().stream().filter(b->b.index==1104).findFirst().orElseThrow();
            level.setBlock(BlockPos.containing(panel.center),Blocks.STONE.defaultBlockState(),2);
        });
        test.runAtTickTime(61,()->{
            test.assertTrue(truck.hatchTime(4,1)==0 && truck.hatchTime(2,1)==11,"Only the struck door should slam");
            player.stopRiding();
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=20,skyAccess=true)
    public static void pantsirDamage(GameTestHelper test) {
        var level=test.getLevel();
        var truck=KvnMod.PANTSIR_ENTITY.get().create(level);
        var crew=KvnGameTests.crewMember(test);
        var mob=test.spawn(EntityType.VILLAGER,5,9,9);
        mob.setNoAi(true);
        mob.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        var impact=new SkySight.Hit(mob.position().add(0,1,0.28),mob,null);
        for (int i=0;i<4;i++) {
            SkySight.impact(level,truck,crew,SkyBurst.pantsirRound(truck,i),impact,new Vec3(0,0,-1));
            test.assertTrue(mob.getHealth()==90-i*10,"Direct damage "+i+" health="+mob.getHealth());
        }
        var victim=test.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        victim.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(200);
        victim.setHealth(200);
        victim.setPos(mob.position().add(0,6,0));
        var point=victim.position().add(0,1,0.25);
        var missile=KvnMod.PANTSIR_MISSILE.get().create(level);
        for (var source:java.util.List.<net.minecraft.world.entity.Entity>of(truck,missile)) {
            var damage=new PantsirDamage(source,crew,victim);
            var blast=new net.minecraft.world.level.Explosion(level,source,point.x,point.y,point.z,1,false,
                    net.minecraft.world.level.Explosion.BlockInteraction.KEEP);
            test.assertTrue(!damage.calculator().shouldDamageEntity(blast,victim),"Double application of splash");
            test.assertTrue(victim.getHealth()==(source==truck ? 190 : 90),"Player health after "+source+": "+victim.getHealth());
        }
        test.succeed();
    }

    @GameTest(template="steps",timeoutTicks=290,skyAccess=true)
    public static void pantsirHeat(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,2,7));
        for (int x=-4;x<=4;x++) for (int z=-6;z<=13;z++)
            level.setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        for (int x=-3;x<=3;x++) for (int y=2;y<7;y++)
            level.setBlock(base.offset(x,y,12),Blocks.BEDROCK.defaultBlockState(),2);
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,2,7);
        truck.setPos(Vec3.atBottomCenterOf(base));
        truck.setYRot(0);
        var crew=KvnGameTests.crewMember(test);
        crew.setPos(truck.position());
        crew.startRiding(truck,true);
        truck.controls(crew,new FlightControl.Crew(2,0,0,false,false,false,false,false,0,false,false));
        var fire=new FlightControl.Crew(0,0,0,true,false,false,false,false,0,false,false);
        for (int i=5;i<142;i++) test.runAtTickTime(i,()->truck.controls(crew,fire));
        test.runAtTickTime(12,()->{
            test.assertTrue(truck.ammo()<1400 && (1400-truck.ammo())%4==0,"Incomplete four-barrel salvo");
            var ports=new java.util.HashSet<Vec3>();
            var muzzles=new java.util.HashSet<Vec3>();
            for(int i=0;i<4;i++) {
                ports.add(truck.casePortAt(i,1));
                muzzles.add(truck.muzzleAt(i,1));
            }
            test.assertTrue(ports.size()==4 && muzzles.size()==4,"Shared ejection points or muzzles");
        });
        test.runAtTickTime(144,()->{
            test.assertTrue(truck.ammo()==1150 && truck.overheated() && !truck.canFire() && truck.launchReady(),
                    "250-round cutoff, remaining="+truck.ammo());
            var tag=new CompoundTag();
            truck.writeWeapon(tag);
            var copy=KvnMod.PANTSIR_ENTITY.get().create(level);
            copy.readWeapon(tag);
            test.assertTrue(copy.ammo()==1150 && copy.overheated(),"Lost heat or ammunition on packing");
        });
        test.runAtTickTime(268,()->{
            test.assertTrue(truck.canFire() && truck.heat()==0 && truck.ammo()==1150,"No cooldown");
            crew.stopRiding();
            test.succeed();
        });
    }
    private static final FlightControl.Crew LAUNCH=new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,false,true,false);
    private static final FlightControl.Crew PARK=new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,false,false,true);

    @GameTest(template="steps",timeoutTicks=52,skyAccess=true)
    public static void pantsirCrossing(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,2,7));
        for (int x=-4;x<=4;x++) for (int z=-6;z<=8;z++)
            level.setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,2,7);
        truck.setPos(Vec3.atBottomCenterOf(base));
        truck.setYRot(0);
        var gunner=KvnGameTests.crewMember(test);
        gunner.setPos(truck.position());
        test.assertTrue(gunner.startRiding(truck,true),"Gunner cannot board");
        truck.controls(gunner,new FlightControl.Crew(2,0,0,false,false,false,false,false,0,false,false));
        var contact=test.spawn(EntityType.PARROT,5,12,9);
        contact.setNoAi(true);
        contact.setNoGravity(true);
        var start=truck.position().add(-12,25,9);
        contact.setPos(start);
        var fired=new java.util.concurrent.atomic.AtomicReference<PantsirMissile>();
        test.runAtTickTime(5,()->{
            truck.controls(gunner,new FlightControl.Crew(0,0,0,false,false,false,true,true,contact.getId(),false,false));
            test.assertTrue(truck.lockId()==contact.getId(),"Crossing contact not selected: alive="+contact.isAlive()
                    +" radar="+truck.lockId()+" role="+truck.seat(gunner)+" visible="+SkyRadar.visible(truck,truck.radarOrigin(1),contact));
            truck.controls(gunner,LAUNCH);
            fired.set(level.getEntitiesOfClass(PantsirMissile.class,new AABB(base).inflate(6)).getFirst());
        });
        // Register the whole timeline before GameTest starts iterating its tasks.
        for (int i=1;i<31;i++) {
            int tick=i;
            test.runAtTickTime(5+i,()->{
                if (contact.isAlive()) contact.setPos(start.add(1.2*tick,0,0));
                if (tick==10) {
                    var shot=fired.get();
                    Vec3 ray=SkyRadar.center(contact,1).subtract(shot.position()).normalize();
                    test.assertTrue(shot.getDeltaMovement().normalize().x>ray.x,"No lead on crossing target");
                }
            });
        }
        test.runAtTickTime(37,()->{
            var shot=fired.get();
            test.assertTrue(shot.isRemoved() && !contact.isAlive() && shot.position().distanceTo(contact.position())<5,
                    "Missed crossing target "+shot.position()+" / "+contact.position());
            gunner.stopRiding();
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=110,skyAccess=true)
    public static void pantsirDriving(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,7));
        for (int x=-4;x<=4;x++) for (int z=-6;z<=17;z++)
            test.getLevel().setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,2,7);
        truck.setPos(Vec3.atBottomCenterOf(base));
        truck.setYRot(0);
        var driver=KvnGameTests.crewMember(test);
        driver.setPos(truck.position());
        driver.startRiding(truck,true);
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        truck.controls(driver,PARK);
        var state=new CompoundTag();
        truck.writeWeapon(state);
        var restored=KvnMod.PANTSIR_ENTITY.get().create(test.getLevel());
        restored.readWeapon(state);
        test.assertTrue(restored.parkingBrake(),"Lost parking brake during packing");
        for (int i=1;i<70;i++) test.runAtTickTime(i,()->truck.controls(driver,forward));
        test.runAtTickTime(16,()->{
            test.assertTrue(truck.parkingBrake() && truck.speedKmh()==0,"Parking brake failed to hold");
            truck.controls(driver,PARK);
        });
        test.runAtTickTime(32,()->test.assertTrue(truck.gear()==1 && truck.speedKmh()>0,"First gear"));
        test.runAtTickTime(68,()->{
            test.assertTrue(truck.gear()>=2,"Gear did not change under power");
            truck.controls(driver,PARK);
        });
        test.runAtTickTime(103,()->{
            test.assertTrue(truck.parkingBrake() && truck.speedKmh()==0,"Did not stop on handbrake");
            driver.stopRiding();
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=135,skyAccess=true)
    public static void pantsirSystems(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,2,7));
        for (int x=-4;x<=4;x++) for (int z=-6;z<=16;z++)
            level.setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,2,7);
        truck.setPos(Vec3.atBottomCenterOf(base));
        truck.setYRot(0);
        var crew=KvnGameTests.crewMember(test);
        crew.setPos(truck.position());
        crew.setYRot(0);
        crew.setXRot(0);
        test.assertTrue(crew.startRiding(truck,true),"Cannot mount Pantsir");
        truck.controls(crew,LAUNCH);
        test.assertTrue(truck.missiles()==12,"Driver launched a missile");
        for (int i=1;i<=4;i++) truck.toggleHatch(i);
        test.runAtTickTime(14,()->{
            for (int i=1;i<=4;i++) test.assertTrue(truck.hatchTime(i,1)==11,"Door "+i+" did not open");
            test.assertTrue(Math.abs(truck.getY()-base.getY())<0.04,"Settled height");
            truck.controls(crew,new FlightControl.Crew(2,0,0,false,false,false,false,false,0,false,false));
            truck.controls(crew,PARK);
            test.assertTrue(!truck.parkingBrake(),"Gunner changed parking brake");
            var target=test.spawn(EntityType.PARROT,5,5,20);
            target.setNoAi(true);
            target.setNoGravity(true);
            target.setPos(truck.position().add(0,2.5,13));
            truck.controls(crew,new FlightControl.Crew(0,0,0,false,false,false,true,true,target.getId(),false,false));
            test.assertTrue(truck.lockId()==target.getId(),"Radar could not acquire aircraft");
            truck.controls(crew,LAUNCH);
            truck.controls(crew,LAUNCH);
            test.assertTrue(truck.missiles()==11 && truck.spent(0) && !truck.spent(6),"Tube or cooldown mismatch");
            var shots=level.getEntitiesOfClass(PantsirMissile.class,new AABB(base).inflate(6));
            test.assertTrue(shots.size()==1,"Incorrect missile count");
            var shot=shots.getFirst();
            test.assertTrue(shot.launchTick()==level.getGameTime(),"Incorrect trail start time");
            var socket=truck.tube(0,1);
            test.assertTrue(shot.position().distanceTo(socket.mouth())<0.08,"Wrong missile socket");
            test.assertTrue(shot.getDeltaMovement().normalize().dot(socket.axis())>0.999,"Launch axis");
            target.setPos(truck.position().add(7,11,-4));
            test.runAtTickTime(20,()->target.setPos(truck.position().add(5,12,-3)));
            var tag=new CompoundTag();
            truck.addAdditionalSaveData(tag);
            var copy=KvnMod.PANTSIR_ENTITY.get().create(level);
            copy.readAdditionalSaveData(tag);
            test.assertTrue(copy.missiles()==11 && copy.hatchTime(4,1)==11,"Tube/door save and restore");
            test.runAtTickTime(32,()->{
                test.assertTrue(shot.isRemoved() && !target.isAlive(),"Missile failed to intercept aircraft");
                test.assertTrue(truck.radarAngle(1)!=0,"Radar did not turn");
                truck.controls(crew,new FlightControl.Crew(0,0,0,true,false,false,false,false,0,false,false));
            });
        });
        test.runAtTickTime(34,()->{
            test.assertTrue(truck.ammo()==1396,"Expected one four-barrel salvo, ammo "+truck.ammo());
            truck.controls(crew,new FlightControl.Crew(0,0,0,false,true,false,false,false,0,false,false));
        });
        test.runAtTickTime(99,()->{
            test.assertTrue(truck.missiles()==12 && truck.ammo()==1400,"Combined reload failed");
            crew.stopRiding();
            test.succeed();
        });
    }
}
