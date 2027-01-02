package dev.kvn;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Audio outside the visual tracking window never needs terrain, entity spawns or fragment paths. */
public final class FlightNoise {
    private FlightNoise() {}

    public enum Source {
        KVN, SWIFT, MAVIC, HORNET, LANCET, BULAVA, IGLA, GERAN_2, GERAN_4;

        public static Source of(Drone drone) {
            if (drone instanceof Hornet wing) return switch (wing.variant()) {
                case HORNET -> HORNET;
                case LANCET, DARTS_WHITE, DARTS_BLACK, MOLNIYA_1_LITE -> LANCET;
                case BULAVA, DARTS_TWIN_WHITE, DARTS_TWIN_BLACK -> BULAVA;
                case GERAN_2_WHITE, GERAN_2_BLACK -> GERAN_2;
                case GERAN_4 -> GERAN_4;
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
                case GERAN_2 -> KvnMod.GERAN_2_MOTOR;
                case GERAN_4 -> KvnMod.GERAN_4_MOTOR;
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

    public enum Blast {
        KVN, SWIFT, WING, DROP, AIR, SWIFT_VL, SWIFT_OFSP, SWIFT_TBG, LANCET, BULAVA, VOG, VOG17, MAVIC_OFSP;

        public static Blast wing(WingVariant variant) {
            return switch (variant) {
                case HORNET -> WING;
                case LANCET, DARTS_WHITE, DARTS_BLACK, MOLNIYA_1_LITE -> LANCET;
                case BULAVA, DARTS_TWIN_WHITE, DARTS_TWIN_BLACK, GERAN_2_WHITE, GERAN_2_BLACK, GERAN_4 -> BULAVA;
            };
        }

        // KVN's block selector does not survive conversion to a flying drone.
        // Its generic OFSP marker must not change the airframe's sound.
        public static Blast of(GrenadeBurst burst) {
            return switch (burst.origin()) {
                case KVN -> KVN;
                case FPV -> switch (burst.kind()) {
                    case PG_7VL -> SWIFT_VL;
                    case OFSP_25 -> SWIFT_OFSP;
                    case TBG_7V -> SWIFT_TBG;
                    default -> SWIFT;
                };
                case GRENADE -> switch (burst.kind()) {
                    case VOG -> VOG;
                    case VOG_17 -> VOG17;
                    case OFSP_25 -> burst.iglaImpact() ? AIR : MAVIC_OFSP;
                    default -> DROP;
                };
            };
        }

        public KvnMod.FlightSound sound() {
            return switch (this) {
                case KVN -> KvnMod.KVN_BLAST;
                case SWIFT -> KvnMod.FPV_BLAST;
                case SWIFT_VL -> KvnMod.SWIFT_VL;
                case SWIFT_OFSP -> KvnMod.SWIFT_OFSP;
                case SWIFT_TBG -> KvnMod.SWIFT_TBG;
                case WING -> KvnMod.HORNET_BLAST;
                case LANCET -> KvnMod.LANCET_BLAST;
                case BULAVA -> KvnMod.BULAVA_BLAST;
                case VOG -> KvnMod.VOG_BLAST;
                case VOG17 -> KvnMod.VOG17_BLAST;
                case MAVIC_OFSP -> KvnMod.MAVIC_OFSP;
                case DROP -> KvnMod.DROP_BLAST;
                case AIR -> KvnMod.AIR_BLAST;
            };
        }
    }

    public record Report(Vec3 point,Blast blast,float scale) implements CustomPacketPayload {
        @Override public Type<Report> type() { return FlightControl.REPORT; }
        public KvnMod.FlightSound sound() {
            return blast.sound();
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
                    && FlightControl.supports(player,type()))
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
            if (drone instanceof Hornet wing) rpm=Math.round(wing.audible((float)Math.clamp(state[12],0,20400)));
            else {
                for (int i=0;i<4;i++) rpm+=Math.clamp(Math.round(state[12+i]),0,20400);
                rpm/=4;
            }
            if (rpm<120) return;
        }
        int radius=source.radius()+32;
        Engine sample=null;
        for (var player:level.players()) {
            double d=player.distanceToSqr(e);
            if (d<64*64 || d>=radius*radius || !e.broadcastToPlayer(player) || e.isInvisibleTo(player)
                    || !FlightControl.supports(player,FlightControl.ENGINE)) continue;
            if (sample==null) sample=new Engine(e.getId(),source,e.position().add(0,e.getBbHeight()*.5,0),Math.min(65535,rpm));
            PacketDistributor.sendToPlayer(player,sample);
        }
    }
}
