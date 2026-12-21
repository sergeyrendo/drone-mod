package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.function.Consumer;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class DoorGameTests {
    private static void place(ServerLevel level,BlockPos base,BlockState lower) {
        level.setBlock(base.below(),Blocks.BEDROCK.defaultBlockState(),3);
        level.setBlock(base,lower,3);
        level.setBlock(base.above(),lower.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER),3);
    }

    private static void strike(ServerLevel level,SkyRanger sky,BlockPos p,Direction side) {
        AABB shape=level.getBlockState(p).getShape(level,p).bounds().move(p);
        Vec3 dir=Vec3.atLowerCornerOf(side.getOpposite().getNormal());
        Vec3 point=shape.clip(shape.getCenter().subtract(dir),shape.getCenter()).orElseThrow();
        var hit=new BlockHitResult(point,side,p,false);
        SkySight.impact(level,sky,null,15,new SkySight.Hit(point,null,hit),dir);
    }

    @GameTest(template="steps",timeoutTicks=240)
    public static void detachedDoor(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,3,10));
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,3);
        for (int x=-4;x<=4;x++) for (int z=-2;z<=9;z++) {
            level.setBlock(base.offset(x,-1,z),Blocks.BEDROCK.defaultBlockState(),2);
            if (z==7) for (int y=0;y<5;y++) level.setBlock(base.offset(x,y,z),Blocks.BEDROCK.defaultBlockState(),2);
        }
        var oak=Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING,Direction.SOUTH);
        place(level,base,oak);
        place(level,base.east(),oak.setValue(DoorBlock.HINGE,DoorHingeSide.RIGHT));
        for (int y=0;y<3;y++) level.setBlock(base.west().above(y),Blocks.BEDROCK.defaultBlockState(),2);
        level.setBlock(base.above(2),Blocks.BEDROCK.defaultBlockState(),2);
        strike(level,sky,base.above(),Direction.NORTH);
        test.assertTrue(level.isEmptyBlock(base) && level.isEmptyBlock(base.above()),"Both door halves must detach");
        test.assertTrue(level.getBlockState(base.east()).is(Blocks.OAK_DOOR),"Second leaf was detached");
        var area=new AABB(base).inflate(9);
        var doors=level.getEntitiesOfClass(FallingDoor.class,area);
        test.assertTrue(doors.size()==1,"Expected one whole falling door, got "+doors.size());
        var panel=doors.getFirst();
        var start=panel.position();
        test.assertTrue(panel.lower()==oak && panel.upper().getValue(DoorBlock.HALF)==DoubleBlockHalf.UPPER,"Door states lost");
        test.assertTrue(panel.drops.size()==1 && panel.drops.getFirst().is(Blocks.OAK_DOOR.asItem()),"Missing or duplicate door loot");
        for (int t=1;t<=75;t++) test.runAtTickTime(t,()->{
            var bounds=panel.bodyBounds();
            test.assertTrue(bounds.minY>=base.getY()-0.035 && bounds.maxZ<=base.getZ()+7.035,"Door clipped through floor or wall "+bounds);
        });
        test.runAtTickTime(5,()->{
            test.assertTrue(panel.getZ()>start.z+0.4 && panel.bodyBounds().getZsize()>0.35,"Door did not fly and rotate");
            test.assertTrue(level.getEntitiesOfClass(ItemEntity.class,area,i->i.getItem().is(Blocks.OAK_DOOR.asItem())).isEmpty(),"Door dropped twice");
        });
        test.runAtTickTime(90,()->{
            var box=panel.bodyBounds();
            test.assertTrue(box.getYsize()<0.34 && Math.abs(box.minY-base.getY())<0.04,"Door did not land flat "+box);
            test.assertTrue(panel.settled(),"Resting door still simulating contacts");
        });
        test.runAtTickTime(186,()->{
            var items=level.getEntitiesOfClass(ItemEntity.class,area,i->i.getItem().is(Blocks.OAK_DOOR.asItem()));
            test.assertTrue(panel.isRemoved() && items.size()==1 && items.getFirst().getItem().getCount()==1,"Wrong door cleanup or drops");
            test.succeed();
        });
    }

    @GameTest(template="steps")
    public static void openIronDoor(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,4,14));
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,3);
        var iron=Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING,Direction.SOUTH)
                .setValue(DoorBlock.OPEN,true).setValue(DoorBlock.HINGE,DoorHingeSide.RIGHT);
        place(level,base,iron);
        strike(level,sky,base,Direction.WEST);
        var panels=level.getEntitiesOfClass(FallingDoor.class,new AABB(base).inflate(2));
        test.assertTrue(panels.size()==1 && panels.getFirst().lower()==iron,"Open iron door lost its state");
        var panel=panels.getFirst();
        test.assertTrue(panel.bodyBounds().getXsize()<0.2 && panel.bodyBounds().getZsize()>0.95,"Open door axes swapped");
        Vec3 start=panel.position();
        test.runAtTickTime(4,()->{
            test.assertTrue(panel.getX()>start.x+0.3,"Wrong launch direction");
            var tag=new net.minecraft.nbt.CompoundTag();
            panel.saveWithoutId(tag);
            var loaded=new FallingDoor(KvnMod.FALLING_DOOR.get(),level);
            loaded.load(tag);
            test.assertTrue(loaded.lower()==iron && loaded.position().distanceToSqr(panel.position())<0.0001
                    && loaded.drops.size()==panel.drops.size(),"Reload lost the door or its loot");
            test.succeed();
        });
    }

    @GameTest(template="steps")
    public static void shellThroughTrees(GameTestHelper test) {
        var level=test.getLevel();
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,3);
        var start=test.absolutePos(new BlockPos(5,5,5));
        Vec3 pivot=Vec3.atCenterOf(start), forward=new Vec3(0,0,1);
        level.setBlock(start.south(5),Blocks.OAK_LEAVES.defaultBlockState(),2);
        level.setBlock(start.south(6),Blocks.OAK_LOG.defaultBlockState(),2);
        level.setBlock(start.south(7),Blocks.BIRCH_LOG.defaultBlockState(),2);
        level.setBlock(start.south(10),Blocks.COBBLESTONE.defaultBlockState(),2);
        level.setBlock(start.south(13),Blocks.STONE.defaultBlockState(),2);
        var predicted=level.clip(SkyBallistics.prediction(pivot,pivot.add(0,0,15),sky));
        test.assertTrue(predicted.getBlockPos().equals(start.south(10)),"Prediction stopped in the tree");
        sky.cannon.fire(level,sky,null,pivot,forward);
        test.runAtTickTime(4,()->{
            for (int z:new int[]{5,6,7,10}) test.assertTrue(level.isEmptyBlock(start.south(z)),"Shot stopped at "+z);
            test.assertTrue(level.getBlockState(start.south(13)).is(Blocks.STONE),"Solid wall did not stop shot");
            test.succeed();
        });
    }

    @GameTest(template="steps")
    public static void shellStopsBeforeBackTree(GameTestHelper test) {
        var level=test.getLevel();
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,3);
        var start=test.absolutePos(new BlockPos(5,5,5));
        for (int i=1;i<=7;i++) level.setBlock(start.south(i),Blocks.OAK_LOG.defaultBlockState(),2);
        var behind=start.south(13);
        level.setBlock(behind,Blocks.BIRCH_LOG.defaultBlockState(),2);
        var target=test.spawn(net.minecraft.world.entity.EntityType.IRON_GOLEM,5,5,14);
        target.setNoGravity(true);
        target.setNoAi(true);
        sky.cannon.fire(level,sky,null,Vec3.atCenterOf(start),new Vec3(0,0,1));
        test.runAtTickTime(4,()->{
            for (int i=1;i<=7;i++) test.assertTrue(level.isEmptyBlock(start.south(i)),"Unbroken log "+i);
            test.assertTrue(target.getHealth()<target.getMaxHealth(),"Missed entity behind logs");
            test.assertTrue(level.getBlockState(behind).is(Blocks.BIRCH_LOG),"Broken log beyond first entity");
            test.succeed();
        });
    }

    @GameTest(template="steps")
    public static void protectedDoorAndTree(GameTestHelper test) {
        var level=test.getLevel();
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,3);
        var base=test.absolutePos(new BlockPos(5,4,12));
        var oak=Blocks.OAK_DOOR.defaultBlockState();
        place(level,base,oak);
        Consumer<ExplosionEvent.Detonate> protectTop=event->event.getAffectedBlocks().remove(base.above());
        Consumer<BlockEvent.BreakEvent> protectTree=event->{
            if (event.getPos().equals(base.north(2))) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(ExplosionEvent.Detonate.class,protectTop);
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class,protectTree);
        try {
            strike(level,sky,base,Direction.NORTH);
            test.assertTrue(level.getBlockState(base)==oak && level.getBlockState(base.above()).is(Blocks.OAK_DOOR)
                    && level.getEntitiesOfClass(FallingDoor.class,new AABB(base).inflate(2)).isEmpty(),
                    "A protected door cannot be detached through the other half");
            level.setBlock(base.north(2),Blocks.OAK_LOG.defaultBlockState(),3);
            sky.cannon.fire(level,sky,KvnGameTests.crewMember(test),Vec3.atCenterOf(base.north(4)),new Vec3(0,0,1));
            test.assertTrue(level.getBlockState(base.north(2)).is(Blocks.OAK_LOG) && level.getBlockState(base)==oak,
                    "A cancelled break must stop the shell");
        } finally {
            NeoForge.EVENT_BUS.unregister(protectTree);
            NeoForge.EVENT_BUS.unregister(protectTop);
        }
        test.succeed();
    }

    @GameTest(template="steps")
    public static void shellHardBlocks(GameTestHelper test) {
        var level=test.getLevel();
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,3);
        var p=test.absolutePos(new BlockPos(5,4,14));
        for (var block:new net.minecraft.world.level.block.Block[]{Blocks.STONE,Blocks.COBBLESTONE,
                Blocks.DEEPSLATE,Blocks.IRON_BLOCK,Blocks.ANCIENT_DEBRIS,Blocks.OBSIDIAN,Blocks.BEDROCK}) {
            level.setBlock(p,block.defaultBlockState(),3);
            strike(level,sky,p,Direction.NORTH);
            boolean immune=block==Blocks.OBSIDIAN || block==Blocks.BEDROCK;
            test.assertTrue(level.getBlockState(p).is(block)==immune,"Wrong direct-hit result for "+block);
        }
        test.succeed();
    }
}
