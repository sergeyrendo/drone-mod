package dev.kvn;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashSet;
import java.util.UUID;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class SwiftGameTests {
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;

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
        test.setBlock(5, 2, 5, Blocks.STONE);
        BlockPos floor = test.absolutePos(new BlockPos(5, 2, 5));
        Vec3 base = Vec3.atBottomCenterOf(floor.above());
        player.moveTo(base.x, base.y, base.z - 2, 0, 38);
        var frame = new ItemStack(KvnMod.SWIFT.get());
        player.setItemInHand(HAND, frame);
        frame.getItem().useOn(new UseOnContext(player, HAND, new BlockHitResult(base, Direction.UP, floor, false)));
        test.assertTrue(frame.isEmpty(), "Frame not placed");
        var craft = test.getLevel().getEntitiesOfClass(Swift.class, new AABB(floor.above())).getFirst();
        craft.tick();
        test.assertTrue(craft.onGround() && !craft.signal() && craft.payload().isEmpty(), "Expected an empty frame");
        aim(player, craft);
        return craft;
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
        test.assertTrue(craft.getDeltaMovement().y > 0, "Cannot take off");
        craft.setDeltaMovement(0, -0.8, 0);
        craft.tick();
        test.assertTrue(craft.isAlive() && craft.onGround(), "Unloaded crash exploded");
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
        for (var item : KvnMod.SWIFT_PODS) {
            var pod = new ItemStack(item.get(), 2);
            player.setItemInHand(HAND, pod);
            aim(player, craft);
            craft.interact(player, HAND);
            test.assertTrue(craft.payload().is(item.get()), "First click failed for " + item.get());
            aim(player, craft);
            craft.interact(player, HAND);
            test.assertTrue(craft.payload().is(item.get()) && pod.getCount() == 1, "Duplicate insert for " + item.get());
            test.assertTrue(craft.flightMass() > Swift.EMPTY_MASS && craft.flightMass() < 1.18, "Incorrect mass");
            masses.add(craft.flightMass());
            var copy = new Swift(KvnMod.SWIFT_ENTITY.get(), test.getLevel());
            copy.load(craft.saveWithoutId(new CompoundTag()));
            test.assertTrue(copy.signal() && copy.payload().is(item.get()) && copy.flightMass() == craft.flightMass(),
                    "Equipment lost on reload");
            var hull = new Airframe(craft, 1);
            test.assertTrue(hull.boxes().stream().anyMatch(b -> b.part == OrientedBox.Part.POD)
                    && Math.abs(hull.bounds().minY - craft.getY()) < 1e-6, "Missing or floating pod");
            aim(stranger, craft);
            craft.interact(stranger, HAND);
            test.assertTrue(craft.isAlive() && stranger.getMainHandItem().isEmpty(), "Foreign pickup");
            player.setShiftKeyDown(true);
            player.setItemInHand(HAND, ItemStack.EMPTY);
            craft.interact(player, HAND);
            test.assertTrue(player.getMainHandItem().is(item.get()) && craft.payload().isEmpty()
                    && craft.signal(), "Unable to remove just the payload");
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
