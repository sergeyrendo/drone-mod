package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Quaternionf;

/** Snapshot before removal. The aircraft may already be outside entity tracking range. */
public record HornetBurst(int id, WingVariant variant, Vec3 center, Vec3 velocity, Quaternionf rotation,
                          float rotor, boolean propeller, Damage damage, int torn, int[] cuts) implements CustomPacketPayload {
    /**
     * WRECK is a crash without an explosion: a Geran stays whole on the ground, lighter aircraft fall apart.
     * BLAST breaks the hull at the seams, SCRAPS rips it into small pieces.
     */
    public enum Damage { WRECK, BLAST, SCRAPS }

    public boolean wreck() { return damage == Damage.WRECK; }

    @Override public Type<HornetBurst> type() { return FlightControl.HORNET_BURST; }

    static HornetBurst of(Hornet plane, Damage damage) {
        var pose = plane.modelPose(1);
        var center = plane.position().add(0,plane.variant().pivot(),0).add(pose.offset());
        return new HornetBurst(plane.getId(), plane.variant(), center,
                plane.getDeltaMovement(), pose.rotation(), plane.rotorAngle(1), !plane.brokenRotor(0), damage,
                plane.torn(), plane.holes());
    }

    /** All viewers break the aircraft along the same lines, without sending per-piece data. */
    public long seed() { return id*0x9e3779b97f4a7c15L ^ BlockPos.containing(center).asLong(); }

    void send(ServerLevel level, Entity source) {
        if (!wreck()) {
            if (variant==WingVariant.GERAN_4) {
                // In a steep dive the centre of the hull is still high above the ground. Look for the
                // contact below the front half, past the depth of the nose in case it hits an old crater.
                var nose=OrientedBox.rotate(rotation,new Vec3(0,0,variant.extents().z));
                GroundBurst.send(level,source,center.add(nose.x*.5,0,nose.z*.5),GroundBurst.HEAVY,
                        1+1.5*Math.max(0,-nose.y),SkyBurst.VIEW_RANGE);
            } else GroundBurst.send(level,source,center,1.55f,.95,SkyBurst.VIEW_RANGE);
        }
        var audio=new FlightNoise.Report(center,FlightNoise.Blast.wing(variant),1);
        for (var player : level.players()) {
            if (player.distanceToSqr(center) <= SkyBurst.VIEW_RANGE * SkyBurst.VIEW_RANGE
                    || DroneView.cameraSees(player,center,SkyBurst.VIEW_RANGE)
                    || source instanceof Drone plane && plane.controlledBy(player)) {
                PacketDistributor.sendToPlayer(player, this);
            } else if (!wreck()) {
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
        buf.writeEnum(damage);
        buf.writeByte(torn);
        buf.writeVarIntArray(cuts);
    }

    static HornetBurst read(FriendlyByteBuf buf) {
        return new HornetBurst(buf.readVarInt(), buf.readEnum(WingVariant.class), buf.readVec3(), buf.readVec3(), buf.readQuaternion(),
                buf.readFloat(), buf.readBoolean(), buf.readEnum(Damage.class), buf.readByte(), buf.readVarIntArray(4*Hornet.MAX_HOLES));
    }
}
