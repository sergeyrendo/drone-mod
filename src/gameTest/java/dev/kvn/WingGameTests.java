package dev.kvn;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

import static net.minecraft.world.InteractionHand.MAIN_HAND;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class WingGameTests {
    private static FakePlayer pilot(GameTestHelper test) {
        var player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "wing-test"));
        player.getAbilities().instabuild = false;
        player.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(4, 3, 5))));
        return player;
    }

    @GameTest(template = "flight")
    public static void fieldbookAndExternalMonitor(GameTestHelper test) {
        var player=pilot(test);
        var level=test.getLevel();
        var devices=new VideoDevice[2];
        for (int i=0;i<2;i++) {
            var base=test.absolutePos(new BlockPos(3,2,7+i*2));
            level.setBlockAndUpdate(base,Blocks.STONE.defaultBlockState());
            var hit=new BlockHitResult(Vec3.atBottomCenterOf(base.above()),Direction.UP,base,false);
            var item=i==0 ? KvnMod.LAPTOP.get() : KvnMod.MONITOR.get();
            player.setItemInHand(MAIN_HAND,new ItemStack(item));
            player.setShiftKeyDown(true);
            test.assertTrue(item.useOn(new UseOnContext(player,MAIN_HAND,hit)).consumesAction(),"Desk placement "+i);
            player.setShiftKeyDown(false);
            devices[i]=level.getEntitiesOfClass(VideoDevice.class,new AABB(base.above())).getFirst();
        }
        var laptop=devices[0];
        var monitor=devices[1];
        player.setItemInHand(MAIN_HAND,new ItemStack(KvnMod.VIDEO_CABLE.get()));
        laptop.interact(player,MAIN_HAND);
        monitor.interact(player,MAIN_HAND);
        test.assertTrue(laptop.other()==monitor && monitor.other()==laptop,"Cable to Fieldbook");
        var frame=test.spawn(KvnMod.LAUNCHER_ENTITY.get(),7,3,7);
        player.setItemInHand(MAIN_HAND,new ItemStack(WingVariant.LANCET.aircraftItem()));
        frame.interact(player,MAIN_HAND);
        player.setItemInHand(MAIN_HAND,ItemStack.EMPTY);
        laptop.interact(player,MAIN_HAND);
        var craft=FlightControl.find(level,VideoDevice.controls(player));
        test.assertTrue(craft instanceof Hornet wing && wing.awaitingStart(),"Desk laptop connection");
        test.assertTrue(FlightControl.find(level,monitor.other().video())==craft,"Monitor feed");
        new FlightControl.StartWing(craft.getId()).handle(player);
        test.assertTrue(!((Hornet)craft).awaitingStart(),"Y from Fieldbook");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void placeBothLaunchers(GameTestHelper test) {
        var player = pilot(test);
        var level = test.getLevel();
        BlockPos center = test.absolutePos(new BlockPos(7, 2, 7));
        for (int z = -6; z <= 6; z++)
            for (int x = -6; x <= 6; x++)
                level.setBlockAndUpdate(center.offset(x,0,z), Blocks.STONE.defaultBlockState());
        for (var family : new WingVariant[]{WingVariant.HORNET, WingVariant.GERAN_4}) {
            for (int yaw = 0; yaw < 360; yaw += 90) {
                player.setYRot(yaw);
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(center.above()),Direction.UP,center,false);
                var item = family.launcherItem();
                player.setItemInHand(MAIN_HAND,new ItemStack(item));
                test.assertTrue(item.useOn(new UseOnContext(player,MAIN_HAND,hit)).consumesAction(),
                        "Cannot place " + family + " at " + yaw);
                // The middle of the enlarged frame is an empty gap at ground level.
                var frames = level.getEntitiesOfClass(Launcher.class, new AABB(center.above()).inflate(6),
                        e -> e.position().distanceToSqr(hit.getLocation()) < 1e-6);
                test.assertTrue(frames.size() == 1, "Missing or duplicate launcher " + family + " at " + yaw);
                var frame = frames.getFirst();
                test.assertTrue(frame.getType() == family.launcherType(), "Wrong platform");
                if (family.geran()) {
                    var bounds = frame.getBoundingBox();
                    double pitch = Math.toRadians(Launcher.GERAN_PITCH);
                    double length = (4.55 * Math.cos(pitch) - .195 * Math.sin(pitch)) * (5. / 3.);
                    test.assertTrue(Math.abs(bounds.minY - frame.getY()) < .001
                            && Math.abs(Math.max(bounds.getXsize(), bounds.getZsize()) - length) < .001,
                            "Platform size or feet " + yaw);
                    var tip = frame.position().add(new Vec3(.214, 1.72, 1.976).scale(frame.frameScale())
                            .yRot((float)-Math.toRadians(frame.getYRot())));
                    var from = tip.add(0,2,0);
                    player.setPos(from.subtract(0,player.getEyeHeight(),0));
                    test.assertTrue(Launcher.pick(player,tip.add(0,-1,0)) == frame, "Missed end of rail " + yaw);
                }
                frame.interact(player, MAIN_HAND);
                test.assertTrue(frame.isRemoved() && player.getMainHandItem().is(item), "Wrong item on pickup");
            }
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void geranHullAndPayload(GameTestHelper test) {
        for (var variant : WingVariant.values()) {
            if (!variant.geran()) continue;
            var craft = test.spawn(variant.aircraftType(), 7, 6, 7);
            var rotation = new org.joml.Quaternionf().rotateY(.62f).rotateX(.23f).rotateZ(-.44f);
            craft.getEntityData().set(Drone.ROTATION,rotation);
            var hull = new Airframe(craft,1);
            craft.refreshHull();
            var bounds=(ModelBounds)craft.getBoundingBox();
            var arm = hull.boxes().stream().filter(b -> b.part == OrientedBox.Part.ARM && b.index==0)
                    .skip(5).findFirst().orElseThrow();
            var vertical=OrientedBox.rotate(rotation,new Vec3(0,1,0));
            var wingHit=bounds.firstContact(arm.center.add(vertical),arm.center.subtract(vertical));
            test.assertTrue(wingHit!=null && wingHit.part()==OrientedBox.Part.ARM,variant+" first wing contact");
            var pods = hull.boxes().stream().filter(b -> b.part == OrientedBox.Part.POD).toList();
            test.assertTrue(pods.size()==1,variant+" payload count");
            craft.intercept(wingHit.point(),wingHit.part(),2);
            test.assertTrue(!craft.downed() && craft.damagePoints()==2,variant+" first impact");
            craft.intercept(wingHit.point(),wingHit.part(),2);
            craft.shatter();
            test.assertTrue(craft.isAlive() && craft.downed() && craft.power()==0,variant+" should fall");
            var saved = craft.saveWithoutId(new CompoundTag());
            craft.readAdditionalSaveData(saved);
            test.assertTrue(craft.downed() && craft.waypoint()==null,variant+" damage after reload");
            craft.getEntityData().set(Drone.ROTATION,rotation);
            var center=pods.getFirst().center;
            var hit=bounds.firstContact(center.subtract(vertical),center);
            test.assertTrue(hit!=null && hit.part()==OrientedBox.Part.POD,variant+" payload ray");
            craft.intercept(hit.point(),hit.part(),2);
            test.assertTrue(craft.isRemoved(),variant+" payload hit");
        }
        test.succeed();
    }

    @GameTest(template = "flight", timeoutTicks = 80)
    public static void geranGroundWreck(GameTestHelper test) {
        for (int i=2;i<13;i++) for (int j=2;j<13;j++)
            test.setBlock(i,1,j,Blocks.GLASS);
        var craft = test.spawn(WingVariant.GERAN_4.aircraftType(),7,5,7);
        craft.shatter();
        test.assertTrue(craft.downed() && craft.isAlive(),"Lost whole airframe before contact");
        test.succeedWhen(() -> {
            test.assertTrue(craft.isRemoved(),"Waiting for unpowered descent");
            test.assertTrue(craft.getY()<test.absolutePos(new BlockPos(7,4,7)).getY(),"Did not descend");
            for (int i=4;i<11;i++) for (int j=4;j<11;j++) test.assertBlockPresent(Blocks.GLASS,i,1,j);
        });
    }

    @GameTest(template = "flight")
    public static void wingTipsAndGaps(GameTestHelper test) {
        for (var variant : WingVariant.values()) {
            var wing = test.spawn(variant.aircraftType(), 7, 6, 7);
            var rotation = new org.joml.Quaternionf().rotateY(.64f).rotateX(-.21f).rotateZ(.58f);
            wing.getEntityData().set(Drone.ROTATION, rotation);
            wing.refreshHull();
            var hull = new Airframe(wing, 1);
            var bounds = (ModelBounds) wing.getBoundingBox();
            Vec3 tip = switch (variant) {
                case HORNET -> new Vec3(23.8, 1.32, .47);
                case LANCET -> new Vec3(13.45, 9., 2.65);
                case BULAVA -> new Vec3(18.32, 10.63, -.5);
                case DARTS_WHITE, DARTS_BLACK, DARTS_TWIN_WHITE, DARTS_TWIN_BLACK -> new Vec3(15.2, 1.1, 5.6);
                case MOLNIYA_1_LITE -> new Vec3(13.9, .03, 2.4);
                // Probe just inboard of the upright end plates. A vertical sweep
                // through the fins would already start inside the banked model.
                case GERAN_2_WHITE, GERAN_2_BLACK -> new Vec3(21.75, .04, -13.6);
                case GERAN_4 -> new Vec3(21.393, -.03, -13.32);
            };
            for (int side : new int[]{-1, 1}) {
                Vec3 local = tip.multiply(side, 1, 1).scale(variant.scale());
                Vec3 pivot = wing.position().add(0, variant.pivot(), 0);
                Vec3 at = pivot.add(OrientedBox.rotate(rotation, local.scale(1./16)));
                Vec3 gap = pivot.add(OrientedBox.rotate(rotation, local.add(0, -4 * variant.scale(), 0).scale(1./16)));
                var up = OrientedBox.rotate(rotation, new Vec3(0,.08,0));
                var hit = hull.pick(wing, at.add(up), at.subtract(up));
                test.assertTrue(hit != null && hit.box().part == OrientedBox.Part.ARM, variant + " tip ray");
                test.assertTrue(bounds.contains(at) && bounds.intersects(new AABB(at,at).inflate(.003)),
                        variant + " tip collision");
                test.assertTrue(hull.pick(wing, gap.add(up), gap.subtract(up)) == null &&
                        !bounds.intersects(new AABB(gap,gap).inflate(.003)), variant + " empty space blocked");
                var probe = new AABB(at,at).inflate(.002).move(0,.12,0);
                double travel = bounds.shape().collide(Direction.Axis.Y, probe, -.16);
                test.assertTrue(travel > -.12 && travel < 0, variant + " tip sweep " + travel);
            }
            wing.discard();
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void universalRailAndCancelledLaunch(GameTestHelper test) {
        var player = pilot(test);
        for (var variant : WingVariant.values()) {
            var wrong = variant.geran() ? WingVariant.HORNET : WingVariant.GERAN_4;
            var otherRail = test.spawn(wrong.launcherType(), 7, 3, 7);
            player.setItemInHand(MAIN_HAND, new ItemStack(variant.aircraftItem()));
            otherRail.interact(player, MAIN_HAND);
            test.assertTrue(!otherRail.loaded() && player.getMainHandItem().is(variant.aircraftItem()),
                    variant + " went on the wrong frame");
            otherRail.discard();
            var frame = test.spawn(variant.rail().launcherType(), 7, 3, 7);
            player.setItemInHand(MAIN_HAND, new ItemStack(variant.aircraftItem()));
            frame.interact(player, MAIN_HAND);
            test.assertTrue(frame.readyFor(player) && player.getMainHandItem().isEmpty(), variant + " failed to load");
            var railParts = frame.debugBoxes(1);
            var saved = frame.saveWithoutId(new CompoundTag());
            frame.interact(player, MAIN_HAND);
            test.assertTrue(!frame.loaded() && player.getMainHandItem().is(variant.aircraftItem()), "Wrong item removed");
            frame.readAdditionalSaveData(saved);
            for (var other : WingVariant.values()) {
                player.setItemInHand(MAIN_HAND, new ItemStack(other.aircraftItem()));
                frame.interact(player, MAIN_HAND);
                test.assertTrue(frame.aircraft().is(variant.aircraftItem()) && player.getMainHandItem().is(other.aircraftItem()),
                        variant + " overwritten by " + other);
            }
            var laptop = new ItemStack(KvnMod.LAPTOP.get());
            player.setItemInHand(MAIN_HAND, laptop);
            frame.launch(player, laptop);
            var craft = FlightControl.find(test.getLevel(), laptop);
            test.assertTrue(!frame.loaded() && craft instanceof Hornet wing && wing.variant() == variant
                    && wing.controlledBy(player) && wing.flightTicks() < 0, variant + " launch failed");
            var mounted = (Hornet)craft;
            if (variant.geran()) {
                var audio = FlightNoise.Source.of(mounted);
                test.assertTrue(audio.motor() == (variant == WingVariant.GERAN_4
                        ? KvnMod.GERAN_4_MOTOR : KvnMod.GERAN_2_MOTOR), variant + " motor sound");
            }
            var liveParts = ((ModelBounds) mounted.getBoundingBox()).boxes;
            test.assertTrue(railParts.size() == frame.debugBoxes(1).size() + liveParts.size(),
                    variant + " changed part count on connection");
            for (var part : liveParts) {
                test.assertTrue(railParts.stream().anyMatch(box -> part.part == box.part
                        && part.center.distanceToSqr(box.center) < 1e-9 && part.half.equals(box.half)
                        && Math.abs(part.rotation.dot(box.rotation)) > .99999f), variant + " moved " + part.part);
            }
            test.assertTrue(mounted.awaitingStart() && craft.power()==0, "Engine running before Y");
            test.assertTrue(mounted.boostPower(1)==0 && mounted.hasBooster()==variant.geran(),
                    variant + " invalid booster before Y");
            new FlightControl.StartWing(craft.getId()+1).handle(player);
            test.assertTrue(mounted.awaitingStart(), "Wrong aircraft accepted Y");
            new FlightControl.StartWing(craft.getId()).handle(player);
            test.assertTrue(!mounted.awaitingStart() && mounted.flightTicks()==-Hornet.START_TICKS
                    && craft.power()>0, variant + " did not accept Y");
            test.assertTrue(mounted.boostPower(1)==0, variant + " booster ignited before spool-up");
            FlightControl.stop(laptop, test.getLevel());
            craft.tick();
            test.assertTrue(craft.isRemoved() && frame.readyFor(player), variant + " lost on cancellation");
            player.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
            frame.interact(player, MAIN_HAND);
            test.assertTrue(!frame.loaded() && player.getMainHandItem().is(variant.aircraftItem()),
                    variant + " unloaded the wrong item");
            player.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
            frame.interact(player, MAIN_HAND);
            test.assertTrue(frame.isRemoved() && player.getMainHandItem().is(variant.rail().launcherItem()),
                    variant + " returned the wrong rail");
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void legacyRailsBecomeUniversal(GameTestHelper test) {
        var player = pilot(test);
        var old = new CompoundTag();
        old.putBoolean("Loaded", true);
        for (var variant : new WingVariant[]{WingVariant.HORNET, WingVariant.LANCET, WingVariant.BULAVA}) {
            var frame = test.spawn(variant.launcherType(), 7, 3, 7);
            frame.readAdditionalSaveData(old);
            player.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
            frame.interact(player, MAIN_HAND);
            test.assertTrue(player.getMainHandItem().is(variant.aircraftItem()), "Lost legacy " + variant);
            for (var other : WingVariant.values()) {
                if (other.geran()) continue;
                player.setItemInHand(MAIN_HAND, new ItemStack(other.aircraftItem()));
                frame.interact(player, MAIN_HAND);
                test.assertTrue(frame.aircraft().is(other.aircraftItem()), "Legacy rail rejected " + other);
                frame.interact(player, MAIN_HAND);
            }
            player.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
            frame.interact(player, MAIN_HAND);
            test.assertTrue(frame.isRemoved() && player.getMainHandItem().is(KvnMod.LAUNCHER.get()), "Wrong frame returned");
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void wingSpeedKeysAndRelease(GameTestHelper test) {
        var player = pilot(test);
        for (var variant : new WingVariant[]{WingVariant.LANCET, WingVariant.BULAVA}) {
            var craft = test.spawn(variant.aircraftType(), 6, 5, 2);
            var saved = craft.saveWithoutId(new CompoundTag());
            saved.putLong("Start", test.getLevel().getGameTime() - 90);
            craft.readAdditionalSaveData(saved);
            craft.connect(player);
            Vec3 cruise = fly(craft, player, new Vec3(0, 0, 1.1), 0, 60);
            Vec3 faster = fly(craft, player, cruise, 1, 25);
            test.assertTrue(faster.length() > cruise.length() + .2, variant + " W did not accelerate");
            Vec3 slower = fly(craft, player, faster, -1, 30);
            test.assertTrue(slower.length() < cruise.length() - .1, variant + " S did not slow down");
            Vec3 held = fly(craft, player, slower, 0, 30);
            Vec3 later = fly(craft, player, held, 0, 50);
            test.assertTrue(craft.power() == 40 && Math.abs(held.length() - later.length()) < .005,
                    variant + " changed speed after release");
            Vec3 minimum = fly(craft, player, later, -1, 80);
            test.assertTrue(minimum.length() < held.length() && minimum.length() > .8 && Math.abs(minimum.y) < .05,
                    variant + " failed to maintain level flight at minimum speed");
            craft.discard();
        }
        test.succeed();
    }

    private static Vec3 fly(Hornet craft, FakePlayer player, Vec3 velocity, int direction, int ticks) {
        for (int i = 0; i < ticks; i++) {
            craft.steer(player, direction, 0, 0, 0);
            velocity = craft.flightVelocity(velocity, true);
        }
        return velocity;
    }

    @GameTest(template = "flight")
    public static void observationAndManualFlightCancelAttack(GameTestHelper test) {
        var player = pilot(test);
        for (var variant : WingVariant.values()) {
            var wing = test.spawn(variant.aircraftType(), 6, 5, 2);
            wing.connect(player);
            wing.setYRot(0);
            Vec3 ahead = wing.position().add(0, 0, 90);
            wing.designate(player, ahead);
            test.assertTrue(wing.waypoint() != null, variant + " missed normal waypoint");
            wing.controls(new FlightControl.Keys(false, false, 0, 0, 0, 0, 0, false,
                    Hornet.OBSERVE_MODE, -2, 0, 0, 0, 0, 0, 1, 1, 1));
            if (variant == WingVariant.HORNET) {
                wing.steer(player, 0, 0, .3f, 0);
                test.assertTrue(wing.waypoint() != null && ahead.distanceToSqr(wing.waypoint()) < 1e-6,
                        "Hornet lost its original click course");
                wing.discard();
                continue;
            }
            test.assertTrue(wing.waypoint() == null, variant + " kept old course in observation");
            wing.controls(new FlightControl.Keys(false, false, 0, 0, 0, 0, 0, false));
            Vec3 side = wing.position().add(100, -3, 0);
            wing.designate(player, side);
            wing.steer(player, 1, 0, 0, 0);
            test.assertTrue(wing.waypoint() != null && side.distanceToSqr(wing.waypoint()) < 1e-6,
                    variant + " lost marked point when accelerating");
            for (int sign : new int[]{-1,1}) {
                wing.designate(player,wing.position().add(sign*100, -3, -1));
                wing.designate(player,wing.position().add(sign*500, 20, -800));
                test.assertTrue(side.distanceToSqr(wing.waypoint()) < 1e-6,
                        variant + " replaced the side marker with a rear click");
            }
            wing.steer(player, 0, 0, .3f, 0);
            test.assertTrue(wing.waypoint() == null, variant + " ignored pilot override");
            wing.discard();
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void lockFollowsBothVehicles(GameTestHelper test) {
        var level = test.getLevel();
        var player = pilot(test);
        for (var variant : WingVariant.values()) {
            for (boolean pantsir : new boolean[]{false, true}) {
                SkyRanger sky = pantsir ? test.spawn(KvnMod.PANTSIR_ENTITY.get(), 6, 3, 10)
                        : test.spawn(KvnMod.SKYRANGER_ENTITY.get(), 6, 3, 10);
                var craft = test.spawn(variant.aircraftType(), 6, 5, 2);
                craft.setYRot(0);
                craft.setXRot(0);
                var saved = craft.saveWithoutId(new CompoundTag());
                saved.putLong("Start", level.getGameTime() - 90);
                craft.readAdditionalSaveData(saved);
                craft.connect(player);
                var wall = BlockPos.containing(craft.lens(1).lerp(Hornet.targetCenter(sky), .5));
                level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                craft.lock(player, sky);
                test.assertTrue(craft.lockedTarget() == null, variant + " locked through a wall");
                level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
                craft.lock(player, sky);
                if (variant == WingVariant.HORNET) {
                    test.assertTrue(craft.lockedTarget() == null && craft.waypoint() == null, "Hornet took a vehicle lock");
                    craft.discard();
                    sky.discard();
                    continue;
                }
                test.assertTrue(craft.lockedTarget() == sky, variant + " failed to lock visible SkyRanger");
                var before = craft.waypoint();
                sky.setDeltaMovement(.3, 0, 0);
                test.assertTrue(craft.flightPoint().x > before.x && craft.waypoint().equals(before),
                        variant + " failed to lead the moving vehicle independently of the marker");
                sky.setDeltaMovement(Vec3.ZERO);
                test.assertTrue(craft.flightPoint().equals(before), variant + " overshot a stationary vehicle");
                sky.setPos(sky.position().add(2, 0, 0));
                Vec3 velocity = craft.flightVelocity(new Vec3(0, 0, 1.2), true);
                test.assertTrue(velocity.z > 0 && craft.lockedTarget() == sky
                        && craft.waypoint().distanceToSqr(before.add(2, 0, 0)) < 1e-6, variant + " lost moving target");
                var point = craft.position().add(0, 0, 30);
                craft.designate(player, point);
                test.assertTrue(craft.lockedTarget() == null && craft.waypoint() != null
                                && point.distanceToSqr(craft.waypoint()) < 1e-6,
                        variant + " ignored manual waypoint");
                Vec3 original = sky.position();
                sky.setPos(craft.position().add(0, -2, -10));
                craft.lock(player, sky);
                test.assertTrue(craft.lockedTarget() == null && point.distanceToSqr(craft.waypoint()) < 1e-6,
                        variant + " locked a vehicle behind the camera stop");
                sky.setPos(original);
                craft.lock(player, sky);
                test.assertTrue(craft.lockedTarget() == sky, variant + " failed to reacquire");
                sky.discard();
                craft.flightVelocity(velocity, true);
                craft.disconnect();
                test.assertTrue(craft.lockedTarget() == null && craft.waypoint() == null && craft.power() == 0,
                        variant + " kept a stale waypoint");
                craft.discard();
            }
        }
        test.succeed();
    }
}
