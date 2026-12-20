package dev.kvn;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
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
        private final List<Drone> detected = new ArrayList<>();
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

        private void sample(ServerPlayer player, int band) {
            detected.removeIf(d -> ChuykaScan.band(d.videoChannel()) == band);
            detected.addAll(player.level().getEntitiesOfClass(Drone.class,
                    player.getBoundingBox().inflate(ChuykaScan.RANGE),
                    d -> ChuykaScan.band(d.videoChannel()) == band && inRange(player, d)));
        }

        Drone tick(ServerPlayer player) {
            long age = player.level().getGameTime() - start;
            boolean sweep = age % ChuykaScan.BAND_TICKS == 0;
            // Validate the active camera every tick, including between antenna sweeps.
            if (!changed && age % 5 != 0 && (camera == null || inRange(player, camera))) return camera;
            if (sweep) sample(player, ChuykaScan.sweep(age));
            if (scan.manual() && (changed || age % 20 == 0)
                    && !(sweep && scan.manualBand() == ChuykaScan.sweep(age))) sample(player, scan.manualBand());
            detected.removeIf(d -> !inRange(player, d));
            scan.begin();
            for (Drone d : detected) scan.add(d.videoChannel(), d.getId(), d.distanceToSqr(player));
            int pulses = scan.finish();
            camera = null;
            for (Drone d : detected) if (d.getId() == scan.target()) camera = d;
            byte[] levels = scan.levels();
            if (changed || sweep || last == null || last.target != scan.target()
                    || pulses > 0 || !Arrays.equals(levels, last.levels)) {
                last = new Reading(start, scan.manual(), scan.tuned(), scan.target(), levels, pulses);
                FlightControl.reading(player, last);
            }
            changed = false;
            return camera;
        }
    }
}
