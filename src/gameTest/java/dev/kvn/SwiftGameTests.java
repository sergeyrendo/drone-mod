package dev.kvn;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class SwiftGameTests {
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;

    @GameTest(template="flight")
    public static void fpvExplosionScale(GameTestHelper test) {
        var world=test.getLevel();
        var center=Vec3.atCenterOf(test.absolutePos(new BlockPos(5,5,5)));
        var kvn=KvnMod.FLYING_DRONE.get().create(world);
        var swift=KvnMod.SWIFT_ENTITY.get().create(world);
        var drop=KvnMod.FALLING_GRENADE.get().create(world);
        var radii=new java.util.ArrayList<Float>();
        java.util.function.Consumer<ExplosionEvent.Start> capture=event->{
            var source=event.getExplosion().getDirectSourceEntity();
            if (source==kvn || source==swift || source==drop || source instanceof Hornet) {
                radii.add(event.getExplosion().radius());
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(ExplosionEvent.Start.class,capture);
        try {
            kvn.setPos(center);
            kvn.crashExplosion(world);
            for (var variant:WingVariant.values()) {
                var wing=variant.aircraftType().create(world);
                wing.setPos(center);
                wing.crashExplosion(world);
            }
            for (var kind:List.of(Grenade.Kind.PG_7,Grenade.Kind.PG_7VL,Grenade.Kind.OFSP_25,Grenade.Kind.TBG_7V))
                GrenadeBurst.detonate(world,swift,null,center,kind);
            GrenadeBurst.detonate(world,drop,null,center,Grenade.Kind.OFSP_25);
        } finally {
            NeoForge.EVENT_BUS.unregister(capture);
        }
        var pods = new float[]{2/1.5f,2.8f/1.5f,2.4f,2.8f,3.6f};
        int wings = WingVariant.values().length;
        var expected = new float[1+wings+pods.length];
        expected[0] = 2/1.5f;
        java.util.Arrays.fill(expected,1,1+wings,2);
        System.arraycopy(pods,0,expected,1+wings,pods.length);
        test.assertTrue(radii.size()==expected.length,"Explosion events "+radii);
        for (int i=0;i<expected.length;i++)
            test.assertTrue(Math.abs(radii.get(i)-expected[i])<.0001f,"Unexpected blast strength "+radii);
        test.succeed();
    }

    private static FakePlayer pilot(GameTestHelper test) {
        var player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "swift-test"));
        player.getAbilities().instabuild = false;
        return player;
    }

    private static void aim(FakePlayer player, Swift craft) {
        float pitch = (float)Math.toDegrees(Math.atan2(player.getEyeHeight() - craft.pivot(), 2));
        player.moveTo(craft.getX(), craft.getY(), craft.getZ() - 2, 0, pitch);
        // moveTo sets the body yaw. LivingEntity.pick uses the separate head yaw.
        player.setYHeadRot(0);
    }

    private static Swift place(GameTestHelper test, FakePlayer player) {
        return place(test,player,0);
    }

    private static Swift place(GameTestHelper test, FakePlayer player, float yaw) {
        test.setBlock(5, 2, 5, Blocks.STONE);
        BlockPos floor = test.absolutePos(new BlockPos(5, 2, 5));
        Vec3 base = Vec3.atBottomCenterOf(floor.above());
        player.moveTo(base.x, base.y, base.z - 2, yaw, 38);
        var frame = new ItemStack(KvnMod.SWIFT.get());
        player.setItemInHand(HAND, frame);
        frame.getItem().useOn(new UseOnContext(player, HAND, new BlockHitResult(base, Direction.UP, floor, false)));
        test.assertTrue(frame.isEmpty(), "Frame not placed");
        var craft = test.getLevel().getEntitiesOfClass(Swift.class, new AABB(floor.above())).getFirst();
        craft.tick();
        test.assertTrue(test.getLevel().getBlockState(floor.above()).is(KvnMod.DRONE_STAND.get())
                && Math.abs(craft.getY() - base.y - 3./16) < .01, "Swift is not on the bricks");
        test.assertTrue(craft.onGround() && !craft.signal() && craft.payload().isEmpty(), "Expected an empty frame");
        aim(player, craft);
        return craft;
    }

    @GameTest(template = "flight")
    public static void droneBricksSupportAndReuse(GameTestHelper test) {
        var level = test.getLevel();
        var player = pilot(test);
        var first = place(test, player);
        BlockPos pos = first.blockPosition();
        var stand = level.getBlockState(pos);
        test.assertTrue(stand.getCollisionShape(level, pos).toAabbs().size() == 2, "Expected two separate bricks");
        first.setPos(first.position().add(0, 2, 0));
        first.tick();
        test.assertTrue(level.getBlockState(pos) == stand, "Bricks followed the aircraft");
        var stack = new ItemStack(KvnMod.DRONE_ITEM.get());
        player.setItemInHand(HAND, stack);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos).add(.4, 3./16, 0), Direction.UP, pos, false);
        stack.getItem().useOn(new UseOnContext(player, HAND, hit));
        var kvn = level.getEntitiesOfClass(Drone.class, new AABB(pos)).getFirst();
        for (int i=0; i<12; i++) kvn.tick();
        test.assertTrue(stack.isEmpty() && !(kvn instanceof Swift) && kvn.onGround()
                && Math.abs(kvn.getY()-hit.getLocation().y)<.01, "KVN could not reuse the bricks");
        assertSupported(test, kvn, OrientedBox.Part.LEG);
        level.removeBlock(pos.below(), false);
        test.assertTrue(level.isEmptyBlock(pos), "Bricks suspended in mid-air");
        kvn.discard();
        first.discard();
        test.succeed();
    }

    private static void assertSupported(GameTestHelper test, Drone craft, OrientedBox.Part foot) {
        var pos = craft.blockPosition();
        var level = test.getLevel();
        var bricks = level.getBlockState(pos).getCollisionShape(level, pos).move(pos.getX(),pos.getY(),pos.getZ()).toAabbs();
        var hull = new Airframe(craft,1);
        int count = 0;
        for (var box : hull.boxes()) {
            if (box.part == foot) {
                count++;
                test.assertTrue(bricks.stream().anyMatch(b -> b.contains(box.center.x,b.minY+.01,box.center.z)
                        && Math.abs(box.bounds.minY-b.maxY)<.002), "Unsupported " + foot + " at " + box.center);
            }
            if (box.part == OrientedBox.Part.POD || box.part == OrientedBox.Part.RACK)
                test.assertTrue(bricks.stream().noneMatch(box::intersects), "Pod inside a brick");
        }
        test.assertTrue(count == 4, "Missing feet");
    }

    @GameTest(template = "flight")
    public static void swiftMountBetweenBricks(GameTestHelper test) {
        var player = pilot(test);
        var craft = place(test,player,63);
        for (int i=0; i<25; i++) craft.tick();
        assertSupported(test,craft,OrientedBox.Part.MOTOR);
        double frameY = craft.getY() + craft.pivot();
        // Look along the gap between the bricks, missing the frame.
        player.moveTo(craft.getX()-2,craft.getY()-.075-player.getEyeHeight(),craft.getZ(),-90,0);
        player.setYHeadRot(-90);
        player.setItemInHand(HAND, new ItemStack(KvnMod.SWIFT_PODS.getFirst().get()));
        var pick=Airframe.pick(player,1);
        test.assertTrue(pick!=null && pick.box().part==OrientedBox.Part.SOCKET, "Gap did not select the mount");
        craft.interact(player,HAND);
        test.assertTrue(!craft.payload().isEmpty() && player.getMainHandItem().isEmpty(),"Gap click failed");
        for (int i=0; i<25; i++) craft.tick();
        assertSupported(test,craft,OrientedBox.Part.MOTOR);
        test.assertTrue(Math.abs(craft.getY()+craft.pivot()-frameY)<.002, "Frame moved on installation");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void swiftRangeLoss(GameTestHelper test) {
        rangeLoss(test,true);
    }

    @GameTest(template = "flight")
    public static void swiftRangeLossEmpty(GameTestHelper test) {
        rangeLoss(test,false);
    }

    private static void rangeLoss(GameTestHelper test, boolean loaded) {
        var player = pilot(test);
        var craft = place(test,player);
        player.setItemInHand(HAND,new ItemStack(KvnMod.SWIFT_BATTERY.get()));
        craft.interact(player,HAND);
        if (loaded) {
            player.setItemInHand(HAND,new ItemStack(KvnMod.SWIFT_PODS.getFirst().get()));
            craft.interact(player,HAND);
        }
        craft.setPos(craft.position().add(0,3,0));
        craft.setOnGround(false);
        var radio=new ItemStack(KvnMod.CONTROLLER.get());
        StackData.update(radio,tag -> tag.putUUID("Drone",craft.getUUID()));
        player.setItemInHand(HAND,radio);
        player.setPos(craft.position().add(2999,0,0));
        FlightControl.activate(player,radio,craft);
        craft.tick();
        test.assertTrue(craft.controlledBy(player) && craft.power()>0, "Premature range cutoff");
        player.setPos(craft.position().add(3000,0,0));
        craft.tick();
        test.assertTrue(craft.isAlive() && !craft.controlledBy(player) && craft.power()==0
                && !FlightControl.powered(radio), "Out-of-range Swift must fall without exploding in air");
        FlightControl.activate(player,radio,craft);
        test.assertTrue(!FlightControl.powered(radio),"Out-of-range restart");
        for(int i=0;i<55 && craft.isAlive() && !craft.onGround();i++) craft.tick();
        test.assertTrue((loaded ? craft.isRemoved() : craft.isAlive() && craft.onGround())
                && craft.getY()<test.absolutePos(new BlockPos(5,4,5)).getY(), "Wrong impact result loaded="+loaded);
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void chuykaFindsSwiftBesideWiredKvn(GameTestHelper test) {
        var player = pilot(test);
        var craft = place(test, player);
        var observer = KvnGameTests.crewMember(test);
        observer.setPos(craft.position());
        var fiber = test.spawn(KvnMod.FLYING_DRONE.get(), 8, 3, 8);
        var pos = test.absolutePos(new BlockPos(2, 2, 2));
        test.getLevel().setBlockAndUpdate(pos, KvnMod.FIBER_MODEM.get().defaultBlockState());
        var port = (FiberModem.Port) test.getLevel().getBlockEntity(pos);
        test.assertTrue(port.connect(player, fiber, 5000) && fiber.signal(), "KVN fiber link inactive");
        test.assertTrue(!fiber.analogVideo(), "Wired KVN advertised an analog signal");
        var receiver = new Chuyka.Receiver(observer);
        test.assertTrue(receiver.tick(observer) != fiber, "AUTO picked up wired KVN");
        player.setItemInHand(HAND, new ItemStack(KvnMod.SWIFT_BATTERY.get()));
        craft.interact(player, HAND);
        test.assertTrue(craft.signal(), "X4 installation failed");
        test.runAfterDelay(20, () -> {
            test.assertTrue(receiver.tick(observer) == craft, "AUTO missed newly powered Swift");
            test.assertTrue(new Chuyka.Receiver(observer).tick(observer) == craft, "Cold start missed Swift");
            craft.flight.battery = 0;
            test.assertTrue(receiver.tick(observer) != craft, "Depleted Swift still transmitting");
            port.release();
            fiber.discard();
            craft.discard();
            test.succeed();
        });
    }

    @GameTest(template = "flight")
    public static void swiftLocatorNeedsPriorLinkAndBattery(GameTestHelper test) {
        var player = pilot(test);
        var craft = place(test, player);
        player.setItemInHand(HAND, new ItemStack(KvnMod.SWIFT_BATTERY.get()));
        craft.interact(player, HAND);
        test.assertTrue(craft.signal() && !craft.locating(), "Unflown frame started beeping");
        var radio = new ItemStack(KvnMod.CONTROLLER.get());
        StackData.update(radio, tag -> tag.putUUID("Drone", craft.getUUID()));
        player.setItemInHand(HAND, radio);
        FlightControl.activate(player, radio, craft);
        FlightControl.stop(radio, test.getLevel());
        craft.tick();
        test.assertTrue(craft.locating(), "TX12 release did not arm the locator");
        var saved=craft.saveWithoutId(new CompoundTag());
        craft.readAdditionalSaveData(saved);
        test.assertTrue(craft.locating(), "Locator lost after load");
        FlightControl.activate(player, radio, craft);
        test.assertTrue(!craft.locating(), "Reconnected craft kept beeping");
        FlightControl.stop(radio, test.getLevel());
        craft.tick();
        player.setItemInHand(HAND, ItemStack.EMPTY);
        player.setShiftKeyDown(true);
        aim(player, craft);
        craft.interact(player, HAND);
        craft.tick();
        test.assertTrue(craft.battery().isEmpty() && !craft.locating(), "Removed X4 still beeps");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void chuykaOnlyReceivesPoweredSwift(GameTestHelper test) {
        var player = pilot(test);
        var craft = place(test, player);
        var observer = KvnGameTests.crewMember(test);
        observer.setPos(craft.position());
        var receiver = new Chuyka.Receiver(observer);
        for (var type : List.of(KvnMod.HORNET_ENTITY.get(), KvnMod.MAVIC_ENTITY.get(), KvnMod.FLYING_DRONE.get())) {
            var other = test.spawn(type, 8, 6, 8);
            test.assertTrue(!other.analogVideo(), "Unexpected Chuyka source: " + type);
            other.discard();
        }
        receiver.tune(observer, Chuyka.Tuning.TOGGLE);
        for (int i = 0; i < craft.videoChannel(); i++) receiver.tune(observer, Chuyka.Tuning.NEXT);
        test.assertTrue(!craft.analogVideo() && receiver.tick(observer) != craft, "Empty frame transmitting");
        player.setItemInHand(HAND, new ItemStack(KvnMod.SWIFT_BATTERY.get()));
        craft.interact(player, HAND);
        test.assertTrue(receiver.tick(observer) == craft, "VRX did not acquire Swift with X4");
        receiver.tune(observer, Chuyka.Tuning.TOGGLE);
        test.assertTrue(receiver.tick(observer) == craft, "AUTO lost Swift with X4");
        player.setShiftKeyDown(true);
        player.setItemInHand(HAND, ItemStack.EMPTY);
        aim(player, craft);
        craft.interact(player, HAND);
        test.assertTrue(!craft.analogVideo() && receiver.tick(observer) != craft, "Stale camera after X4 removal");
        craft.discard();
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void swiftPowerAndPreview(GameTestHelper test) {
        var player = pilot(test);
        var craft = place(test, player);
        var radio = new ItemStack(KvnMod.CONTROLLER.get());
        StackData.update(radio, tag -> tag.putUUID("Drone", craft.getUUID()));
        var goggles = new ItemStack(KvnMod.FPV_GOGGLES.get());
        FpvGoggles.pair(player, goggles, craft);
        player.setItemSlot(EquipmentSlot.HEAD, goggles);
        FpvGoggles.togglePreview(player, goggles);
        FlightControl.activate(player, radio, craft);
        test.assertTrue(!FlightControl.powered(radio) && !FlightControl.powered(goggles)
                && !craft.controlledBy(player), "Link started without X4");
        var battery = new ItemStack(KvnMod.SWIFT_BATTERY.get(), 2);
        player.setItemInHand(HAND, battery);
        craft.interact(player, HAND);
        craft.interact(player, HAND);
        test.assertTrue(craft.signal() && battery.getCount() == 1, "X4 consumption");
        test.assertTrue(craft.flightMass() == Swift.EMPTY_MASS, "Wrong mass without a payload");
        player.setItemInHand(HAND, ItemStack.EMPTY);
        FpvGoggles.togglePreview(player, goggles);
        test.assertTrue(FlightControl.find(test.getLevel(), goggles) == craft && craft.power() == 0, "FPV preview");
        FpvGoggles.togglePreview(player, goggles);
        player.setItemInHand(HAND, radio);
        FlightControl.activate(player, radio, craft);
        test.assertTrue(craft.controlledBy(player) && craft.power() == 50 && craft.cableAnchor().isEmpty(),
                "Cannot start battery-only Swift on TX12");
        craft.steer(player, 1, 0, 0, 0);
        craft.tick();
        test.assertTrue(craft.defaultFlightMode() == 0 && craft.telemetry()[30] == 0,
                "Swift must start in ACRO without a mode packet");
        double firstRpm = craft.telemetry()[12];
        for (int tick = 0; tick < 7; tick++) {
            craft.steer(player, 1, 0, 0, 0);
            craft.tick();
        }
        test.assertTrue(firstRpm > 0 && craft.telemetry()[12] > firstRpm && craft.getDeltaMovement().y > 0,
                "Cannot take off after motor spool-up " + craft.getDeltaMovement());
        craft.setDeltaMovement(0, -0.8, 0);
        craft.tick();
        test.assertTrue(craft.isAlive() && craft.verticalCollision, "Unloaded impact failed " + craft.getDeltaMovement());
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void swiftAssembly(GameTestHelper test) {
        var player = pilot(test);
        var craft = place(test, player);
        player.setItemInHand(HAND, new ItemStack(KvnMod.SWIFT_BATTERY.get()));
        craft.interact(player, HAND);
        var masses = new HashSet<Double>();
        var stranger = pilot(test);
        double frameY = craft.getY()+craft.pivot();
        for (var item : KvnMod.SWIFT_PODS) {
            var pod = new ItemStack(item.get(), 2);
            player.setItemInHand(HAND, pod);
            aim(player, craft);
            craft.interact(player, HAND);
            test.assertTrue(craft.payload().is(item.get()), "First click failed for " + item.get());
            for(int tick=0;tick<6;tick++) craft.tick();
            assertSupported(test,craft,OrientedBox.Part.MOTOR);
            test.assertTrue(Math.abs(craft.getY()+craft.pivot()-frameY)<.002, "Pod lifted the motors");
            aim(player, craft);
            craft.interact(player, HAND);
            test.assertTrue(craft.payload().is(item.get()) && pod.getCount() == 1, "Duplicate insert for " + item.get());
            test.assertTrue(craft.flightMass() > Swift.EMPTY_MASS && craft.flightMass() <= Swift.EMPTY_MASS + .110, "Incorrect mass");
            masses.add(craft.flightMass());
            var copy = new Swift(KvnMod.SWIFT_ENTITY.get(), test.getLevel());
            copy.load(craft.saveWithoutId(new CompoundTag()));
            test.assertTrue(copy.signal() && copy.payload().is(item.get()) && copy.flightMass() == craft.flightMass(),
                    "Equipment lost on reload");
            var hull = new Airframe(craft, 1);
            test.assertTrue(hull.boxes().stream().anyMatch(b -> b.part == OrientedBox.Part.POD)
                    && Math.abs(hull.bounds().minY - craft.getY()) < 0.0005,
                    "Missing or floating pod, gap " + (hull.bounds().minY - craft.getY()));
            aim(stranger, craft);
            craft.interact(stranger, HAND);
            test.assertTrue(craft.isAlive() && stranger.getMainHandItem().isEmpty(), "Foreign pickup");
            player.setShiftKeyDown(true);
            player.setItemInHand(HAND, ItemStack.EMPTY);
            craft.interact(player, HAND);
            test.assertTrue(player.getMainHandItem().is(item.get()) && craft.payload().isEmpty()
                    && craft.signal(), "Unable to remove just the payload");
            assertSupported(test,craft,OrientedBox.Part.MOTOR);
            player.setShiftKeyDown(false);
        }
        test.assertTrue(masses.size() == 8, "Missing Swift variant");
        player.setItemInHand(HAND, ItemStack.EMPTY);
        player.setShiftKeyDown(true);
        aim(player, craft);
        craft.interact(player, HAND);
        test.assertTrue(!craft.signal() && player.getMainHandItem().is(KvnMod.SWIFT_BATTERY.get()), "X4 removal");
        player.setShiftKeyDown(false);
        craft.interact(player, HAND);
        player.setItemInHand(HAND, new ItemStack(KvnMod.SWIFT_PODS.getLast().get()));
        aim(player, craft);
        craft.interact(player, HAND);
        player.setItemInHand(HAND, ItemStack.EMPTY);
        aim(player, craft);
        craft.interact(player, HAND);
        test.assertTrue(craft.isRemoved() && player.getMainHandItem().is(KvnMod.SWIFT.get())
                && player.getInventory().countItem(KvnMod.SWIFT_BATTERY.get()) == 1
                && player.getInventory().countItem(KvnMod.SWIFT_PODS.getLast().get()) == 1,
                "Pickup did not return frame, X4 and pod");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void swiftCharges(GameTestHelper test) {
        for (var item : KvnMod.SWIFT_PODS) {
            var pod = (Swift.Pod)item.get();
            var expected = switch (pod.getDescriptionId()) {
                case "item.kvn.swift_standard", "item.kvn.swift_umber_copper" -> Grenade.Kind.PG_7;
                case "item.kvn.swift_compact", "item.kvn.swift_compact_copper", "item.kvn.swift_copper" -> Grenade.Kind.PG_7VL;
                case "item.kvn.swift_rib_spring", "item.kvn.swift_rib_copper" -> Grenade.Kind.OFSP_25;
                case "item.kvn.swift_tbg_7_copper" -> Grenade.Kind.TBG_7V;
                default -> throw new AssertionError(pod);
            };
            test.assertTrue(pod.kind == expected, "Wrong charge for " + pod);
        }
        float size = 0;
        for (var kind : List.of(Grenade.Kind.PG_7, Grenade.Kind.OFSP_25, Grenade.Kind.PG_7VL, Grenade.Kind.TBG_7V)) {
            test.assertTrue(kind.particleSize() > size, "Particle scale for " + kind);
            size = kind.particleSize();
            var impact = new SkyBurst(13, SkyBurst.Kind.SOIL, Vec3.ZERO, new Vec3(0, 1, 0));
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                for (var origin : List.of(GrenadeBurst.Origin.KVN, GrenadeBurst.Origin.FPV)) {
                    var burst = new GrenadeBurst(impact.point(), kind, List.of(), impact, origin);
                    burst.write(buf);
                    test.assertTrue(burst.equals(GrenadeBurst.read(buf)) && !buf.isReadable(), "Burst packet for " + origin + " " + kind);
                }
                var grenade = new GrenadeBurst(Vec3.ZERO, Grenade.Kind.VOG, List.of(new Vec3(0, 0, 2)));
                grenade.write(buf);
                test.assertTrue(grenade.equals(GrenadeBurst.read(buf)) && !buf.isReadable(), "Grenade packet");
            } finally {
                buf.release();
            }
        }
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void swiftDirectionalBlast(GameTestHelper test) {
        var player = pilot(test);
        var craft = place(test, player);
        player.setItemInHand(HAND, new ItemStack(KvnMod.SWIFT_PODS.getFirst().get()));
        craft.interact(player, HAND);
        // The new standard Swift radius reaches 2.67 blocks. Compare directional
        // damage at equal ranges inside it and verify the previous edge is clear.
        var front = test.spawn(EntityType.IRON_GOLEM, 5, 3, 7);
        var rear = test.spawn(EntityType.IRON_GOLEM, 5, 3, 3);
        var outside = test.spawn(EntityType.IRON_GOLEM, 8, 3, 5);
        craft.detonate(test.getLevel(), 0, craft.position().add(0, 0.3, 0), player);
        test.assertTrue(front.getHealth() < rear.getHealth() && rear.getHealth() < rear.getMaxHealth(),
                "Shaped charge should deal more damage in front of the frame");
        test.assertTrue(outside.getHealth()==outside.getMaxHealth(),"Swift still damages the old radius");
        test.succeed();
    }

    @GameTest(template = "flight")
    public static void swiftLoadedCrash(GameTestHelper test) {
        var player = pilot(test);
        var craft = place(test, player);
        player.getAbilities().instabuild = true;
        var pod = new ItemStack(KvnMod.SWIFT_PODS.getFirst().get());
        player.setItemInHand(HAND, pod);
        craft.interact(player, HAND);
        test.assertTrue(!pod.isEmpty() && !craft.payload().isEmpty() && !craft.signal(), "Creative installation");
        aim(player, craft);
        player.setItemInHand(HAND, new ItemStack(KvnMod.SWIFT_BATTERY.get()));
        craft.interact(player, HAND);
        test.assertTrue(craft.signal(), "Cannot install the battery last");
        craft.setDeltaMovement(0, -0.8, 0);
        craft.tick();
        test.assertTrue(craft.isRemoved(), "A loaded Swift survived a hard collision");
        test.succeed();
    }
}
