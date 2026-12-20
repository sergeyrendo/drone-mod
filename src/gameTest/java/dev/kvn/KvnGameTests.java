package dev.kvn;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTest;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.nbt.CompoundTag;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class KvnGameTests {
    @GameTest(template = "flight")
    public static void barrelDeflection(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(new BlockPos(6, 2, 6));
        for (int z=-4; z<=5; z++) for (int x=-2; x<=2; x++) {
            level.setBlockAndUpdate(base.offset(x,-1,z),Blocks.STONE.defaultBlockState());
        }
        var wall = base.offset(0,2,5);
        level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
        var sky = test.spawn(KvnMod.SKYRANGER_ENTITY.get(), 6, 2, 6);
        sky.setPos(Vec3.atBottomCenterOf(base).add(0.22,0,0));
        sky.setYRot(0);
        var driver = test.makeMockServerPlayerInLevel();
        driver.setPos(sky.position());
        test.assertTrue(driver.startRiding(sky,true), "Cannot seat driver");
        var buckle = new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,true);
        sky.controls(driver,buckle);
        sky.controls(driver,new FlightControl.Crew(2,0,0,false,false,false,false,false,0,false,false));
        test.assertTrue(sky.belted(1) && sky.seat(driver)==1, "Buckled driver changed seat");
        sky.controls(driver,buckle);
        test.assertTrue(!sky.belted(1), "Seat belt did not release");
        var forward = new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        for (int i=1; i<=18; i++) {
            test.runAtTickTime(i, () -> {
                sky.controls(driver,forward);
                test.assertTrue(!sky.armor().overlaps(new AABB(wall)), "Barrel inside wall at tick "+sky.tickCount);
            });
        }
        test.runAtTickTime(23, () -> {
            driver.stopRiding();
            test.assertTrue(sky.traverse(1)>1, "Barrel should turn away from wall");
            test.assertTrue(sky.getZ()<wall.getZ()-4, "Vehicle passed through wall");
            test.succeed();
        });
    }

    @GameTest(template = "flight")
    public static void blastWindows(GameTestHelper test) {
        var level = test.getLevel();
        var sky = test.spawn(KvnMod.SKYRANGER_ENTITY.get(), 3, 2, 3);
        var p = test.absolutePos(new BlockPos(7,4,7));
        level.setBlockAndUpdate(p.east(2),Blocks.GLASS_PANE.defaultBlockState());
        level.setBlockAndUpdate(p.north(2),Blocks.BLUE_STAINED_GLASS.defaultBlockState());
        level.setBlockAndUpdate(p.west(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(p.west(2),Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(p.south(4),Blocks.GLASS.defaultBlockState());
        level.explode(sky,p.getX()+0.5,p.getY()+0.5,p.getZ()+0.5,1.2f,Level.ExplosionInteraction.TNT);
        test.assertTrue(level.isEmptyBlock(p.east(2)), "Exposed pane survived");
        test.assertTrue(level.isEmptyBlock(p.north(2)), "Exposed stained glass survived");
        test.assertTrue(level.getBlockState(p.west(2)).is(Blocks.GLASS), "Shattered through stone");
        test.assertTrue(level.getBlockState(p.south(4)).is(Blocks.GLASS), "Shattered beyond radius");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void aircraft(GameTestHelper test) {
        var drone = test.spawn(KvnMod.FLYING_DRONE.get(), 2, 4, 2);
        var mavic = test.spawn(KvnMod.MAVIC_ENTITY.get(), 5, 4, 5);
        var sky = test.spawn(KvnMod.SKYRANGER_ENTITY.get(), 9, 2, 9);
        var radio = new ItemStack(KvnMod.CONTROLLER.get());
        StackData.update(radio, tag -> tag.putUUID("Drone", drone.getUUID()));
        test.assertTrue(FlightControl.paired(radio.copy(), drone), "radio link");
        test.assertTrue(!sky.armor().boxes().isEmpty(), "empty SkyArmor");
        var pos = drone.getY();
        test.assertTrue(mavic.getPickResult().is(KvnMod.MAVIC.get()), "default Mavic item");
        test.assertTrue(drone.flightVelocity(Vec3.ZERO, false).y < 0, "native gravity");
        test.runAfterDelay(3, () -> {
            test.assertTrue(drone.isAlive() && mavic.isAlive() && sky.isAlive(), "spawn failure");
            test.assertTrue(drone.getY() < pos && mavic.getY() < pos, "no motion");
            test.assertTrue(new Airframe(drone, 1).bounds().getXsize() > 0, "missing hull");
            test.succeed();
        });
    }

    @GameTest(template = "flight")
    public static void netAndPersistence(GameTestHelper test) {
        var mavic = test.spawn(KvnMod.MAVIC_ENTITY.get(), 3, 5, 3);
        mavic.catchInNet(mavic.position().add(0.25, 0, 0), new Vec3(0, 0, 0.3));
        CompoundTag saved = mavic.saveWithoutId(new CompoundTag());
        var copy = new Mavic(KvnMod.MAVIC_ENTITY.get(), test.getLevel());
        copy.load(saved);
        test.assertTrue(copy.netted() && copy.damaged(), "net state did not survive loading");
        test.assertTrue(!copy.analogVideo(), "trapped camera should not transmit");
        test.runAfterDelay(3, () -> {
            test.assertTrue(mavic.isAlive() && mavic.getDeltaMovement().y < 0, "no net tumble");
            test.succeed();
        });
    }

    @GameTest(template = "flight")
    public static void cargoAndAirframes(GameTestHelper test) {
        var mavic = test.spawn(KvnMod.MAVIC_ENTITY.get(), 4, 4, 4);
        var original = new ItemStack(KvnMod.MAVIC_PROMO.get());
        mavic.loadItem(original);
        test.assertTrue(mavic.load() == Drum.SIZE, "empty default rack");
        mavic.drum.setItem(1, new ItemStack(KvnMod.FINNED.get()));
        mavic.drum.setItem(2, new ItemStack(KvnMod.VOG.get()));
        mavic.drum.removeItem(4, 1);
        var packed = mavic.getPickResult();
        var copy = new Mavic(KvnMod.MAVIC_ENTITY.get(), test.getLevel());
        copy.loadItem(packed);
        test.assertTrue(copy.layout() == mavic.layout() && copy.load() == 4, "rack layout changed");
        test.assertTrue(copy.drum.getItem(2).is(KvnMod.VOG.get()), "lost variant in slot 2");
        var hull = new Airframe(mavic, 1);
        var first = hull.boxes().getFirst().center;
        test.assertTrue(hull.pick(mavic, first.add(0, 3, 0), first.add(0, -3, 0)) != null, "ray missed the frame");

        var hornet = test.spawn(KvnMod.HORNET_ENTITY.get(), 9, 5, 9);
        test.assertTrue(new Airframe(hornet, 1).boxes().size() == 15, "missing Hornet parts");
        test.assertTrue(hornet.flightVelocity(Vec3.ZERO, false).lengthSqr() > 0, "stationary Hornet");
        test.succeed();
    }
}
