package dev.kvn;

import dev.kvn.FlightControl.Keys;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Two server players with local packet sinks. Exercise the wire format and
 * the actual server handler without a client login or network transport. */
@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public class FlightNetworkGameTests {
    private static final StreamCodec<FriendlyByteBuf, Keys> CODEC = StreamCodec.ofMember(Keys::write, Keys::new);
    private static final Keys TOGGLE = new Keys(true, false, 0, 0, 0, 0, 0, false);

    private static Keys wire(GameTestHelper test, Keys input) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CODEC.encode(buffer, input);
            Keys decoded = CODEC.decode(buffer);
            test.assertTrue(!buffer.isReadable(), "Trailing bytes in control packet");
            return decoded;
        } finally {
            buffer.release();
        }
    }

    private static ItemStack connect(GameTestHelper test, ServerPlayer player, Mavic craft) {
        var radio = new ItemStack(KvnMod.RC_PRO.get());
        StackData.update(radio, tag -> tag.putUUID("Drone", craft.getUUID()));
        player.setItemInHand(InteractionHand.MAIN_HAND, radio);
        wire(test, TOGGLE).handle(player);
        test.assertTrue(craft.controlledBy(player) && FlightControl.linked(radio, craft), "RC activation failed");
        return radio;
    }

    @GameTest(template = "flight")
    public static void twoPilotsKeepSeparateFlightControls(GameTestHelper test) {
        var level = test.getLevel();
        var first = KvnGameTests.crewMember(test);
        var second = KvnGameTests.crewMember(test);
        first.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(2, 2, 2))));
        second.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(8, 2, 2))));
        var a = test.spawn(KvnMod.MAVIC_ENTITY.get(), 3, 5, 6);
        var b = test.spawn(KvnMod.MAVIC_ENTITY.get(), 8, 5, 6);
        level.addNewPlayer(first);
        level.addNewPlayer(second);
        try {
            var original = connect(test, first, a);
            var clone = original.copy();
            second.setItemInHand(InteractionHand.MAIN_HAND, clone);
            test.assertTrue(FlightControl.find(level, clone) == a, "Copy must point at the same live entity");
            var climb = new Keys(false, false, 0, 0, 0, 0, 0, false,
                    5, .8f, .15f, .2f, -.1f, .05f, .25f, 1.2f, .9f, 1.1f);
            var descend = new Keys(false, false, 0, 0, 0, 0, 0, false,
                    3, -.65f, -.1f, -.2f, .1f, .06f, .2f, .8f, 1.3f, .7f);
            test.assertTrue(wire(test, climb).equals(climb) && wire(test, descend).equals(descend),
                    "Mode, analog channels or rate settings changed on the wire");
            wire(test, climb).handle(first);
            int accepted = a.lastInput;
            a.tickCount++;
            wire(test, descend).handle(second);
            test.assertTrue(a.lastInput == accepted && a.controlledBy(first), "Copied RC gained access to the pilot link");
            for (var invalid : new Keys[]{
                    new Keys(false, false, 0, 0, Float.NaN, 0, 0, false),
                    new Keys(false, false, 0, 0, 0, Float.POSITIVE_INFINITY, 0, false),
                    new Keys(false, false, 0, 0, 0, 0, 0, false, 6, 0, 0, 0, 0, 0, 0, 1, 1, 1),
                    new Keys(false, false, 0, 0, 0, 0, 0, false, 3, 1.01f, 0, 0, 0, 0, 0, 1, 1, 1)}) {
                wire(test, invalid).handle(first);
                test.assertTrue(a.lastInput == accepted, "Invalid command refreshed the link");
            }
            a.tick();
            test.assertTrue(a.telemetry()[30] == 5 && a.flight.in[19] == climb.throttleStick(),
                    "Rejected packet replaced the pilot's pending flight command");
            wire(test, TOGGLE).handle(second);
            wire(test, TOGGLE).handle(second);
            test.assertTrue(!FlightControl.powered(clone) && a.controlledBy(first) && FlightControl.linked(original, a),
                    "Reactivation of cloned radio stole the link");

            connect(test, second, b);
            for (int i = 0; i < 12; i++) {
                a.tickCount++;
                b.tickCount++;
                wire(test, climb).handle(first);
                wire(test, descend).handle(second);
                a.tick();
                b.tick();
            }
            test.assertTrue(a.controlledBy(first) && b.controlledBy(second)
                    && a.telemetry()[30] == 5 && b.telemetry()[30] == 3
                    && a.getDeltaMovement().y > 0 && b.getDeltaMovement().y < 0,
                    "Concurrent climb and descent did not reach independent aircraft");
            wire(test, TOGGLE).handle(first);
            a.tick();
            test.assertTrue(!a.controlledBy(first) && b.controlledBy(second), "Disconnect crossed pilot links");
            wire(test, TOGGLE).handle(first);
            test.assertTrue(a.controlledBy(first) && b.controlledBy(second), "Owner could not reconnect in flight");
        } finally {
            a.discard();
            b.discard();
            level.removePlayerImmediately(second, Entity.RemovalReason.DISCARDED);
            level.removePlayerImmediately(first, Entity.RemovalReason.DISCARDED);
        }
        test.succeed();
    }
}
