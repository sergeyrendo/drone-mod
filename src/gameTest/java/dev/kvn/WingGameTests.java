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
                    .max(java.util.Comparator.comparingDouble(b -> b.half.x)).orElseThrow();
            var vertical=OrientedBox.rotate(rotation,new Vec3(0,1,0));
            var wingHit=bounds.firstContact(arm.center.add(vertical),arm.center.subtract(vertical));
            test.assertTrue(wingHit!=null && wingHit.part()==OrientedBox.Part.ARM,variant+" first wing contact");
            var pods = hull.boxes().stream().filter(b -> b.part == OrientedBox.Part.POD).toList();
            test.assertTrue(pods.size()==2,variant+" payload count");
            craft.intercept(wingHit.point(),wingHit.part(),2);
            test.assertTrue(!craft.downed() && craft.damagePoints()==0 && craft.wingDamage(1)==2,variant+" first impact");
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

    /** The boxes used to follow the swept wing in steps that stuck out ahead of it. */
    @GameTest(template = "flight")
    public static void geranHitboxFollowsSweptWing(GameTestHelper test) {
        for (var variant : WingVariant.values()) {
            if (!variant.geran()) continue;
            var craft = test.spawn(variant.aircraftType(), 7, 6, 7);
            var rotation = new org.joml.Quaternionf().rotateY(.47f).rotateX(-.16f).rotateZ(.35f);
            craft.getEntityData().set(Drone.ROTATION, rotation);
            craft.refreshHull();
            var hull = new Airframe(craft, 1);
            var bounds = (ModelBounds)craft.getBoundingBox();
            var boxes = hull.boxes();
            test.assertTrue(boxes.size() <= 25, variant + " parts " + boxes.size());
            test.assertTrue(boxes.stream().filter(b -> b.part == OrientedBox.Part.ARM && b instanceof Taper).count() >= 2,
                    variant + " has no slanted wing");
            Vec3 pivot = craft.position().add(0, variant.pivot(), 0);
            // Span and depth of the leading edge in the mesh, in local model pixels.
            double[][] edge = variant == WingVariant.GERAN_4
                    ? new double[][]{{9.32, 19.77}, {12, 14.5}, {16.5, 5.69}, {22, -2.1}, {27.29, -9.5}, {31.2, -14.94}}
                    : new double[][]{{7, 14.99}, {12, 8.91}, {18, 1.61}, {24, -5.69}, {32, -15.43}};
            for (int side : new int[]{-1, 1}) for (var p : edge) {
                // Straight down through the wing just behind and just ahead of its edge.
                for (double offset : new double[]{-1.6, 1.2}) {
                    Vec3 at = pivot.add(OrientedBox.rotate(rotation, new Vec3(side * p[0], .1, p[1] + offset).scale(1/16.)));
                    Vec3 up = OrientedBox.rotate(rotation, new Vec3(0, .6, 0));
                    var hit = hull.pick(craft, at.add(up), at.subtract(up));
                    var bullet = bounds.clip(at.add(up), at.subtract(up));
                    boolean block = bounds.intersects(new AABB(at, at).inflate(.002));
                    boolean inside = offset < 0;
                    test.assertTrue((hit != null) == inside && bullet.isPresent() == inside && block == inside,
                            variant + " edge " + side * p[0] + " " + offset);
                    if (inside) test.assertTrue(hit.box().part == OrientedBox.Part.ARM
                            && hit.point().distanceTo(bullet.orElseThrow()) < 1e-4, variant + " wing part");
                }
            }
            craft.discard();
        }
        test.succeed();
    }

    @GameTest(template = "flight", timeoutTicks = 80)
    public static void geranGroundWreck(GameTestHelper test) {
        for (int i=2;i<13;i++) for (int j=2;j<13;j++)
            test.setBlock(i,1,j,Blocks.GLASS);
        var craft = test.spawn(WingVariant.GERAN_4.aircraftType(),7,5,7);
        craft.setDud(true);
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
            test.assertTrue(!mounted.awaitingStart() && mounted.flightTicks()==-mounted.startTicks()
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

    @GameTest(template = "flight", timeoutTicks = 200)
    public static void pistonRunsBeforeBooster(GameTestHelper test) { engineRunsBeforeBooster(test, WingVariant.GERAN_2_WHITE); }

    @GameTest(template = "flight", timeoutTicks = 200)
    public static void jetRunsBeforeBooster(GameTestHelper test) { engineRunsBeforeBooster(test, WingVariant.GERAN_4); }

    private static void engineRunsBeforeBooster(GameTestHelper test, WingVariant variant) {
        var player = pilot(test);
        var frame = test.spawn(variant.rail().launcherType(), 7, 3, 7);
        player.setItemInHand(MAIN_HAND, new ItemStack(variant.aircraftItem()));
        frame.interact(player, MAIN_HAND);
        var laptop = new ItemStack(KvnMod.LAPTOP.get());
        player.setItemInHand(MAIN_HAND, laptop);
        frame.launch(player, laptop);
        var craft = (Hornet)FlightControl.find(test.getLevel(), laptop);
        new FlightControl.StartWing(craft.getId()).handle(player);
        double[] last = {0};
        int[] firing = {0};
        test.onEachTick(() -> {
            if (firing[0] < 0) return;
            test.assertTrue(!craft.isRemoved(), "Launch cancelled at " + craft.flightTicks() + " " + craft.getRemovalReason() + " frame=" + frame.loaded());
            new FlightControl.Keys(false, false, 0, 0, 0, 0, 0, false).handle(player);
            long time = craft.flightTicks();
            double rpm = craft.telemetry()[12];
            if (time < 0) {
                test.assertTrue(craft.boostPower(0)==0 || time >= -2, "Booster fired on the rail at " + time);
                test.assertTrue(rpm >= last[0], "Revs dropped on the rail at " + time);
                // The turbine of the Geran-4 is heavier than a piston engine and reaches full revs in flight.
                int ready = variant.jet() ? 5900 : 6500;
                if (time > (variant.jet() ? -5 : -18)) test.assertTrue(rpm > ready, "Engine too slow before the booster: " + rpm);
                if (variant.jet() && time > -25) test.assertTrue(craft.jetFlame() > .8f, "No flame before the booster");
            } else {
                test.assertTrue(rpm > 5900, "Engine stopped under the booster: " + rpm);
                if (craft.boostPower(0) > 0 && ++firing[0] >= 5) {
                    firing[0] = -1;
                    FlightControl.stop(laptop, test.getLevel());
                    craft.discard();
                    test.succeed();
                }
            }
            last[0] = rpm;
        });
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

    // A box drawn on the laptop must still be reached after it is closed, and the
    // aircraft must fly on from there, not back to its heading at the time of closing.
    // Runs alone: it crosses the other arenas, where anti-aircraft guns are live.
    @GameTest(template = "flight", timeoutTicks = 3000, batch = "longFlight")
    public static void closedLaptopFliesThroughTheMark(GameTestHelper test) {
        var level = test.getLevel();
        var player = KvnGameTests.crewMember(test);
        player.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(4, 3, 5))));
        level.addNewPlayer(player);
        var craft = test.spawn(WingVariant.GERAN_4.aircraftType(), 6, 90, 6);
        var saved = craft.saveWithoutId(new CompoundTag());
        saved.putLong("Start", level.getGameTime() - 90);
        saved.putUUID("Launcher", UUID.randomUUID());
        craft.readAdditionalSaveData(saved);
        craft.connect(player);
        craft.setDeltaMovement(0, 0, 4);
        var mark = craft.position().add(450, 0, 60);
        craft.designate(player, mark);
        test.assertTrue(craft.waypoint() != null, "Mark refused");
        double[] best = {Double.POSITIVE_INFINITY};
        int[] passed = {0}, waited = {0};
        Vec3[] heading = {Vec3.ZERO};
        test.onEachTick(() -> {
            if (passed[0] < 0) return;
            best[0] = Math.min(best[0], craft.position().distanceTo(mark));
            test.assertTrue(!craft.isRemoved() && (!craft.piloted() || ++waited[0] < 5) && craft.power() > 0, "Flight ended without the laptop: removed=" + craft.getRemovalReason() + " piloted="
                    + craft.piloted() + " power=" + craft.power() + " at " + craft.position().subtract(mark) + " speed " + craft.getDeltaMovement());
            if (craft.waypoint() == null) passed[0]++;
            else heading[0] = craft.getDeltaMovement();
            if (passed[0] < 50) return;
            passed[0] = -1;
            var course = craft.getDeltaMovement();
            craft.discard();
            level.removePlayerImmediately(player, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            test.assertTrue(best[0] < 12, "Missed the mark by " + best[0]);
            test.assertTrue(course.length() > 2 && course.normalize().dot(heading[0].normalize()) > .95,
                    "Turned away after the mark " + heading[0] + " -> " + course);
            test.succeed();
        });
    }

    // A hard turn takes the aircraft off its loaded route. It must keep ticking there,
    // otherwise it hangs in the air and is unloaded together with the chunk.
    @GameTest(template = "flight", timeoutTicks = 700, batch = "longTurns")
    public static void turningWithoutPilotStaysLoaded(GameTestHelper test) {
        var level = test.getLevel();
        var player = KvnGameTests.crewMember(test);
        player.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(4, 3, 5))));
        level.addNewPlayer(player);
        var fleet = new Hornet[8];
        for (int i = 0; i < fleet.length; i++) {
            var craft = fleet[i] = WingVariant.GERAN_4.aircraftType().create(level);
            craft.setPos(player.position().add(1500 + 1200 * i, 120, 1500));
            var saved = craft.saveWithoutId(new CompoundTag());
            saved.putLong("Start", level.getGameTime() - 90);
            saved.putUUID("Launcher", UUID.randomUUID());
            craft.readAdditionalSaveData(saved);
            craft.setDeltaMovement(0, 0, 4);
            DroneView.loadFlightPath(craft, craft.getDeltaMovement());
            level.addFreshEntity(craft);
            craft.connect(player);
            craft.designate(player, craft.position().add((i % 2 == 0 ? 1 : -1) * (300 + 30 * i), 0, 20 * i));
        }
        int[] age = {0};
        test.onEachTick(() -> {
            if (++age[0] > 500) return;
            for (var craft : fleet) test.assertTrue(!craft.isRemoved(),
                    "Lost in flight: " + craft.getRemovalReason() + " at tick " + age[0] + " " + craft.position());
            if (age[0] < 500) return;
            for (var craft : fleet) craft.discard();
            level.removePlayerImmediately(player, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            test.succeed();
        });
    }

    // The game test server ticks faster than real time and generation does not, hence the timeout.
    // Aircraft standing far out in untouched terrain, so nothing else can load the columns.
    @GameTest(template = "flight", timeoutTicks = 3000)
    public static void everyAircraftLoadsTheRouteAhead(GameTestHelper test) {
        var level = test.getLevel();
        var fleet = new Drone[]{KvnMod.FLYING_DRONE.get().create(level), KvnMod.SWIFT_ENTITY.get().create(level),
                KvnMod.MAVIC_ENTITY.get().create(level), WingVariant.HORNET.aircraftType().create(level),
                WingVariant.GERAN_2_WHITE.aircraftType().create(level), WingVariant.GERAN_4.aircraftType().create(level)};
        var speed = new double[]{1.5, 1.9, .75, 2.7, 2.1, 6.9};
        var ahead = new net.minecraft.world.level.ChunkPos[fleet.length];
        var course = new Vec3[fleet.length];
        for (int i = 0; i < fleet.length; i++) {
            fleet[i].setPos(40_000 + 4000 * i, 120, -40_000);
            course[i] = new Vec3(.6, 0, -.8).scale(speed[i]);
            var point = fleet[i].position().add(course[i].scale(95));
            ahead[i] = new net.minecraft.world.level.ChunkPos(BlockPos.containing(point));
            test.assertTrue(level.getChunkSource().getChunkNow(ahead[i].x, ahead[i].z) == null, "Route already loaded");
        }
        var still = fleet[2];
        test.assertTrue(DroneView.corridor(still.position(), Vec3.ZERO, 800).isEmpty(), "Hovering loads a route");
        test.onEachTick(() -> {
            if (level.getGameTime() % 5 == 0)
                for (int i = 0; i < fleet.length; i++) DroneView.loadFlightPath(fleet[i], course[i]);
        });
        test.succeedWhen(() -> {
            for (int i = 0; i < fleet.length; i++)
                test.assertTrue(level.getChunkSource().getChunkNow(ahead[i].x, ahead[i].z) != null,
                        fleet[i].getType() + " did not load " + ahead[i]);
        });
    }
}
