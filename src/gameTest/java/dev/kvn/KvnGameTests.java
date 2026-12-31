package dev.kvn;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.common.util.FakePlayer;
import java.util.UUID;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTest;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.nbt.CompoundTag;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class KvnGameTests {
    // FakePlayer disables riding. Use a real seat-capable player with a local
    // packet sink. No login event or client pack sync is needed on GameTest.
    static ServerPlayer crewMember(GameTestHelper test) {
        var level=test.getLevel();
        var cookie=CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"sky-test"),false);
        var player=new ServerPlayer(level.getServer(),level,cookie.gameProfile(),cookie.clientInformation()) {
            @Override public boolean isCreative() { return true; }
        };
        player.connection=new ServerGamePacketListenerImpl(level.getServer(),new Connection(PacketFlow.SERVERBOUND),
                player,cookie) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet,PacketSendListener listener) {}
        };
        return player;
    }

    @GameTest(template="flight")
    public static void armourAcrossSection(GameTestHelper test) {
        // Pin the origin to the last half block of a section, independently
        // of the random placement of the test structures in the world.
        var sky=KvnMod.SKYRANGER_ENTITY.get().create(test.getLevel());
        sky.setPos(8.5,2,15.5);
        var lookup=new EntityLookup<SkyRanger>();
        var storage=new EntitySectionStorage<>(SkyRanger.class,chunk->Visibility.TICKING);
        var section=storage.getOrCreateSection(SectionPos.asLong(sky.blockPosition()));
        var entities=new LevelEntityGetterAdapter<>(lookup,storage);
        section.add(sky);
        lookup.add(sky);
        var hits=new java.util.ArrayList<SkyRanger>();
        var nose=new AABB(8.9,3,18.6,9.5,6,19.2);
        entities.get(nose,hits::add);
        test.assertTrue(hits.size()==1,"Nose missing across section boundary");
        hits.clear();
        entities.get(nose.inflate(2),hits::add);
        test.assertTrue(hits.size()==1,"Duplicate vehicle in ordinary section search");
        section.remove(sky);
        lookup.remove(sky);
        hits.clear();
        entities.get(nose,hits::add);
        test.assertTrue(hits.isEmpty(),"Unloaded vehicle still collidable");
        test.succeed();
    }

    @GameTest(template="flight")
    public static void walkOnArmour(GameTestHelper test) {
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),6,2,6);
        sky.setYRot(0);
        var walker=crewMember(test);
        for (double x : new double[]{-1.29,0.65,1.29}) {
            Vec3 start=sky.position().add(x,2.6,3.4);
            walker.setPos(start);
            walker.move(MoverType.SELF,new Vec3(0,-1.6,0));
            double deck=walker.getY()-sky.getY();
            test.assertTrue(deck>1.2 && deck<2.5,"No support at nose "+deck);
            // Vanilla selects the first step that improves horizontal travel.
            // A partial stride on the slope is allowed, a stall is not.
            for (int i=0;i<28 && start.z-walker.getZ()<2.15;i++)
                walker.move(MoverType.SELF,new Vec3(0,-0.08,-0.11));
            double rise=walker.getY()-sky.getY();
            test.assertTrue(start.z-walker.getZ()>=2.15 && rise>1.85 && rise<2.6,
                    "Snagged on deck at "+walker.position().subtract(sky.position())+" from "+x);
            for (int i=0;i<25 && walker.getZ()<start.z-0.08;i++)
                walker.move(MoverType.SELF,new Vec3(0,-0.08,0.11));
            test.assertTrue(walker.getZ()>start.z-0.1,"Snagged going downhill");
        }
        test.succeed();
    }

    @GameTest(template="flight")
    public static void ammoPersistence(GameTestHelper test) {
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),6,2,6);
        var data=new CompoundTag();
        data.putInt("Ammo",12);
        data.putInt("BarrelHeat",-1200);
        sky.readAdditionalSaveData(data);
        test.assertTrue(sky.canFire() && sky.ammo()==12,"Old overheat blocked the weapon or refilled the belt");
        var saved=new CompoundTag();
        sky.addAdditionalSaveData(saved);
        test.assertTrue(!saved.contains("BarrelHeat"),"Obsolete heat saved");
        sky.readAdditionalSaveData(saved);
        test.assertTrue(sky.ammo()==12,"Partially spent belt refilled");
        saved.putInt("Ammo",0);
        sky.readAdditionalSaveData(saved);
        test.assertTrue(!sky.canFire() && sky.ammo()==0,"Empty belt restored ammunition");
        test.succeed();
    }

    @GameTest(template="steps",timeoutTicks=610)
    public static void continuousFire(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,6));
        var level=test.getLevel();
        for (int x=-4;x<=4;x++) {
            for (int z=-5;z<=17;z++) level.setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
            for (int y=0;y<8;y++) level.setBlock(base.offset(x,y,14),Blocks.BEDROCK.defaultBlockState(),2);
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,6);
        sky.setPos(Vec3.atBottomCenterOf(base));
        sky.setYRot(0);
        var gunner=crewMember(test);
        gunner.setPos(sky.position());
        gunner.setYRot(0);
        gunner.setXRot(0);
        gunner.startRiding(sky,true);
        sky.controls(gunner,new FlightControl.Crew(2,0,0,false,false,false,false,false,0,false,false));
        var fire=new FlightControl.Crew(0,0,0,true,false,false,false,false,0,false,false);
        for (int i=1;i<=516;i++) test.runAtTickTime(i,()->sky.controls(gunner,fire));
        test.runAtTickTime(517,()->{
            test.assertTrue(sky.ammo()==0 && !sky.canFire(),"Stopped firing with "+sky.ammo()+" rounds");
            sky.controls(gunner,new FlightControl.Crew(0,0,0,false,true,false,false,false,0,false,false));
            test.assertTrue(sky.reload()>0 && !sky.canFire(),"Reload did not start");
        });
        test.runAtTickTime(580,()->{
            test.assertTrue(sky.ammo()==256 && sky.canFire(),"Could not fire after reload");
            gunner.stopRiding();
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=70)
    public static void fireAcrossBatches(GameTestHelper test) {
        var level=test.getLevel();
        var fire=ru.player.firesystem.fire.WorldFire.get(level);
        var first=test.absolutePos(new BlockPos(1,4,2));
        var last=first.offset(8,0,15);
        for (var pos:BlockPos.betweenClosed(first,last)) {
            level.setBlock(pos.below(),Blocks.STONE.defaultBlockState(),3);
            level.setBlock(pos,Blocks.AIR.defaultBlockState(),3);
            test.assertTrue(fire.igniteSurface(level,pos,20,(byte)0),"Could not seed batch "+pos);
        }
        test.runAtTickTime(6,()->{
            for (var pos:BlockPos.betweenClosed(first,last))
                test.assertTrue(fire.burning(pos) && fire.scorch(pos.below())>=2,"Skipped cell "+pos);
        });
        test.runAtTickTime(50,()->{
            for (var pos:BlockPos.betweenClosed(first,last))
                test.assertTrue(!fire.burning(pos) && fire.scorch(pos.below())>=3,"Unfinished cell "+pos);
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=480)
    public static void nativeFireResidue(GameTestHelper test) {
        var level=test.getLevel();
        var fire=ru.player.firesystem.fire.WorldFire.get(level);
        var pos=test.absolutePos(new BlockPos(5,5,15));
        var wet=pos.east(3);
        var surface=pos.west(3);
        for (var spot:java.util.List.of(pos,wet,surface)) {
            level.setBlock(spot.below(),Blocks.DIRT.defaultBlockState(),3);
            level.setBlock(spot,Blocks.AIR.defaultBlockState(),3);
            level.setBlock(spot.above(2),Blocks.STONE.defaultBlockState(),3);
        }
        level.setBlock(pos,Blocks.WHITE_CARPET.defaultBlockState(),3);
        level.setBlock(wet,Blocks.OAK_LOG.defaultBlockState(),3);
        test.assertTrue(fire.igniteBlock(level,pos,1),"Carpet did not catch");
        test.assertTrue(fire.igniteBlock(level,wet,1),"Log did not catch");
        test.assertTrue(fire.igniteSurface(level,surface,20,(byte)0),"Surface did not catch");
        test.assertTrue(fire.scorch(pos)>=2 && fire.scorch(pos.below())>=2
                && fire.scorch(surface.below())>=2,"Initial soot missing");
        level.setBlock(wet.above(),Blocks.WATER.defaultBlockState(),2);
        test.runAtTickTime(5,()->{
            test.assertTrue(!fire.burning(wet) && level.getBlockState(wet).is(Blocks.OAK_LOG),"Water burned a log");
            level.setBlock(wet.above(),Blocks.AIR.defaultBlockState(),3);
            test.assertTrue(fire.describe(pos).split("/")[1].equals("5"),"Expected one solver tick "+fire.describe(pos));
        });
        test.runAtTickTime(45,()->test.assertTrue(!fire.burning(surface),"Surface did not exhaust fuel"));
        test.runAtTickTime(450,()->{
            test.assertTrue(!fire.burning(pos) && level.getBlockState(pos).is(KvnMod.ASH.get()),
                    "No residue after carpet burnout "+fire.describe(pos)+" "+level.getBlockState(pos));
            test.assertTrue(fire.scorch(pos)==0 && fire.scorch(pos.below())>=2,"Stale or missing soot");
            test.assertTrue(level.getBlockState(pos).getCollisionShape(level,pos).isEmpty(),"Ash blocked movement");
            level.removeBlock(pos.below(),false);
            test.assertTrue(level.isEmptyBlock(pos),"Unsupported ash floated");
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=60)
    public static void shellIgnition(GameTestHelper test) {
        var level=test.getLevel();
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,4);
        var fire=ru.player.firesystem.fire.WorldFire.get(level);
        // GameTestServer normally disables fire. Exercise both settings
        // synchronously and restore the rule before the next world tick.
        var rule=level.getGameRules().getRule(GameRules.RULE_DOFIRETICK);
        boolean previous=rule.get();
        var wall=test.absolutePos(new BlockPos(5,4,18));
        try {
            var blocks=java.util.List.of(Blocks.OAK_PLANKS,Blocks.WHITE_WOOL,Blocks.STONE,Blocks.OAK_LOG);
            for (int i=0;i<blocks.size();i++) {
                var block=blocks.get(i);
                rule.set(i!=3,null);
                for (int x=-2;x<=2;x++) for (int y=-2;y<=2;y++)
                    level.setBlock(wall.offset(x,y,0),block.defaultBlockState(),2);
                Vec3 point=Vec3.atCenterOf(wall).relative(Direction.NORTH,0.5);
                var hit=new BlockHitResult(point,Direction.NORTH,wall,false);
                SkySight.impact(level,sky,null,i,new SkySight.Hit(point,null,hit),new Vec3(0,0,1));
                int burning=0;
                for (var pos:BlockPos.betweenClosed(wall.offset(-2,-2,0),wall.offset(2,2,0))) {
                    if (fire.burning(pos)) {
                        test.assertTrue(level.getBlockState(pos).is(block),"Fire started off the wall");
                        burning++;
                    }
                }
                test.assertTrue(burning==(i<2 ? 1 : 0),"Unexpected ignition count "+burning+" on "+block
                        +" doFireTick="+rule.get()+" after impact "+level.getBlockState(wall));
                fire.clearNear(wall,4);
            }
        } finally {
            rule.set(previous,null);
            fire.clearNear(wall,4);
        }
        test.succeed();
    }

    @GameTest(template="steps",timeoutTicks=60)
    public static void droneIgnition(GameTestHelper test) {
        var level=test.getLevel();
        var rule=level.getGameRules().getRule(GameRules.RULE_DOFIRETICK);
        boolean old=rule.get();
        var fire=ru.player.firesystem.fire.WorldFire.get(level);
        var wall=test.absolutePos(new BlockPos(5,5,15));
        var point=Vec3.atCenterOf(wall).add(0,0,-.74);
        try {
            for (int i=0;i<7;i++) {
                rule.set(i!=4,null);
                for (int x=-3;x<=3;x++) for (int y=-3;y<=3;y++) {
                    var block=wall.offset(x,y,0);
                    // A thin stone facade can lose a block in an actual blast.
                    // Check an intact second course and a non-destructive drop as well.
                    level.setBlock(block,(i==3 || i==6 ? Blocks.STONE : Blocks.OAK_PLANKS).defaultBlockState(),2);
                    level.setBlock(block.south(),(i==3 ? Blocks.STONE : Blocks.SPRUCE_LOG).defaultBlockState(),2);
                    level.setBlock(block.south(2),Blocks.SPRUCE_LOG.defaultBlockState(),2);
                }
                switch (i) {
                    case 0,3,4 -> {
                        var drone=KvnMod.FLYING_DRONE.get().create(level);
                        drone.setPos(point);
                        drone.detonate(level,0,point,null);
                    }
                    case 1 -> {
                        var swift=KvnMod.SWIFT_ENTITY.get().create(level);
                        swift.setPos(point);
                        GrenadeBurst.detonate(level,swift,null,point,Grenade.Kind.PG_7);
                    }
                    case 2 -> {
                        var wing=KvnMod.HORNET_ENTITY.get().create(level);
                        wing.setPos(point);
                        wing.detonate(level,0,point,null);
                    }
                    case 5,6 -> {
                        var grenade=KvnMod.FALLING_GRENADE.get().create(level);
                        grenade.setPos(point);
                        grenade.detonate(level,point);
                    }
                }
                int lit=0;
                for (var block:BlockPos.betweenClosed(wall.offset(-3,-3,0),wall.offset(3,3,2))) {
                    if (!fire.burning(block)) continue;
                    var state=level.getBlockState(block);
                    test.assertTrue(state.is(Blocks.OAK_PLANKS) || state.is(Blocks.SPRUCE_LOG),
                            "Non-fuel block caught fire "+state);
                    lit++;
                }
                boolean allowed=i!=3 && i!=4 && i!=6;
                test.assertTrue(allowed ? lit>0 && lit<=5 : lit==0,"Unexpected house ignition "+i+" count="+lit);
                fire.clearNear(wall,5);
            }
        } finally {
            rule.set(old,null);
            fire.clearNear(wall,5);
        }
        test.succeed();
    }

    @GameTest(template="flight")
    public static void airburstAtRange(GameTestHelper test) {
        var start=Vec3.atCenterOf(test.absolutePos(new BlockPos(6,4,6)));
        var flight=new Vec3(0,10,0);
        var last=start.add(0,1021,0);
        var end=SkyBallistics.limit(start,last,last.add(flight));
        var burst=SkyBurst.impact(test.getLevel(),17,new SkySight.Hit(end,null,null),flight);
        test.assertTrue(burst.kind()==SkyBurst.Kind.AIRBURST && burst.round()==17
                && Math.abs(burst.point().distanceTo(start)-1024)<1e-6,"Missing full-range airburst");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void wrenchPickup(GameTestHelper test) {
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),6,2,6);
        var player=crewMember(test);
        player.setPos(sky.position().add(0,0,-5));
        player.setYRot(0);
        player.setXRot(0);
        var hand=InteractionHand.MAIN_HAND;
        player.setShiftKeyDown(true);
        test.assertTrue(sky.interact(player,hand)==InteractionResult.PASS && sky.isAlive(),
                "Crouching with an empty hand picked up the vehicle");
        player.setShiftKeyDown(false);
        player.setItemInHand(hand,new ItemStack(KvnMod.WRENCH.get()));
        var rider=crewMember(test);
        test.assertTrue(rider.startRiding(sky,true),"Missing passenger");
        sky.interact(player,hand);
        test.assertTrue(sky.isAlive() && sky.isVehicle(),"Packed with passenger");
        rider.stopRiding();
        var inventory=player.getInventory();
        for (int i=1;i<inventory.items.size();i++) inventory.setItem(i,new ItemStack(Blocks.STONE));
        sky.interact(player,hand);
        test.assertTrue(sky.isAlive(),"Lost vehicle with full inventory");
        inventory.setItem(1,ItemStack.EMPTY);
        test.assertTrue(sky.interact(player,hand).consumesAction() && sky.isRemoved(),"Wrench did not pack vehicle");
        var packed=inventory.getItem(1);
        test.assertTrue(player.getMainHandItem().is(KvnMod.WRENCH.get()) && packed.is(KvnMod.SKYRANGER.get())
                && StackData.read(packed).getInt("Ammo")==sky.ammo(),"Missing wrench or vehicle state");
        test.succeed();
    }

    @GameTest(template = "flight", timeoutTicks = 100)
    public static void hatchEntry(GameTestHelper test) {
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),6,2,6);
        var player=crewMember(test);
        Vec3 rear=sky.position().add(0,0,-5);
        player.setPos(rear);
        player.setYRot(0);
        player.setXRot(0);
        var hit=sky.access(player);
        test.assertTrue(hit!=null && hit.lid()==0 && hit.seat()==0,"Expected rear armour");
        test.assertTrue(sky.interact(player,InteractionHand.MAIN_HAND)==InteractionResult.PASS
                && player.position().equals(rear) && !player.isPassenger(),"Hull click moved the player");

        Vec3 lid=sky.armor().boxes().stream().filter(b -> b.index==24).findFirst().orElseThrow().center;
        player.setPos(lid.add(0,0.45,0));
        player.setXRot(90);
        test.assertTrue(sky.interact(player,InteractionHand.MAIN_HAND).consumesAction()
                && !player.isPassenger(),"Lid click should only open the hatch");
        test.runAtTickTime(SkyArmor.duration(1)+3,()->{
            player.setPos(lid.x,sky.getY()+2.55,lid.z);
            player.setXRot(90);
            sky.interact(player,InteractionHand.MAIN_HAND);
            test.assertTrue(sky.seat(player)==1 && player.getVehicle()==sky,"Cannot sit through open hatch");
            player.stopRiding();
            test.succeed();
        });
    }

    @GameTest(template = "steps", timeoutTicks = 200)
    public static void spacedSteps(GameTestHelper test) { climb(test,3); }

    @GameTest(template = "steps", timeoutTicks = 200)
    public static void steepSteps(GameTestHelper test) { climb(test,2); }

    @GameTest(template="steps",timeoutTicks=240,skyAccess=true)
    public static void oakStairs(GameTestHelper test) { continuousRamp(test,true); }

    @GameTest(template="steps",timeoutTicks=240,skyAccess=true)
    public static void dirtStairs(GameTestHelper test) { continuousRamp(test,false); }

    // One rise per block, with no gap for the nose between consecutive risers.
    private static void continuousRamp(GameTestHelper test, boolean stairs) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,2,5));
        var step=Blocks.OAK_STAIRS.defaultBlockState().setValue(
                net.minecraft.world.level.block.StairBlock.FACING,net.minecraft.core.Direction.SOUTH);
        for (int z=-5;z<=20;z++) for (int x=-4;x<=4;x++) {
            level.setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
            if (z>=5) level.setBlock(base.offset(x,Math.min(z-5,5),z),
                    stairs && z<=10 ? step : Blocks.DIRT.defaultBlockState(),2);
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,5);
        sky.setPos(Vec3.atBottomCenterOf(base));
        sky.setYRot(0);
        var driver=crewMember(test);
        driver.setPos(sky.position());
        test.assertTrue(driver.startRiding(sky,true),"No driver");
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        for (int i=1;i<230;i++) test.runAtTickTime(i,()->{
            sky.controls(driver,forward);
            double z=sky.getZ()-base.getZ(), y=sky.getY()-base.getY();
            test.assertTrue(y>=-0.35 && y<7.5 && sky.armor().hullUp().y>0.54,"Unstable on ramp "+z+", "+y);
            if (z>14 && y>5.6 && sky.onGround()) {
                driver.stopRiding();
                test.succeed();
            }
        });
        test.runAtTickTime(230,()->test.fail("Stopped on ramp "+sky.position().subtract(Vec3.atBottomCenterOf(base))+" up="+sky.armor().hullUp()));
    }

    @GameTest(template="steps",timeoutTicks=130,skyAccess=true)
    public static void waterEntry(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,10,12));
        for (int x=-4;x<=4;x++) for (int z=-6;z<=6;z++) {
            for (int y=-9;y<0;y++) level.setBlock(base.offset(x,y,z),Blocks.WATER.defaultBlockState(),2);
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,10,12);
        sky.setPos(Vec3.atBottomCenterOf(base).add(0,24,0));
        sky.setYRot(0);
        for (int i=1;i<=105;i++) test.runAtTickTime(i,()->{
            double y=sky.getY()-base.getY();
            test.assertTrue(y>-2.35,"Sank at "+y);
        });
        test.runAtTickTime(106,()->{
            double y=sky.getY()-base.getY();
            test.assertTrue(y < -1.1 && y > -1.65 && !sky.onGround(),"Water drop height "+y);
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=210)
    public static void tankPush(GameTestHelper test) { pushToWall(test,false); }

    @GameTest(template="steps",timeoutTicks=210)
    public static void broadsidePush(GameTestHelper test) { pushToWall(test,true); }

    @GameTest(template="steps",timeoutTicks=50)
    public static void pushAcrossChunk(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,0));
        int seam=(base.getZ()+21)&~15;
        int direction=seam-base.getZ()>=12 ? 1 : -1;
        for (int x=-4;x<=4;x++) for (int z=0;z<27;z++)
            test.getLevel().setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        var first=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,6);
        var second=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,16);
        double parked=seam+0.05*direction;
        first.setPos(base.getX()+0.5,base.getY(),parked-8.18*direction);
        second.setPos(base.getX()+0.5,base.getY(),parked);
        first.setYRot(direction>0 ? 0 : 180);
        second.setYRot(first.getYRot());
        var driver=crewMember(test);
        driver.setPos(first.position());
        driver.startRiding(first,true);
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        for (int i=1;i<43;i++) test.runAtTickTime(i,()->{
            first.controls(driver,forward);
            double gap=direction*(second.getZ()-first.getZ());
            test.assertTrue(gap>7.4,"Lost adjacent vehicle across chunk, gap="+gap);
            if ((second.getZ()-parked)*direction>0.28) test.succeed();
        });
        test.runAtTickTime(44,()->test.fail("No cross-chunk push, direction="+direction));
    }

    private static void pushToWall(GameTestHelper test,boolean sideways) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,2,5));
        for (int x=-4;x<=4;x++) for (int z=-5;z<=20;z++) {
            level.setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
            if (z==19) for (int y=0;y<3;y++) level.setBlock(base.offset(x,y,z),Blocks.STONE.defaultBlockState(),2);
        }
        var first=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,5);
        var second=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,15);
        first.setPos(Vec3.atBottomCenterOf(base));
        second.setPos(first.position().add(0,0,10));
        first.setYRot(0);
        second.setYRot(sideways?90:0);
        var driver=crewMember(test);
        driver.setPos(first.position());
        driver.startRiding(first,true);
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        for (int i=1;i<=180;i++) test.runAtTickTime(i,()->{
            first.controls(driver,forward);
            double gap=second.getZ()-first.getZ();
            test.assertTrue(gap>(sideways?5.48:7.4) && second.getZ()-base.getZ()<(sideways?17.32:15.35),
                    "Tanks went through one another or wall "+gap);
        });
        test.runAtTickTime(181,()->{
            double z=second.getZ()-base.getZ();
            test.assertTrue(z>(sideways?16.6:14.5),"No push at "+z+" leading tank, follower "+(first.getZ()-base.getZ()));
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=145,skyAccess=true)
    public static void sideLedge(GameTestHelper test) { sideDrop(test,1,0); }

    @GameTest(template="steps",timeoutTicks=190,skyAccess=true)
    public static void rollIntoWater(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,8,17));
        var level=test.getLevel();
        for (int x=-5;x<=5;x++) for (int z=-17;z<=8;z++) {
            for (int y=-7;y<0;y++) level.setBlock(base.offset(x,y,z),Blocks.WATER.defaultBlockState(),2);
            if (z>0) level.setBlock(base.offset(x,5,z),Blocks.STONE.defaultBlockState(),2);
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,8,17);
        sky.setPos(Vec3.atBottomCenterOf(base).add(0,6,0));
        sky.setYRot(-90);
        double[] minUp={1};
        for (int i=1;i<170;i++) test.runAtTickTime(i,()->{
            double up=sky.armor().hullUp().y;
            minUp[0]=Math.min(minUp[0],up);
            test.assertTrue(sky.getY()+1.65*up>base.getY()-0.65,"Sank during roll "+sky.position().subtract(Vec3.atBottomCenterOf(base)));
        });
        test.runAtTickTime(170,()->{
            double y=sky.getY()-base.getY();
            test.assertTrue(minUp[0]<0.6 && y < -1.05 && y > -1.65 && sky.armor().hullUp().y>0.98 && !sky.onGround(),
                    "Failed to float after rolling: "+y+" up="+sky.armor().hullUp()+" low="+minUp[0]);
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=145,skyAccess=true)
    public static void hardLanding(GameTestHelper test) { sideDrop(test,-1,12); }

    private static void sideDrop(GameTestHelper test,int sign,int fall) {
        var level=test.getLevel();
        int start=sign>0?17:8;
        var base=test.absolutePos(new BlockPos(5,2,start));
        for (int x=-5;x<=5;x++) for (int z=-start;z<26-start;z++) {
            level.setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
            if (sign*z>0) for (int y=0;y<4;y++)
                level.setBlock(base.offset(x,y,z),Blocks.STONE.defaultBlockState(),2);
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,6,start);
        sky.setPos(Vec3.atBottomCenterOf(base).add(0,4+fall,0));
        sky.setYRot(-90);
        double[] lowest={1};
        Vec3[] rest={null};
        var underground=new AABB(base.getX()-5,base.getY()-1,base.getZ()-start,
                base.getX()+6,base.getY()-0.035,base.getZ()+26-start);
        for (int i=1;i<=135;i++) test.runAtTickTime(i,()->{
            var up=sky.armor().hullUp();
            if (sky.tickCount%10==0) System.out.printf("Ledge fall=%d tick=%d y=%.5f up=%.5f speed=%.5f on=%b%n",
                    fall,sky.tickCount,sky.getY()-base.getY(),up.y,sky.getDeltaMovement().length()*20,sky.onGround());
            lowest[0]=Math.min(lowest[0],up.y);
            test.assertTrue(sky.getY()>=base.getY()-0.5 && !sky.armor().overlaps(underground),"Fell through ground at "+sky.position());
        });
        test.runAtTickTime(110,()->rest[0]=sky.position());
        test.runAtTickTime(136,()->{
            var up=sky.armor().hullUp();
            test.assertTrue(lowest[0]<(fall>0 ? -0.3 : 0.25) && up.y<0.4,
                    "No rollover: "+lowest[0]+" up="+up+" xyz="+sky.position().subtract(Vec3.atBottomCenterOf(base)));
            test.assertTrue(sky.onGround() && rest[0].distanceTo(sky.position())<0.001,"Still moving after rollover "+sky.position().subtract(Vec3.atBottomCenterOf(base))+" up="+up+" v="+sky.getDeltaMovement());
            var data=new CompoundTag();
            sky.addAdditionalSaveData(data);
            sky.readAdditionalSaveData(data);
            test.assertTrue(sky.armor().hullUp().distanceTo(up)<0.002,"Lost rollover on reload");
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=195,skyAccess=true)
    public static void roofLanding(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,12));
        for (int x=-5;x<=5;x++) for (int z=-10;z<=10;z++)
            test.getLevel().setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,12);
        sky.setYRot(0);
        sky.setPos(Vec3.atBottomCenterOf(base).add(0,6,0));
        var data=new CompoundTag();
        sky.addAdditionalSaveData(data);
        data.putDouble("Roll",Math.PI);
        sky.readAdditionalSaveData(data);
        var rest=new Vec3[1];
        var first=new int[]{-1};
        for (int t=1;t<180;t++) test.runAtTickTime(t,()->{
            if (sky.onGround() && first[0]<0) first[0]=sky.tickCount;
            test.assertTrue(sky.armor().bounds().minY>=base.getY()-.04,"Roof through ground");
        });
        test.runAtTickTime(154,()->rest[0]=sky.position());
        test.runAtTickTime(180,()->{
            var up=sky.armor().hullUp();
            System.out.println("Roof first contact tick="+first[0]+" up="+up+" drift="+sky.position().distanceTo(rest[0]));
            test.assertTrue(first[0]>0 && sky.onGround() && up.y<-.35
                    && rest[0].distanceTo(sky.position())<.001,"Unstable roof "+up+" at "+sky.position());
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=90,skyAccess=true)
    public static void flatLanding(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,12));
        for (int x=-4;x<=4;x++) for (int z=-6;z<=6;z++)
            test.getLevel().setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,12);
        sky.setPos(Vec3.atBottomCenterOf(base).add(0,22,0));
        sky.setYRot(0);
        test.runAtTickTime(80,()->{
            test.assertTrue(sky.armor().hullUp().y>0.999 && sky.onGround() && Math.abs(sky.getY()-base.getY())<0.04,
                    "Unexpected rollover on level ground");
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=185,skyAccess=true)
    public static void cliffIntoWater(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,7,4));
        for (int x=-4;x<=4;x++) for (int z=-4;z<=22;z++) {
            if (z<6) level.setBlock(base.offset(x,10,z),Blocks.STONE.defaultBlockState(),2);
            for (int y=-6;y<0;y++) level.setBlock(base.offset(x,y,z),Blocks.WATER.defaultBlockState(),2);
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,7,4);
        sky.setPos(Vec3.atBottomCenterOf(base).add(0,11,0));
        sky.setYRot(0);
        var driver=crewMember(test);
        driver.setPos(sky.position());
        driver.startRiding(sky,true);
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        for (int i=1;i<=165;i++) test.runAtTickTime(i,()->{
            if (sky.getY()>base.getY()+3) sky.controls(driver,forward);
            double y=sky.getY()-base.getY();
            test.assertTrue(y>-2.35 && sky.armor().hullUp().y>0.58,"Sank at "+y+", "+(sky.getZ()-base.getZ())+" up="+sky.armor().hullUp());
        });
        test.runAtTickTime(166,()->{
            double y=sky.getY()-base.getY();
            test.assertTrue(y < -1.05 && y > -1.65 && !sky.onGround(),"After cliff at "+sky.position().subtract(Vec3.atBottomCenterOf(base)));
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=245)
    public static void swimAcrossChannel(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,5,4));
        for (int z=-4;z<=22;z++) for (int x=-4;x<=4;x++) {
            boolean pool=z>=4 && z<15 && Math.abs(x)<4;
            for (int y=-5;y<0;y++)
                level.setBlock(base.offset(x,y,z),(pool && y>-5 ? Blocks.WATER : Blocks.STONE).defaultBlockState(),2);
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,5,4);
        sky.setPos(Vec3.atBottomCenterOf(base));
        sky.setYRot(0);
        var driver=crewMember(test);
        driver.setPos(sky.position());
        test.assertTrue(driver.startRiding(sky,true),"Driver missing");
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        int[] rest={0};
        for (int i=1;i<=235;i++) test.runAtTickTime(i,()->{
            double z=sky.getZ()-base.getZ(), y=sky.getY()-base.getY();
            test.assertTrue(driver.getVehicle()==sky && y>-2.0,"Crew submerged or detached at "+z+", "+y);
            if (z>4.9 && rest[0]<62) {
                if (++rest[0]==62) test.assertTrue(y < -1.1 && y > -1.65 && !sky.onGround(),
                        "Hull should float at rest, height "+y+" at "+z);
            } else sky.controls(driver,forward);
            if (z>18.25 && Math.abs(y)<0.35 && sky.onGround() && rest[0]==62) {
                driver.stopRiding();
                test.succeed();
            }
        });
        test.runAtTickTime(236,()->test.fail("Did not leave channel at "+sky.position().subtract(Vec3.atBottomCenterOf(base))));
    }

    private static void climb(GameTestHelper test, int spacing) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,2,5));
        int top=5+2*spacing;
        for (int z=-5; z<=top+9; z++) for (int x=-3; x<=3; x++) {
            level.setBlockAndUpdate(base.offset(x,-1,z),Blocks.STONE.defaultBlockState());
            int height=z==5 ? 1 : z==5+spacing ? 2 : z>=top ? 3 : 0;
            for (int y=0;y<height;y++) level.setBlockAndUpdate(base.offset(x,y,z),Blocks.OAK_WOOD.defaultBlockState());
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,5);
        sky.setPos(Vec3.atBottomCenterOf(base));
        sky.setYRot(0);
        var driver=crewMember(test);
        driver.setPos(sky.position());
        test.assertTrue(driver.startRiding(sky,true),"No driver");
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        for (int i=1;i<190;i++) test.runAtTickTime(i,()->{
            if (spacing==2 && sky.tickCount>=24 && sky.tickCount<58) return;
            sky.controls(driver,forward);
            double z=sky.getZ()-base.getZ(), y=sky.getY()-base.getY();
            if (z>top+2 && y>2.6) {
                driver.stopRiding();
                test.succeed();
            }
        });
    }

    @GameTest(template="steps",timeoutTicks=145,skyAccess=true)
    public static void skyParkingBrake(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,6));
        for (int x=-4;x<=4;x++) for (int z=-5;z<=18;z++)
            test.getLevel().setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,6);
        sky.setPos(Vec3.atBottomCenterOf(base));
        sky.setYRot(0);
        var driver=crewMember(test);
        var gunner=crewMember(test);
        driver.setPos(sky.position());
        gunner.setPos(sky.position());
        test.assertTrue(driver.startRiding(sky,true) && gunner.startRiding(sky,true),"Parking crew");
        var toggle=new FlightControl.Crew(0,0,0,false,false,false,false,false,0,false,false,false,true);
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        var pivot=new FlightControl.Crew(0,1,1,false,false,false,false,false,0,false,false);
        Vec3[] stopped=new Vec3[1];
        for (int i=1;i<32;i++) test.runAtTickTime(i,()->sky.controls(driver,forward));
        test.runAtTickTime(32,()->{
            test.assertTrue(sky.speedKmh()>8,"Failed to accelerate");
            sky.controls(gunner,toggle);
            test.assertTrue(!sky.parkingBrake(),"Gunner toggled brake");
            sky.controls(driver,toggle);
            test.assertTrue(sky.parkingBrake(),"Driver brake not latched");
        });
        for (int i=33;i<88;i++) test.runAtTickTime(i,()->sky.controls(driver,pivot));
        test.runAtTickTime(70,()->{
            test.assertTrue(sky.speedKmh()==0 && sky.parkingBrake(),"Brake did not stop");
            stopped[0]=sky.position();
        });
        test.runAtTickTime(88,()->{
            test.assertTrue(sky.position().distanceTo(stopped[0])<.03 && Math.abs(sky.getYRot())<1,"Moved while parked");
            var tag=new CompoundTag();
            sky.addAdditionalSaveData(tag);
            sky.controls(driver,toggle);
            test.assertTrue(!sky.parkingBrake(),"Brake release");
            sky.readAdditionalSaveData(tag);
            test.assertTrue(sky.parkingBrake(),"Lost parking brake on reload");
            sky.controls(driver,toggle);
        });
        for (int i=89;i<118;i++) test.runAtTickTime(i,()->sky.controls(driver,forward));
        test.runAtTickTime(118,()->{
            test.assertTrue(!sky.parkingBrake() && sky.getZ()>stopped[0].z+1,"Brake stuck after release");
            test.succeed();
        });
    }

    @GameTest(template="steps",timeoutTicks=155,skyAccess=true)
    public static void skyGlancingWall(GameTestHelper test) {
        var base=test.absolutePos(new BlockPos(5,2,6));
        for (int x=-4;x<=4;x++) for (int z=-5;z<=19;z++) {
            test.getLevel().setBlock(base.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
            if (x==3) for (int y=0;y<4;y++)
                test.getLevel().setBlock(base.offset(x,y,z),Blocks.STONE.defaultBlockState(),2);
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,6);
        sky.setPos(Vec3.atBottomCenterOf(base));
        sky.setYRot(-6);
        var driver=crewMember(test);
        driver.setPos(sky.position());
        driver.startRiding(sky,true);
        var wall=new AABB(base.getX()+3.005,base.getY()+1,base.getZ()-5,
                base.getX()+4,base.getY()+4,base.getZ()+20);
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        for (int i=1;i<140;i++) test.runAtTickTime(i,()->{
            sky.controls(driver,forward);
            test.assertTrue(!sky.armor().overlaps(wall),"Corner entered wall");
            if (sky.getZ()-base.getZ()>12) test.succeed();
        });
        test.runAtTickTime(140,()->test.fail("Stuck on wall "+sky.position().subtract(Vec3.atBottomCenterOf(base))));
    }

    @GameTest(template="steps",timeoutTicks=100)
    public static void solidWall(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,2,6));
        for (int x=-3;x<=3;x++) for(int z=-5;z<=8;z++) {
            level.setBlockAndUpdate(base.offset(x,-1,z),Blocks.STONE.defaultBlockState());
            if (z==6) for (int y=0;y<2;y++)
                level.setBlockAndUpdate(base.offset(x,y,z),Blocks.STONE.defaultBlockState());
        }
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,6);
        sky.setPos(Vec3.atBottomCenterOf(base));
        sky.setYRot(0);
        var driver=crewMember(test);
        driver.setPos(sky.position());
        driver.startRiding(sky,true);
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        for (int i=1;i<=65;i++) test.runAtTickTime(i,()->sky.controls(driver,forward));
        test.runAtTickTime(66,()->{
            double z=sky.getZ()-base.getZ();
            test.assertTrue(z>1.8 && z<2.35 && sky.getY()<base.getY()+0.2,"Did not stop at the actual nose: "+z);
            test.succeed();
        });
    }

    @GameTest(template="steps", timeoutTicks=90)
    public static void mobContact(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(5,2,6));
        for (int x=-4;x<=4;x++) for (int z=-5;z<=16;z++)
            level.setBlockAndUpdate(base.offset(x,-1,z),Blocks.STONE.defaultBlockState());
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),5,2,6);
        sky.setPos(Vec3.atBottomCenterOf(base));
        sky.setYRot(0);
        var pig=test.spawn(EntityType.PIG,8,2,6);
        pig.setNoAi(true);
        var slime=test.spawn(EntityType.SLIME,5,2,11);
        slime.setSize(2,true);
        slime.setNoAi(true);
        // Measure displacement independently of Voxel Trauma's run-over
        // damage. A dead slime stops participating in collision resolution.
        slime.setInvulnerable(true);
        var driver=crewMember(test);
        driver.setPos(sky.position());
        driver.startRiding(sky,true);
        var forward=new FlightControl.Crew(0,1,0,false,false,false,false,false,0,false,false);
        test.runAtTickTime(3,()->{
            pig.move(MoverType.SELF,new Vec3(-2.5,0,0));
            test.assertTrue(pig.getX()-sky.getX()>2 && !sky.armor().overlaps(pig.getBoundingBox().deflate(1e-5)),
                    "Mob walked through side armour");
        });
        for (int i=4;i<=37;i++) test.runAtTickTime(i,()->sky.controls(driver,forward));
        test.runAtTickTime(38,()->{
            test.assertTrue(sky.getZ()>base.getZ()+2,"Driver did not reach the slime");
            test.assertTrue(slime.isAlive() && slime.getZ()>base.getZ()+5.5
                            && !sky.armor().overlaps(slime.getBoundingBox().deflate(1e-5)),
                    "Moving hull passed through slime, relative hull "+(sky.getZ()-base.getZ())
                            +", slime "+slime.position().subtract(Vec3.atBottomCenterOf(base))+", alive "+slime.isAlive());
            test.succeed();
        });
    }

    @GameTest(template = "flight", skyAccess = true)
    public static void longRangeRadar(GameTestHelper test) {
        var level=test.getLevel();
        var sky=test.spawn(KvnMod.SKYRANGER_ENTITY.get(),6,2,6);
        var player=crewMember(test);
        player.setPos(sky.position());
        player.startRiding(sky,true);
        sky.controls(player,new FlightControl.Crew(2,0,0,false,false,false,false,false,0,false,false));
        var target=test.spawn(EntityType.GHAST,6,7,6);
        target.setNoAi(true);
        var origin=sky.radarOrigin(1);
        target.setPos(origin.add(0,1023-target.getBbHeight()/2,0));
        test.assertTrue(SkyRadar.visible(sky,origin,target),"Distant target obscured");
        sky.controls(player,new FlightControl.Crew(0,0,0,false,false,false,true,true,target.getId(),false,false));
        player.stopRiding();
        test.assertTrue(sky.lockId()==target.getId(),"No lock at 1023 blocks");
        target.setPos(origin.add(0,1025-target.getBbHeight()/2,0));
        test.assertTrue(!SkyRadar.visible(sky,origin,target),"Contact outside 1024 blocks");
        target.discard();
        test.succeed();
    }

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
        var driver = crewMember(test);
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
        level.setBlockAndUpdate(p.north(6),Blocks.GLASS.defaultBlockState());
        var mob=test.spawn(EntityType.PIG,7,4,10);
        mob.setPos(Vec3.atCenterOf(p).add(0,0,3));
        level.explode(sky,p.getX()+0.5,p.getY()+0.5,p.getZ()+0.5,1.2f,Level.ExplosionInteraction.TNT);
        test.assertTrue(mob.getDeltaMovement().z>0.05,"No pressure impulse outside damage radius");
        test.assertTrue(level.isEmptyBlock(p.east(2)), "Exposed pane survived");
        test.assertTrue(level.isEmptyBlock(p.north(2)), "Exposed stained glass survived");
        test.assertTrue(level.getBlockState(p.west(2)).is(Blocks.GLASS), "Shattered through stone");
        test.assertTrue(level.isEmptyBlock(p.south(4)), "Nearby window survived");
        test.assertTrue(!level.isEmptyBlock(p.north(6)), "Shattered beyond radius");
        test.succeed();
    }

    private static void strikeBlade(GameTestHelper test, Mavic craft, int index) {
        var blade = new Airframe(craft, 1).boxes().stream()
                .filter(box -> box.part == OrientedBox.Part.BLADE && box.index == index).findFirst().orElseThrow();
        var shot = new net.minecraft.world.entity.projectile.Snowball(
                net.minecraft.world.entity.EntityType.SNOWBALL, test.getLevel());
        var normal = OrientedBox.rotate(craft.orientation(1), new Vec3(0, .08, 0));
        shot.setPos(blade.center.add(normal));
        shot.setDeltaMovement(normal.scale(-2));
        craft.hurt(test.getLevel().damageSources().thrown(shot, null), 1);
        test.assertTrue(craft.brokenRotor(index), "Missed blade " + index);
    }

    @GameTest(template = "flight")
    public static void mavicDamagedRotor(GameTestHelper test) {
        var level = test.getLevel();
        var pilot = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "mavic-test"));
        for (int i = 0; i < 4; i++) {
            var craft = test.spawn(KvnMod.MAVIC_ENTITY.get(), 6, 6, 6);
            craft.setYRot(0);
            pilot.moveTo(craft.getX(), craft.getY() - 3, craft.getZ(), 0, 0);
            var rc = new ItemStack(KvnMod.RC_PRO.get());
            StackData.update(rc, tag -> tag.putUUID("Drone", craft.getUUID()));
            pilot.setItemInHand(InteractionHand.MAIN_HAND, rc);
            FlightControl.activate(pilot, rc, craft);
            var neutral = new FlightControl.Keys(false, false, 0, 0, 0, 0, 0, false);
            for (int tick = 0; tick < 12; tick++) {
                craft.input(pilot, neutral);
                craft.tick();
            }
            var velocity = craft.getDeltaMovement();
            var camera = craft.cameraOrientation(1);
            var r = Airframe.rotor(craft, i);
            Vec3 side = new Vec3(r.x(), 0, r.z()).normalize();
            double before = OrientedBox.rotate(craft.orientation(1), side).y;
            strikeBlade(test, craft, i);
            test.assertTrue(craft.damaged() && !craft.lostControl() && craft.power() > 0
                    && craft.getDeltaMovement().equals(velocity), "One blade stalled the motors or kicked the craft");
            test.assertTrue(Airframe.bladeScale(craft, i) > 0 && Airframe.bladeScale(craft, i) < 1,
                    "Chipped blades should still turn with shorter tips");
            for (int tick = 0; tick < 3; tick++) {
                craft.input(pilot, neutral);
                craft.tick();
            }
            var telemetry = craft.telemetry();
            int other = i ^ 1;
            double thrustPerRpmSquared = telemetry[16 + i] / Math.pow(telemetry[12 + i], 2);
            double intact = telemetry[16 + other] / Math.pow(telemetry[12 + other], 2);
            test.assertTrue(thrustPerRpmSquared > 0 && thrustPerRpmSquared < intact * .8,
                    "Damaged rotor did not lose efficiency");
            test.assertTrue(OrientedBox.rotate(craft.orientation(1), side).y < before,
                    "Body did not bank towards the damaged rotor " + i);
            test.assertTrue(Math.abs(camera.dot(craft.cameraOrientation(1))) > .9999,
                    "Gimbal did not compensate the initial bank");
            test.assertTrue(craft.controlledBy(pilot), "Lost RC link after blade hit");
            var copy = new Mavic(KvnMod.MAVIC_ENTITY.get(), level);
            copy.load(craft.saveWithoutId(new CompoundTag()));
            test.assertTrue(copy.brokenRotor(i) && Math.abs(copy.orientation(1).dot(craft.orientation(1))) > .99999
                    && copy.telemetry()[12 + i] == telemetry[12 + i], "Lost damage, attitude or RPM while loading");
            var counter = new FlightControl.Keys(false, false, -(int)Math.signum(r.z()),
                    (int)Math.signum(r.x()), 0, 0, 1, false);
            double initialClimb = craft.getDeltaMovement().y;
            for (int tick = 0; tick < 6; tick++) {
                craft.input(pilot, counter);
                craft.tick();
            }
            test.assertTrue(craft.getDeltaMovement().y > initialClimb,
                    "Pilot lost partial lift control after damage to rotor " + i);
            strikeBlade(test, craft, i ^ 1);
            test.assertTrue(craft.lostControl() && craft.power() == 0, "Two rotor failures still allow steering");
            craft.discard();
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void disposableChipa(GameTestHelper test) {
        var level = test.getLevel();
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "chipa-test"));
        player.getAbilities().instabuild = false;
        var stack = new ItemStack(KvnMod.CHIPA.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var gun = stack.getItem();
        gun.inventoryTick(stack, level, player, 0, true);
        Chipa.handle(player, Chipa.Action.FIRE);
        test.assertTrue(Chipa.shotTicks(stack, level, 0) < 0, "Fired with the safety pin in");
        StackData.update(stack, tag -> tag.putLong("PinStart", level.getGameTime() - Chipa.PIN_TICKS));
        Chipa.handle(player, Chipa.Action.FIRE);
        test.assertTrue(Chipa.shotTicks(stack, level, 0) == 0, "Built-in net failed to fire");
        player.getCooldowns().removeCooldown(gun);
        StackData.update(stack, tag -> tag.putLong("SpentAt", level.getGameTime() - Chipa.RECOIL_TICKS));
        Chipa.handle(player, Chipa.Action.FIRE);
        gun.inventoryTick(stack, level, player, 0, true);
        test.assertTrue(stack.isEmpty(), "Spent net gun was reused");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void launcherGroundPlacement(GameTestHelper test) {
        var level=test.getLevel();
        var base=test.absolutePos(new BlockPos(7,1,7));
        var player=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"launcher-test"));
        var hand=InteractionHand.MAIN_HAND;
        player.getAbilities().instabuild=false;
        var area=new AABB(base).inflate(3);
        for (var floor:java.util.List.of(Blocks.GRASS_BLOCK,Blocks.DIRT_PATH,Blocks.STONE_SLAB)) {
            var state=floor.defaultBlockState();
            for (int x=-3;x<=3;x++) for (int z=-3;z<=3;z++) level.setBlock(base.offset(x,0,z),state,2);
            double height=state.getCollisionShape(level,base).max(Direction.Axis.Y);
            var top=Vec3.atBottomCenterOf(base).add(0,height,0);
            var click=new BlockHitResult(top,Direction.UP,base,false);
            for (var dir:Direction.Plane.HORIZONTAL) {
                var feet=top.relative(dir.getOpposite(),3.5);
                player.moveTo(feet.x,feet.y,feet.z,dir.toYRot(),30);
                player.setItemInHand(hand,new ItemStack(KvnMod.LAUNCHER.get()));
                var result=KvnMod.LAUNCHER.get().useOn(new UseOnContext(player,hand,click));
                test.assertTrue(result.consumesAction() && player.getItemInHand(hand).isEmpty(),
                        "launcher item rejected on "+floor+" facing "+dir);
                var frames=level.getEntitiesOfClass(Launcher.class,area,Launcher::isAlive);
                test.assertTrue(frames.size()==1,"expected one launcher");
                var frame=frames.getFirst();
                test.assertTrue(Math.abs(frame.getBoundingBox().minY-top.y)<1e-6
                        && frame.getDirection()==dir,"feet not flush with "+floor+" facing "+dir);
                frame.discard();
            }
        }
        // A solid obstruction at rail height must still prevent placement and preserve the item.
        level.setBlock(base,Blocks.STONE.defaultBlockState(),2);
        level.setBlock(base.above(2),Blocks.STONE.defaultBlockState(),2);
        player.setItemInHand(hand,new ItemStack(KvnMod.LAUNCHER.get()));
        var click=new BlockHitResult(Vec3.atBottomCenterOf(base.above()),Direction.UP,base,false);
        var result=KvnMod.LAUNCHER.get().useOn(new UseOnContext(player,hand,click));
        test.assertTrue(result==InteractionResult.FAIL && player.getItemInHand(hand).getCount()==1
                && level.getEntitiesOfClass(Launcher.class,area,Launcher::isAlive).isEmpty(),"launcher through obstacle");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void modelContacts(GameTestHelper test) {
        var frame=test.spawn(KvnMod.LAUNCHER_ENTITY.get(),7,2,7);
        frame.setYRot(0);
        var p=frame.position();
        var bounds=frame.getBoundingBox();
        var line=p.add(-1,1.55,0);
        test.assertTrue(bounds.clip(line,line.add(2,0,0)).isPresent(),"rail ray");
        test.assertTrue(bounds.clip(line.add(0,-1,0),line.add(2,-1,0)).isEmpty(),"air under rail");
        var shape=net.minecraft.world.phys.shapes.Shapes.create(bounds);
        var probe=new AABB(line,line).inflate(.08);
        double distance=shape.collide(Direction.Axis.X,probe,2);
        test.assertTrue(distance>.65 && distance<.9,"rail collision "+distance);
        test.assertTrue(shape.collide(Direction.Axis.X,probe.move(0,-1,0),2)==2,"collision under rail");
        var drone=KvnMod.MAVIC_ENTITY.get().create(test.getLevel());
        drone.setPos(p.add(-1.6,1.43,0));
        var travel=new Vec3(2.5,0,0);
        var impact=new Airframe(drone,1).contactFraction(drone,travel,true);
        test.assertTrue(impact>0 && impact<1,"slow contact with rail "+impact);
        drone.setPos(p.add(-1.6,.35,0));
        test.assertTrue(new Airframe(drone,1).contactFraction(drone,travel,true)==1,"fly under rail");
        drone.setPos(p.add(0,.35,0));
        test.assertTrue(drone.fits(),"place under rail");
        drone.setPos(p.add(0,1.43,0));
        test.assertTrue(!drone.fits(),"placement through rail");
        frame.setYRot(90);
        test.assertTrue(frame.getBoundingBox().getXsize()>4.8 && frame.getBoundingBox().getZsize()<1.5,"rotated frame");
        for (var type:java.util.List.of(KvnMod.DESK_LAPTOP.get(),KvnMod.DESK_MONITOR.get())) {
            var display=type.create(test.getLevel());
            display.setPos(p);
            var b=display.getBoundingBox();
            test.assertTrue(display.canBeCollidedWith() && b.clip(p.add(0,.31,-1),p.add(0,.31,1)).isPresent(),"screen ray");
            test.assertTrue(!b.contains(p.add(.25,.27,.11)),"air in front of display");
        }
        for (var type:java.util.List.of(KvnMod.FLYING_DRONE.get(),KvnMod.SWIFT_ENTITY.get(),
                KvnMod.MAVIC_ENTITY.get(),WingVariant.LANCET.aircraftType(),WingVariant.BULAVA.aircraftType(),
                WingVariant.HORNET.aircraftType())) {
            var craft=type.create(test.getLevel());
            craft.setPos(p);
            var parts=new Airframe(craft,1).boxes();
            var model=new ModelBounds(parts);
            for (var part:parts) {
                if (part.part==OrientedBox.Part.SOCKET) continue;
                var a=part.center.add(0,1,0);
                test.assertTrue(model.contains(part.center) && model.clip(a,a.add(0,-2,0)).isPresent(),"missed "+part.part);
                test.assertTrue(model.move(3,0,0).contains(part.center.add(3,0,0)),"moved part");
            }
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void fiberCut(GameTestHelper test) {
        var level=test.getLevel();
        var player=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"wire-cut"));
        var hand=InteractionHand.MAIN_HAND;
        player.setItemInHand(hand,new ItemStack(KvnMod.CUTTERS.get()));
        var drone=test.spawn(KvnMod.FLYING_DRONE.get(),8,5,6);
        for (int x=6;x<=10;x++) for (int z=4;z<=8;z++)
            test.setBlock(new BlockPos(x,0,z),Blocks.BEDROCK);
        var pos=test.absolutePos(new BlockPos(2,5,6));
        level.setBlockAndUpdate(pos,KvnMod.FIBER_MODEM.get().defaultBlockState());
        var port=(FiberModem.Port)level.getBlockEntity(pos);
        test.assertTrue(port.connect(player,drone,5000),"modem connection");
        drone.tick();
        var a=drone.fiberOutlet();
        var b=dev.kvn.client.FiberLine.port(drone.position().add(0,Drone.SCALE*.5,0),drone.orientation(1));
        var point=a.lerp(b,.5);
        player.moveTo(point.x,point.y-player.getEyeHeight(),point.z-7,0,0);
        test.assertTrue(!FiberCutters.cut(player,hand),"cut beyond reach");
        player.moveTo(point.x,point.y-player.getEyeHeight(),point.z-3,0,0);
        var wall=BlockPos.containing(point.add(0,0,-1.5));
        level.setBlockAndUpdate(wall,net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        test.assertTrue(!FiberCutters.cut(player,hand),"cut through wall");
        level.removeBlock(wall,false);
        test.assertTrue(FiberCutters.cut(player,hand),"missed visible cable");
        test.assertTrue(!drone.signal() && drone.power()==0 && !port.occupied() && !drone.isRemoved(),"cut must only disconnect");
        test.assertTrue(!FiberCutters.cut(player,hand),"cut twice");
        double y=drone.getY();
        test.runAtTickTime(3,()->test.assertTrue(!drone.isRemoved() && drone.getY()<y,"must fall before impact"));
        test.runAtTickTime(55,()->{
            test.assertTrue(drone.isRemoved(),"did not explode on impact");
            test.succeed();
        });
    }

    @GameTest(template = "flight")
    public static void fiberConnection(GameTestHelper test) {
        var level = test.getLevel();
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "fiber-test"));
        var drone = test.spawn(KvnMod.FLYING_DRONE.get(), 4, 3, 5);
        var mavic = test.spawn(KvnMod.MAVIC_ENTITY.get(), 7, 3, 5);
        var hornet = test.spawn(KvnMod.HORNET_ENTITY.get(), 9, 3, 8);
        var pos = test.absolutePos(new BlockPos(2, 3, 2));
        level.setBlockAndUpdate(pos, KvnMod.FIBER_MODEM.get().defaultBlockState());
        var port = (FiberModem.Port)level.getBlockEntity(pos);
        var hand = InteractionHand.MAIN_HAND;
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var radio = new ItemStack(KvnMod.CONTROLLER.get());
        FlightControl.activate(player, radio, drone);
        test.assertTrue(!FlightControl.powered(radio) && drone.power() == 0, "wireless KVN start");
        test.assertTrue(hornet.signal() && mavic.signal(), "other aircraft require a modem");
        player.moveTo(drone.getX(), drone.getY(), drone.getZ() - 2, 0, 34);
        player.setYHeadRot(0);
        player.getAbilities().instabuild = false;
        for (int meters : new int[]{5000, 10000, 15000}) {
            var cable = FiberSpool.spool(meters);
            player.setItemInHand(hand, cable);
            var click = new UseOnContext(player, hand, hit);
            cable.getItem().useOn(click);
            test.assertTrue(!port.occupied() && !cable.isEmpty(), "modem accepted a cable first");
            for (Drone other : new Drone[]{mavic, hornet}) {
                FiberSpool.select(player, cable, other);
                test.assertTrue(!FiberSpool.selected(cable), "non-KVN selected");
            }
            drone.interact(player, hand);
            test.assertTrue(FiberSpool.selected(cable) && !drone.signal(), "first click must only select");
            cable.getItem().useOn(click);
            test.assertTrue(port.matches(drone) && drone.signal() && cable.isEmpty(), "connection failed");
            test.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.LIT), "modem light off");
            int remaining = drone.remainingFiber();
            test.assertTrue(remaining < meters && remaining >= meters - 6, "incorrect payout");
            var saved = drone.saveWithoutId(new CompoundTag());
            var restored = new Drone(KvnMod.FLYING_DRONE.get(), level);
            restored.load(saved);
            test.assertTrue(restored.remainingFiber() == remaining && restored.fiberOutlet().equals(drone.fiberOutlet()),
                    "lost fibre data on load");
            if (meters == 5000) {
                saved.putDouble("FiberUsed", meters - 0.01);
                drone.readAdditionalSaveData(saved);
                drone.setDeltaMovement(0.1, 0, 0);
                drone.tick();
                test.assertTrue(!port.occupied() && !drone.signal() && drone.remainingFiber() == 0, "spool overrun");
            } else if (meters == 10000) {
                var other = test.spawn(KvnMod.FLYING_DRONE.get(), 8, 3, 3);
                var spare = FiberSpool.spool(5000);
                player.setItemInHand(hand, spare);
                FiberSpool.select(player, spare, other);
                spare.getItem().useOn(new UseOnContext(player, hand, hit));
                test.assertTrue(port.matches(drone) && !other.signal() && !spare.isEmpty(), "socket overwritten");
                var stranger = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "fiber-other"));
                level.getBlockState(pos).useWithoutItem(level, stranger, hit);
                test.assertTrue(port.matches(drone), "stranger unplugged the cable");
                player.setItemInHand(hand, ItemStack.EMPTY);
                level.getBlockState(pos).useWithoutItem(level, player, hit);
                test.assertTrue(!port.occupied() && !drone.signal(), "manual disconnect failed");
                test.assertTrue(player.getInventory().countItem(KvnMod.FIBER_10KM.get()) == 1, "wrong spool returned");
                level.getBlockState(pos).useWithoutItem(level, player, hit);
                test.assertTrue(player.getInventory().countItem(KvnMod.FIBER_10KM.get()) == 1, "duplicate refund");
            } else {
                StackData.update(radio, tag -> tag.putUUID("Drone", drone.getUUID()));
                player.setItemInHand(hand, radio);
                FlightControl.activate(player, radio, drone);
                test.assertTrue(FlightControl.powered(radio) && drone.controlledBy(player), "wired start failed");
                level.removeBlock(pos, false);
                test.assertTrue(drone.cableAnchor().isEmpty(), "broken modem still connected");
                drone.tick();
                test.assertTrue(!FlightControl.powered(radio) && drone.power() == 0, "TX12 stayed powered after break");
                test.assertTrue(drone.locating(), "KVN locator needs to work with broken fibre");
                drone.flight.battery = 0;
                drone.tick();
                test.assertTrue(!drone.locating(), "KVN locator ran with an empty battery");
            }
        }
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
    public static void netSettlesAndLosesSupport(GameTestHelper test) {
        for (int x = 1; x <= 6; x++) for (int z = 1; z <= 6; z++)
            test.setBlock(x, 2, z, net.minecraft.world.level.block.Blocks.STONE);
        var drone = test.spawn(KvnMod.MAVIC_ENTITY.get(), 3, 4, 3);
        drone.catchInNet(drone.position(), Vec3.ZERO);
        CompoundTag tag = drone.saveWithoutId(new CompoundTag());
        tag.putFloat("NetQz", (float)Math.sin(.38));
        tag.putFloat("NetQw", (float)Math.cos(.38));
        drone.load(tag);
        test.runAfterDelay(60, () -> {
            var q = drone.orientation(1);
            double up = 1 - 2 * (q.x*q.x + q.z*q.z);
            test.assertTrue(Math.abs(up) > .99, "net balanced on an edge: " + up);
            test.assertTrue(drone.onGround() && drone.getDeltaMovement().length() < .003,
                    "unstable rest: " + drone.getDeltaMovement() + " ground=" + drone.onGround());
            for (int x = 1; x <= 6; x++) for (int z = 1; z <= 6; z++)
                test.setBlock(x, 2, z, net.minecraft.world.level.block.Blocks.AIR);
            test.runAfterDelay(3, () -> {
                // At 9.81 m/s² three ticks of free fall give 0.0736 blocks/tick before drag.
                test.assertTrue(drone.getDeltaMovement().y < -.045, "floating after support removed");
                test.succeed();
            });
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
        var parts = new Airframe(hornet, 1).boxes();
        for (var part : java.util.List.of(OrientedBox.Part.BODY, OrientedBox.Part.ARM, OrientedBox.Part.POD,
                OrientedBox.Part.CAMERA, OrientedBox.Part.MOTOR, OrientedBox.Part.RACK)) {
            test.assertTrue(parts.stream().anyMatch(box -> box.part == part), "missing Hornet " + part);
        }
        test.assertTrue(parts.stream().filter(box -> box.part == OrientedBox.Part.BLADE).count() == 2,
                "missing independent Hornet blades");
        test.assertTrue(hornet.flightVelocity(Vec3.ZERO, false).lengthSqr() > 0, "stationary Hornet");
        test.succeed();
    }
}
