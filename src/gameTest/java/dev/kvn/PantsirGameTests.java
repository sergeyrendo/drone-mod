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

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public final class PantsirGameTests {
    private static final FlightControl.Crew LAUNCH=new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,false,true,false);
    private static final FlightControl.Crew PARK=new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,false,false,true);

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
            var target=test.spawn(EntityType.GHAST,5,5,20);
            target.setNoAi(true);
            target.setPos(truck.position().add(0,2.5,13));
            truck.controls(crew,new FlightControl.Crew(0,0,0,false,false,false,true,true,target.getId(),false,false));
            test.assertTrue(truck.lockId()==target.getId(),"Radar could not acquire aircraft");
            truck.controls(crew,LAUNCH);
            truck.controls(crew,LAUNCH);
            test.assertTrue(truck.missiles()==11 && truck.spent(0) && !truck.spent(6),"Tube or cooldown mismatch");
            var shots=level.getEntitiesOfClass(PantsirMissile.class,new AABB(base).inflate(6));
            test.assertTrue(shots.size()==1,"Incorrect missile count");
            var shot=shots.getFirst();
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
            test.assertTrue(truck.ammo()==SkyRanger.CAPACITY-4,"Expected one four-barrel salvo, ammo "+truck.ammo());
            truck.controls(crew,new FlightControl.Crew(0,0,0,false,true,false,false,false,0,false,false));
        });
        test.runAtTickTime(99,()->{
            test.assertTrue(truck.missiles()==12 && truck.ammo()==SkyRanger.CAPACITY,"Combined reload failed");
            crew.stopRiding();
            test.succeed();
        });
    }
}
