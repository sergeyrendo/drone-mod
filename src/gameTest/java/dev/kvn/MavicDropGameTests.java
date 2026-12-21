package dev.kvn;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaternionf;

import java.util.UUID;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class MavicDropGameTests {
    @GameTest(template = "flight")
    public static void dropFromDrum(GameTestHelper test) {
        var level = test.getLevel();
        var pilot = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "drop-test"));
        var drop = new FlightControl.Keys(false, false, 0, 0, 0, 0, 0, true);
        for (int type = 1; type <= 3; type++) {
            for (int slot = 0; slot < Drum.SIZE; slot++) {
                var craft = test.spawn(KvnMod.MAVIC_ENTITY.get(), 5, 6, 5);
                craft.connect(pilot);
                craft.drum.setItem(slot, Drum.round(type));
                craft.setYRot(90);
                Vec3 velocity = slot % 2 == 0 ? Vec3.ZERO : new Vec3(0.23, 0, -0.12);
                craft.setDeltaMovement(velocity);
                craft.getEntityData().set(Drone.ROTATION, new Quaternionf().rotateX(0.95f));
                var pod = new Airframe(craft, 1).boxes().stream()
                        .filter(box -> box.part == OrientedBox.Part.POD).findFirst().orElseThrow();
                craft.input(pilot, drop);
                var rounds = level.getEntitiesOfClass(Grenade.class, craft.getBoundingBox().inflate(1),
                        grenade -> grenade.getOwner() == pilot);
                test.assertTrue(rounds.size() == 1 && craft.load() == 0, "Expected one release from slot " + slot);
                var round = rounds.getFirst();
                test.assertTrue(Drum.type(round.getItem()) == type && !round.isNoGravity(), "Wrong round or gravity");
                test.assertTrue(round.getBoundingBox().getCenter().distanceTo(pod.center) < 0.02,
                        "Drop missed the occupied slot " + slot);
                Vec3 start = round.position();
                test.assertTrue(round.getDeltaMovement().distanceToSqr(velocity.add(0, -0.06, 0)) < 1e-10,
                        "Camera changed release velocity");
                round.tick();
                test.assertTrue(round.getY() < start.y && round.getDeltaMovement().y < -0.06, "No free fall");
                round.discard();
                craft.discard();
            }
        }
        test.succeed();
    }
}
