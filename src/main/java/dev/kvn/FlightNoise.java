package dev.kvn;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Audio outside the visual tracking window never needs terrain, entity spawns or fragment paths. */
public final class FlightNoise {
    private FlightNoise() {}

    public enum Source {
        KVN, SWIFT, MAVIC, HORNET, LANCET, BULAVA, IGLA;

        public static Source of(Drone drone) {
            if (drone instanceof Hornet wing) return switch (wing.variant()) {
                case HORNET -> HORNET;
                case LANCET -> LANCET;
                case BULAVA -> BULAVA;
            };
            return drone instanceof Mavic ? MAVIC : drone instanceof Swift ? SWIFT : KVN;
        }

        public KvnMod.Motor motor() {
            return switch (this) {
                case KVN -> KvnMod.KVN_MOTOR;
                case SWIFT -> KvnMod.FPV_MOTOR;
                case MAVIC -> KvnMod.MAVIC_MOTOR;
                case HORNET -> KvnMod.HORNET_MOTOR;
                case LANCET -> KvnMod.LANCET_MOTOR;
                case BULAVA -> KvnMod.BULAVA_MOTOR;
                case IGLA -> throw new IllegalStateException("Igla has no rotor");
            };
        }

        public int radius() {
            return this==IGLA ? KvnMod.IGLA_MOTOR_RANGE : motor().radius();
        }
    }

    public record Engine(int id,Source source,Vec3 point,int rpm) implements CustomPacketPayload {
        @Override public Type<Engine> type() { return FlightControl.ENGINE; }
        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(id);
            buf.writeEnum(source);
            buf.writeVec3(point);
            buf.writeShort(rpm);
        }
        static Engine read(FriendlyByteBuf buf) {
            return new Engine(buf.readVarInt(),buf.readEnum(Source.class),buf.readVec3(),buf.readUnsignedShort());
        }
    }

    public enum Blast { KVN, SWIFT, WING, DROP, AIR }

    public record Report(Vec3 point,Blast blast,float scale) implements CustomPacketPayload {
        @Override public Type<Report> type() { return FlightControl.REPORT; }
        public KvnMod.FlightSound sound() {
            return switch (blast) {
                case KVN -> KvnMod.KVN_BLAST;
                case SWIFT -> KvnMod.FPV_BLAST;
                case WING -> KvnMod.HORNET_BLAST;
                case DROP -> KvnMod.DROP_BLAST;
                case AIR -> KvnMod.AIR_BLAST;
            };
        }
        void write(FriendlyByteBuf buf) {
            buf.writeVec3(point);
            buf.writeEnum(blast);
            buf.writeFloat(scale);
        }
        static Report read(FriendlyByteBuf buf) {
            return new Report(buf.readVec3(),buf.readEnum(Blast.class),buf.readFloat());
        }
        // Called only when this listener didn't receive the regular visual event.
        void send(ServerPlayer player) {
            int range=sound().radius();
            if (player.getEyePosition().distanceToSqr(point)<range*range
                    && NetworkRegistry.hasChannel(player.connection,type().id()))
                PacketDistributor.sendToPlayer(player,this);
        }
    }

    // A few samples per second let a distant listener follow the sound even with low render distance.
    public static final int INTERVAL=5;
    static void engines(Entity e) {
        if ((e.tickCount+e.getId())%INTERVAL!=0 || e.isSilent() || e.isRemoved()
                || !(e.level() instanceof ServerLevel level)) return;
        Source source=Source.IGLA;
        int rpm=0;
        if (e instanceof Drone drone) {
            source=Source.of(drone);
            double[] state=drone.telemetry();
            for (int i=0;i<4;i++) rpm+=Math.clamp(Math.round(state[12+i]),0,20400);
            if (!(drone instanceof Hornet)) rpm/=4;
            if (rpm<120) return;
        }
        int radius=source.radius()+32;
        Engine sample=null;
        for (var player:level.players()) {
            double d=player.distanceToSqr(e);
            if (d<64*64 || d>=radius*radius || !e.broadcastToPlayer(player) || e.isInvisibleTo(player)
                    || !NetworkRegistry.hasChannel(player.connection,FlightControl.ENGINE.id())) continue;
            if (sample==null) sample=new Engine(e.getId(),source,e.position().add(0,e.getBbHeight()*.5,0),Math.min(65535,rpm));
            PacketDistributor.sendToPlayer(player,sample);
        }
    }
}
