package dev.kvn;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

import java.util.Arrays;
import java.util.List;

/** A passive receiver. Neither its item nor its packets carry a controller pairing. */
public final class Chuyka extends Item {
    Chuyka() { super(new Properties().stacksTo(1)); }

    public enum Tuning implements CustomPacketPayload {
        TOGGLE, PREVIOUS, NEXT;
        @Override public Type<Tuning> type() { return FlightControl.TUNING; }
    }

    public record Reading(long start, boolean manual, int channel, int target, byte[] levels, int pulses)
            implements CustomPacketPayload {
        @Override public Type<Reading> type() { return FlightControl.READING; }

        void write(FriendlyByteBuf buf) {
            buf.writeLong(start).writeBoolean(manual).writeByte(channel).writeInt(target).writeByte(pulses);
            buf.writeBytes(levels);
        }

        static Reading read(FriendlyByteBuf buf) {
            long start = buf.readLong();
            boolean manual = buf.readBoolean();
            int channel = buf.readByte(), target = buf.readInt(), pulses = buf.readByte();
            byte[] levels = new byte[ChuykaScan.CHANNELS];
            buf.readBytes(levels);
            return new Reading(start, manual, channel, target, levels, pulses);
        }
    }

    static final class Receiver {
        private final long start;
        private List<Swift> detected = List.of();
        private final ChuykaScan scan = new ChuykaScan();
        private Reading last;
        private boolean changed;
        private Drone camera;

        Receiver(ServerPlayer player) {
            start = player.level().getGameTime();
        }

        void tune(ServerPlayer player, Tuning action) {
            if (action == Tuning.TOGGLE) scan.toggle(ChuykaScan.sweep(player.level().getGameTime() - start));
            else scan.step(action == Tuning.NEXT ? 1 : -1);
            changed = true;
        }

        private static boolean inRange(ServerPlayer player, Drone drone) {
            return drone.level() == player.level() && drone.analogVideo()
                    && drone.distanceToSqr(player) <= ChuykaScan.RANGE * ChuykaScan.RANGE;
        }

        Drone tick(ServerPlayer player) {
            long age = player.level().getGameTime() - start;
            boolean refresh = last == null || changed || age % ChuykaScan.SEARCH_TICKS == 0;
            // Check the live camera every tick, even between signal strength updates.
            if (!refresh && age % 5 != 0 && (camera == null || inRange(player, camera))) return camera;
            if (refresh) {
                // Search all bands together. VRX still locks only to the selected channel.
                detected = player.level().getEntitiesOfClass(Swift.class,
                        player.getBoundingBox().inflate(ChuykaScan.RANGE));
            }
            scan.begin();
            for (Swift d : detected) {
                if (inRange(player, d)) scan.add(d.videoChannel(), d.getId(), d.distanceToSqr(player));
            }
            int pulses = scan.finish();
            camera = null;
            for (Swift d : detected) if (d.getId() == scan.target()) camera = d;
            byte[] levels = scan.levels();
            if (refresh || last.target != scan.target()
                    || pulses > 0 || !Arrays.equals(levels, last.levels)) {
                last = new Reading(start, scan.manual(), scan.tuned(), scan.target(), levels, pulses);
                FlightControl.reading(player, last);
            }
            changed = false;
            return camera;
        }
    }
}
