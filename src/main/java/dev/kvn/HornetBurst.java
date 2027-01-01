package dev.kvn;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Quaternionf;

/** Snapshot before removal. The aircraft may already be outside entity tracking range. */
public record HornetBurst(int id, WingVariant variant, Vec3 center, Vec3 velocity, Quaternionf rotation,
                          float rotor, boolean propeller, boolean wreck, int[] cuts) implements CustomPacketPayload {
    @Override public Type<HornetBurst> type() { return FlightControl.HORNET_BURST; }

    static void send(ServerLevel level, Hornet plane, boolean wreck) {
        var pose = plane.modelPose(1);
        var center = plane.position().add(0,plane.variant().pivot(),0).add(pose.offset());
        var burst = new HornetBurst(plane.getId(), plane.variant(), center,
                plane.getDeltaMovement(), pose.rotation(), plane.rotorAngle(1), !plane.brokenRotor(0), wreck,
                plane.holes());
        if (!wreck) GroundBurst.send(level,plane,burst.center,1.55f,.95,SkyBurst.VIEW_RANGE);
        var audio=new FlightNoise.Report(burst.center,FlightNoise.Blast.wing(burst.variant),1);
        for (var player : level.players()) {
            if (player.distanceToSqr(burst.center) <= SkyBurst.VIEW_RANGE * SkyBurst.VIEW_RANGE
                    || DroneView.cameraSees(player,burst.center,SkyBurst.VIEW_RANGE) || plane.controlledBy(player)) {
                PacketDistributor.sendToPlayer(player, burst);
            } else if (!wreck) {
                audio.send(player);
            }
        }
    }

    void write(FriendlyByteBuf buf) {
        buf.writeVarInt(id);
        buf.writeEnum(variant);
        buf.writeVec3(center);
        buf.writeVec3(velocity);
        buf.writeQuaternion(rotation);
        buf.writeFloat(rotor);
        buf.writeBoolean(propeller);
        buf.writeBoolean(wreck);
        buf.writeVarIntArray(cuts);
    }

    static HornetBurst read(FriendlyByteBuf buf) {
        return new HornetBurst(buf.readVarInt(), buf.readEnum(WingVariant.class), buf.readVec3(), buf.readVec3(), buf.readQuaternion(),
                buf.readFloat(), buf.readBoolean(), buf.readBoolean(), buf.readVarIntArray(24));
    }
}
