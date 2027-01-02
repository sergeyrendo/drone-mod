package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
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
    @GameTest(template="steps",timeoutTicks=30,skyAccess=true)
    public static void pantsirSight(GameTestHelper test) {
        double distance=0,peak=0;
        int ticks=0;
        while (distance<18000 && ticks<2400) {
            double step=PantsirMissile.step(ticks++);
            peak=Math.max(peak,step);
            distance+=step;
        }
        test.assertTrue(Math.abs(peak*20-1300.0/3)<0.001 && Math.abs(360000.0/ticks-700.0/3)<2,
                "Missile speed curve "+ticks+" ticks, peak "+peak);
        var level=test.getLevel();
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,2,7);
        var base=truck.blockPosition();
        for (int x=-4;x<=4;x++) for (int z=-6;z<=8;z++)
            level.setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        truck.setYRot(0);
        test.assertTrue(SkyBallistics.speed(truck)*20==960,"30 mm muzzle velocity");
        var gunner=KvnGameTests.crewMember(test);
        gunner.setPos(truck.position());
        gunner.startRiding(truck,true);
        truck.controls(gunner,new FlightControl.Crew(2,0,0,false,false,false,false,false,0,false,false));
        gunner.setYRot(0);
        gunner.setXRot(0);
        test.runAtTickTime(4,()->{
            truck.controls(gunner,LAUNCH);
            var shot=level.getEntitiesOfClass(PantsirMissile.class,truck.getBoundingBox().inflate(6)).getFirst();
            test.runAtTickTime(10,()->{
                test.assertTrue(shot.rail(1)==null && shot.isAlive(),"Missile has not left tube");
                gunner.setXRot(-67);
                gunner.setYRot(-147);
            });
            test.runAtTickTime(12,()->{
                test.assertTrue(shot.getDeltaMovement().normalize().dot(truck.barrelDirection(1))>0.98
                                && shot.getDeltaMovement().normalize().dot(gunner.getLookAngle())<0.75,
                        "Missile followed the mouse instead of the gun "+shot.getDeltaMovement()+" age="+shot.tickCount
                        +" removed="+shot.isRemoved()+" owner="+(shot.getOwner()==gunner)+" role="+truck.seat(gunner));
                // Redirect a second time to a single block above the test pad.
                // One flight step is now much longer than the block thickness.
                var state=new CompoundTag();
                truck.addAdditionalSaveData(state);
                state.putFloat("Elevation",78);
                state.putFloat("Traverse",0);
                truck.readAdditionalSaveData(state);
                var marker=BlockPos.containing(truck.camera(SkyRanger.GUNNER,1).add(truck.barrelDirection(1).scale(59)));
                level.setBlock(marker,Blocks.GLASS.defaultBlockState(),2);
                truck.controls(gunner,FREE_LOOK);
                test.runAtTickTime(16,()->truck.controls(gunner,FREE_LOOK));
                test.runAtTickTime(20,()->truck.controls(gunner,FREE_LOOK));
                test.runAtTickTime(26,()->{
                    test.assertTrue(shot.isRemoved() && shot.position().distanceTo(Vec3.atCenterOf(marker))<1,
                            "Missed sighted block "+marker+" at "+shot.position());
                    test.assertTrue(level.isEmptyBlock(marker),"Missile failed to destroy the target block");
                    gunner.stopRiding();
                    test.succeed();
                });
            });
        });
    }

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

    @GameTest(template="steps",timeoutTicks=20,skyAccess=true)
    public static void groundContact(GameTestHelper test) {
        var level=test.getLevel();
        var floor=test.absolutePos(new BlockPos(4,7,10));
        var plane=KvnMod.HORNET_ENTITY.get().create(level);
        var point=Vec3.atCenterOf(floor).add(0,.82,0);
        level.setBlockAndUpdate(floor,Blocks.DIRT.defaultBlockState());
        var dust=GroundBurst.sample(level,plane,point,1.55f,.95);
        test.assertTrue(dust!=null && dust.material()==SkyBurst.Kind.SOIL
                && Math.abs(dust.point().y-floor.getY()-1)<.001,"Missing surface dust");
        test.assertTrue(GroundBurst.sample(level,plane,point.add(0,2,0),1.55f,.95)==null,"Dust in mid-air");
        level.setBlockAndUpdate(floor.above(),Blocks.WATER.defaultBlockState());
        test.assertTrue(GroundBurst.sample(level,plane,point,1.55f,.95)==null,"Dust underwater");
        test.succeed();
    }

    @GameTest(template="steps",timeoutTicks=20,skyAccess=true)
    public static void pantsirStopsAtTimber(GameTestHelper test) {
        var level=test.getLevel();
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,2,3);
        var start=test.absolutePos(new BlockPos(5,9,5));
        var pivot=Vec3.atCenterOf(start);
        var trunk=start.south(6);
        level.setBlockAndUpdate(trunk,Blocks.OAK_LOG.defaultBlockState());
        var predicted=level.clip(SkyBallistics.prediction(pivot,pivot.add(0,0,12),truck));
        test.assertTrue(predicted.getBlockPos().equals(trunk),"Pantsir prediction ignored log");
        var target=test.spawn(EntityType.IRON_GOLEM,5,9,15);
        target.setNoGravity(true);
        target.setNoAi(true);
        truck.cannon.fire(level,truck,KvnGameTests.crewMember(test),pivot,new Vec3(0,0,1));
        test.runAtTickTime(5,()->{
            test.assertTrue(level.getBlockState(trunk).is(Blocks.OAK_LOG),"Round destroyed tree before detonation");
            test.assertTrue(target.getHealth()==target.getMaxHealth(),"Round passed through tree");
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=20,skyAccess=true)
    public static void pantsirCannonPreservesBlocks(GameTestHelper test) {
        var level=test.getLevel();
        var truck=KvnMod.PANTSIR_ENTITY.get().create(level);
        var crew=KvnGameTests.crewMember(test);
        var wall=test.absolutePos(new BlockPos(5,7,9));
        var blocks=java.util.List.of(Blocks.OAK_PLANKS,Blocks.GLASS,Blocks.WHITE_WOOL,Blocks.TNT);
        for (int i=0;i<blocks.size();i++) level.setBlockAndUpdate(wall.east(i),blocks.get(i).defaultBlockState());
        for (int i=0;i<blocks.size();i++) {
            var pos=wall.east(i);
            var face=Vec3.atCenterOf(pos).add(0,0,-.5);
            var hit=new net.minecraft.world.phys.BlockHitResult(face,net.minecraft.core.Direction.NORTH,pos,false);
            SkySight.impact(level,truck,crew,SkyBurst.pantsirRound(truck,i),
                    new SkySight.Hit(face,null,hit),new Vec3(0,0,1));
        }
        var near=Vec3.atCenterOf(wall.east()).add(0,0,-.85);
        SkySight.impact(level,truck,crew,12,new SkySight.Hit(near,null,null),new Vec3(0,0,1));
        var mob=EntityType.PIG.create(level);
        mob.setPos(near);
        level.addFreshEntity(mob);
        SkySight.impact(level,truck,crew,13,new SkySight.Hit(near,mob,null),new Vec3(0,0,1));
        test.runAtTickTime(5,()->{
            var fires=ru.player.firesystem.fire.WorldFire.get(level);
            for (int i=0;i<blocks.size();i++) {
                var pos=wall.east(i);
                test.assertTrue(level.getBlockState(pos).is(blocks.get(i)) && !fires.burning(pos),
                        "Cannon altered or ignited "+blocks.get(i));
            }
            test.succeed();
        });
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
    private static final FlightControl.Crew FREE_LOOK=new FlightControl.Crew(0,0,0,false,false,false,false,false,0,true,false);
    private static final FlightControl.Crew PARK=new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,false,false,true);

    @GameTest(template="steps",timeoutTicks=28,skyAccess=true)
    public static void pantsirReleaseLock(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,7));
        for (int x=-4;x<=4;x++) for (int z=-6;z<=8;z++)
            test.getLevel().setBlock(base.offset(x,-1,z),Blocks.BEDROCK.defaultBlockState(),2);
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,2,7);
        truck.setPos(Vec3.atBottomCenterOf(base));
        truck.setYRot(0);
        var gunner=KvnGameTests.crewMember(test);
        gunner.setPos(truck.position());
        gunner.startRiding(truck,true);
        truck.controls(gunner,new FlightControl.Crew(2,0,0,false,false,false,false,false,0,false,false));
        var contact=test.spawn(EntityType.PARROT,5,12,9);
        contact.setNoAi(true);
        contact.setNoGravity(true);
        contact.setPos(truck.position().add(0,24,20));
        test.runAtTickTime(5,()->{
            truck.controls(gunner,new FlightControl.Crew(0,0,0,false,false,false,true,true,contact.getId(),false,false));
            test.assertTrue(truck.lockId()==contact.getId(),"Cannot lock before release test");
            truck.controls(gunner,LAUNCH);
            var shot=test.getLevel().getEntitiesOfClass(PantsirMissile.class,new AABB(base).inflate(6)).getFirst();
            test.runAtTickTime(13,()->{
                test.assertTrue(shot.rail(1)==null && shot.getDeltaMovement().y>0,"Expected flight toward radar contact");
                truck.controls(gunner,new FlightControl.Crew(0,0,0,false,false,false,false,true,0,false,false));
                gunner.setYRot(0);
                gunner.setXRot(42);
                truck.controls(gunner,FREE_LOOK);
                var point=truck.missileAim(SkyRadar.RANGE);
                test.assertTrue(truck.lockId()<0 && point.y>truck.getY()+4,"Unexpected gun point after release");
                test.runAtTickTime(15,()->{
                    test.assertTrue(contact.isAlive() && shot.isAlive() && shot.getDeltaMovement().normalize()
                            .dot(point.subtract(shot.position()).normalize())>0.99,
                            "Did not return to gun sight "+shot.position()+" / "+point);
                    shot.discard();
                    gunner.stopRiding();
                    test.succeed();
                });
            });
        });
    }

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
        var start=truck.position().add(-12,25,16);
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
                if (tick==7) {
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

    private static Pantsir crewed(GameTestHelper test,net.minecraft.server.level.ServerPlayer gunner,int height) {
        var base=test.absolutePos(new BlockPos(5,2,7)).above(height);
        for (int x=-4;x<=4;x++) for (int z=-6;z<=8;z++)
            test.getLevel().setBlock(base.offset(x,-1,z),Blocks.BEDROCK.defaultBlockState(),2);
        var truck=test.spawn(KvnMod.PANTSIR_ENTITY.get(),5,2,7);
        truck.setPos(Vec3.atBottomCenterOf(base));
        truck.setYRot(0);
        gunner.setPos(truck.position());
        test.assertTrue(gunner.startRiding(truck,true),"Gunner cannot board");
        truck.controls(gunner,new FlightControl.Crew(2,0,0,false,false,false,false,false,0,false,false));
        return truck;
    }

    private static void hold(net.minecraft.server.level.ServerLevel level,Vec3 point,boolean loaded) {
        var center=new ChunkPos(BlockPos.containing(point));
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) level.setChunkForced(center.x+x,center.z+z,loaded);
    }

    private static FlightControl.Crew acquire(net.minecraft.world.entity.Entity target,boolean power) {
        return new FlightControl.Crew(0,0,0,false,false,false,power,true,target.getId(),false,false);
    }

    private static net.minecraft.world.entity.Mob parrot(GameTestHelper test) {
        var contact=test.spawn(EntityType.PARROT,5,12,9);
        contact.setNoAi(true);
        contact.setNoGravity(true);
        return contact;
    }

    private static void seen(GameTestHelper test,Pantsir truck,net.minecraft.world.entity.Entity contact) {
        test.assertTrue(SkyRadar.visible(truck,truck.radarOrigin(1),contact),"Radar does not see the contact");
    }

    /** A building or a hill hides an aircraft even where nobody keeps the chunks loaded. */
    @GameTest(template="steps",timeoutTicks=3000,skyAccess=true)
    public static void radarHorizon(GameTestHelper test) {
        var level=test.getLevel();
        var truck=crewed(test,KvnGameTests.crewMember(test),60);
        var contact=parrot(test);
        var origin=truck.radarOrigin(1);
        var low=origin.add(0,20,2400);
        var high=origin.add(0,90,2400);
        // The line to the low position passes ten blocks above the radar here.
        var middle=BlockPos.containing(origin.add(0,10,1200));
        hold(level,low,true);
        for (int x=-12;x<=12;x++) for (int y=-4;y<=6;y++)
            level.setBlock(middle.offset(x,y,0),Blocks.STONE.defaultBlockState(),2);
        test.startSequence().thenWaitUntil(()->test.assertTrue(level.isPositionEntityTicking(BlockPos.containing(low))
                && level.getChunkSource().getChunkNow(middle.getX()>>4,middle.getZ()>>4)==null,"The wall is still loaded"))
        .thenExecute(()->contact.setPos(high)).thenWaitUntil(()->seen(test,truck,contact)).thenExecute(()->contact.setPos(low))
        .thenWaitUntil(()->test.assertTrue(SkyRadar.sight(truck,origin,SkyRadar.center(contact,1))!=SkyRadar.Sight.UNKNOWN,
                "No heights along the beam")).thenExecute(()->{
            test.assertTrue(!SkyRadar.visible(truck,origin,contact) && SkyRadar.contacts(truck).isEmpty(),"Seen through an unloaded wall");
            test.assertTrue(level.getChunkSource().getChunkNow(middle.getX()>>4,middle.getZ()>>4)==null,"The radar loaded the wall");
            // Terrain nobody has visited hides what is below it too.
            test.assertTrue(SkyRadar.sight(truck,origin,new Vec3(low.x,level.getMinBuildHeight()-900,low.z))==SkyRadar.Sight.BLOCKED,
                    "Seen through the ground");
            contact.setPos(high);
            seen(test,truck,contact);
            contact.discard();
            truck.ejectPassengers();
            hold(level,low,false);
        }).thenSucceed();
    }

    /** Steer a missile by hand while it is in view or behind a wall. */
    private static void steer(GameTestHelper test,boolean wall) {
        var level=test.getLevel();
        var gunner=KvnGameTests.crewMember(test);
        var truck=crewed(test,gunner,0);
        gunner.setYRot(0);
        gunner.setXRot(-35);
        var fired=new java.util.concurrent.atomic.AtomicReference<PantsirMissile>();
        var course=new java.util.concurrent.atomic.AtomicReference<Vec3>();
        var sky=new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,false);
        for (int i=1;i<70;i++) test.runAtTickTime(i,()->truck.controls(gunner,sky));
        test.runAtTickTime(40,()->{
            truck.controls(gunner,LAUNCH);
            fired.set(level.getEntitiesOfClass(PantsirMissile.class,truck.getBoundingBox().inflate(6)).getFirst());
        });
        test.runAtTickTime(54,()->{
            var shot=fired.get();
            course.set(shot.getDeltaMovement().normalize());
            test.assertTrue(shot.isAlive() && shot.distanceTo(truck)>40,"Missile is too close "+shot.distanceTo(truck));
            if (wall) {
                var middle=BlockPos.containing(truck.radarOrigin(1).lerp(shot.position(),0.5));
                for (int x=-8;x<=8;x++) for (int y=-8;y<=12;y++)
                    level.setBlock(middle.offset(x,y,0),Blocks.STONE.defaultBlockState(),2);
            }
        });
        test.runAtTickTime(58,()->gunner.setYRot(50));
        test.runAtTickTime(68,()->{
            var shot=fired.get();
            double turned=shot.getDeltaMovement().normalize().dot(course.get());
            test.assertTrue(shot.isAlive() && (wall ? turned>0.9999 : turned<0.999),"Missile course after the wall="+wall+": "+turned);
            shot.discard();
            gunner.stopRiding();
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=100,skyAccess=true)
    public static void pantsirManualInView(GameTestHelper test) { steer(test,false); }

    @GameTest(template="steps",timeoutTicks=100,skyAccess=true)
    public static void pantsirManualBehindWall(GameTestHelper test) { steer(test,true); }

    @GameTest(template="steps",timeoutTicks=400,skyAccess=true)
    public static void pantsirLongRange(GameTestHelper test) {
        var level=test.getLevel();
        var gunner=KvnGameTests.crewMember(test);
        // Above the structures of the other tests in the row.
        var truck=crewed(test,gunner,60);
        var contact=parrot(test);
        var far=truck.radarOrigin(1).add(6000,60,0);
        hold(level,far,true);
        test.startSequence().thenWaitUntil(()->test.assertTrue(level.isPositionEntityTicking(BlockPos.containing(far))
                && SkyRoute.ready(level,far.subtract(24,0,0),far),"Distant terrain is not loaded"))
        .thenExecute(()->contact.setPos(far)).thenWaitUntil(()->seen(test,truck,contact)).thenExecute(()->{
            truck.controls(gunner,acquire(contact,true));
            test.assertTrue(truck.lockId()==contact.getId(),"No lock at 6000 blocks");
        }).thenExecuteAfter(40,()->{
            test.assertTrue(truck.lockId()==contact.getId(),"Lock lost in clear sky");
            var middle=truck.position().add(3000,0,0);
            test.assertTrue(level.getChunkSource().getChunkNow(Mth.floor(middle.x)>>4,Mth.floor(middle.z)>>4)==null,
                    "The beam generated terrain between the radar and the contact");
            // A house in front of the aircraft.
            var wall=BlockPos.containing(far).offset(-12,0,0);
            for (int y=-4;y<=4;y++) for (int z=-4;z<=4;z++)
                level.setBlock(wall.offset(0,y,z),Blocks.STONE.defaultBlockState(),2);
        }).thenExecuteAfter(2,()->{
            test.assertTrue(truck.radarOn() && truck.lockId()<=0,"Locked through a building 6000 blocks away");
            var wall=BlockPos.containing(far).offset(-12,0,0);
            for (int y=-4;y<=4;y++) for (int z=-4;z<=4;z++)
                level.setBlock(wall.offset(0,y,z),Blocks.AIR.defaultBlockState(),2);
            test.assertTrue(SkyRadar.visible(truck,truck.radarOrigin(1),contact),"Contact is still hidden");
            contact.setPos(far.add(30,0,0));
            test.assertTrue(!SkyRadar.visible(truck,truck.radarOrigin(1),contact),"Contact outside 6024 blocks");
            contact.discard();
            hold(level,far,false);
            gunner.stopRiding();
        }).thenSucceed();
    }

    /** The missile crosses terrain nobody has visited and reaches a contact at the edge of the radar. */
    @GameTest(template="steps",timeoutTicks=500,skyAccess=true)
    public static void pantsirFarMissile(GameTestHelper test) {
        var level=test.getLevel();
        var gunner=KvnGameTests.crewMember(test);
        var truck=crewed(test,gunner,60);
        var contact=parrot(test);
        var far=truck.radarOrigin(1).add(-5900,60,0);
        hold(level,far,true);
        test.startSequence().thenWaitUntil(()->test.assertTrue(level.isPositionEntityTicking(BlockPos.containing(far)),
                "Distant terrain is not loaded")).thenExecute(()->contact.setPos(far))
        .thenWaitUntil(()->seen(test,truck,contact)).thenExecute(()->{
            truck.controls(gunner,acquire(contact,true));
            truck.controls(gunner,LAUNCH);
            test.assertTrue(truck.missiles()==11,"No launch at 5900 blocks");
        }).thenWaitUntil(()->test.assertTrue(!contact.isAlive(),"Missile has not reached the contact"))
        .thenExecute(()->{
            hold(level,far,false);
            gunner.stopRiding();
        }).thenSucceed();
    }

    /** The section walk must agree with the vanilla ray on every ray, including partial blocks. */
    @GameTest(template="steps",skyAccess=true)
    public static void radarRay(GameTestHelper test) {
        var level=test.getLevel();
        var observer=parrot(test);
        var base=test.absolutePos(new BlockPos(5,2,7)).above(60);
        var random=new java.util.Random(42);
        var placed=new java.util.ArrayList<BlockPos>();
        for (int i=0;i<700;i++) {
            var pos=base.offset(random.nextInt(40)-20,random.nextInt(40),random.nextInt(40)-20);
            placed.add(pos);
            level.setBlock(pos,(i%2==0 ? Blocks.STONE : Blocks.STONE_SLAB).defaultBlockState(),2);
        }
        int blocked=0;
        for (int i=0;i<4000;i++) {
            Vec3 from=Vec3.atCenterOf(base.offset(random.nextInt(40)-20,random.nextInt(40),random.nextInt(40)-20));
            Vec3 to=Vec3.atCenterOf(base.offset(random.nextInt(40)-20,random.nextInt(40),random.nextInt(40)-20));
            // A quarter of the rays follow an axis, straight across the section borders.
            if (i%4==0) to=new Vec3(from.x,i%8==0 ? to.y : from.y,i%8==0 ? from.z : to.z);
            else {
                from=from.add(random.nextDouble()-0.5,random.nextDouble()-0.5,random.nextDouble()-0.5);
                to=to.add(random.nextDouble()-0.5,random.nextDouble()-0.5,random.nextDouble()-0.5);
            }
            boolean clear=level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,observer))
                    .getType()==HitResult.Type.MISS;
            if (!clear) blocked++;
            test.assertTrue(SkyRadar.clearSight(observer,from,to)==clear,"Ray "+from+" -> "+to+" clear="+clear);
        }
        placed.forEach(pos->level.setBlock(pos,Blocks.AIR.defaultBlockState(),2));
        observer.discard();
        test.assertTrue(blocked>400 && blocked<3600,"Unhelpful sample, blocked="+blocked);
        test.succeed();
    }

    /** A target that leaves the beam must shake off both the lock and the missile already in flight. */
    private static void evade(GameTestHelper test,Vec3 hidden,Runnable cover,boolean returns) {
        var gunner=KvnGameTests.crewMember(test);
        var truck=crewed(test,gunner,0);
        var contact=parrot(test);
        var level=test.getLevel();
        var open=truck.position().add(0,100,140);
        hold(level,open,true);
        var fired=new java.util.concurrent.atomic.AtomicReference<PantsirMissile>();
        test.startSequence().thenWaitUntil(()->test.assertTrue(level.isPositionEntityTicking(BlockPos.containing(open)),
                "Terrain is not loaded")).thenExecute(()->contact.setPos(open)).thenExecuteAfter(5,()->{
            truck.controls(gunner,acquire(contact,true));
            test.assertTrue(truck.lockId()==contact.getId(),"Cannot lock an aircraft in the open");
            truck.controls(gunner,LAUNCH);
            fired.set(level.getEntitiesOfClass(PantsirMissile.class,truck.getBoundingBox().inflate(6)).getFirst());
        }).thenExecuteAfter(8,()->{
            test.assertTrue(fired.get().rail(1)==null,"Missile is still in the tube");
            cover.run();
            contact.setPos(truck.position().add(hidden));
        }).thenExecuteAfter(2,()->{
            test.assertTrue(truck.radarOn() && truck.lockId()<=0,"Radar kept the lock on a hidden aircraft");
            if (returns) contact.setPos(open);
        }).thenExecuteAfter(60,()->{
            test.assertTrue(contact.isAlive()!=returns,returns ? "A short gap cancelled the missile" : "Missile followed a hidden aircraft");
            if (fired.get().isAlive()) fired.get().discard();
            contact.discard();
            hold(level,open,false);
            gunner.stopRiding();
        }).thenSucceed();
    }

    @GameTest(template="steps",timeoutTicks=300,skyAccess=true)
    public static void pantsirBlindCone(GameTestHelper test) { evade(test,new Vec3(0,150,20),()->{},false); }

    @GameTest(template="steps",timeoutTicks=300,skyAccess=true)
    public static void pantsirShortGap(GameTestHelper test) { evade(test,new Vec3(0,150,20),()->{},true); }

    @GameTest(template="steps",timeoutTicks=300,skyAccess=true)
    public static void pantsirCover(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,2,7));
        evade(test,new Vec3(0,100,140),()->{
            var middle=base.offset(0,93,130);
            for (int x=-3;x<=3;x++) for (int y=-3;y<=3;y++)
                level.setBlock(middle.offset(x,y,0),Blocks.STONE.defaultBlockState(),2);
        },false);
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
                test.assertTrue(shot.isRemoved() && !target.isAlive(),"Missile failed to intercept aircraft"+
                        " at "+shot.position().subtract(truck.position())+" removed="+shot.isRemoved()+
                        " age="+shot.tickCount+" lock="+truck.lockId()+" contact="+target.position().subtract(truck.position())+
                        " alive="+target.isAlive());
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
