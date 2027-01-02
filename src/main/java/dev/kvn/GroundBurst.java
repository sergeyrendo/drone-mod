package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Preserve the point of contact before the crater removes its own floor.
 * Drone and cannon rounds already carry the hit material in their SkyBurst. */
public record GroundBurst(Vec3 point, SkyBurst.Kind material,float scale) implements CustomPacketPayload {
    /** From this scale on, the ground contact draws the whole blast and not only its dust. */
    static final float HEAVY=3;

    public boolean heavy() { return scale>=HEAVY; }

    @Override public Type<GroundBurst> type() { return FlightControl.GROUND_BURST; }

    static GroundBurst sample(ServerLevel level,Entity source,Vec3 p,float scale,double reach) {
        if (!level.getFluidState(BlockPos.containing(p)).isEmpty()) return null;
        var face=level.clip(new ClipContext(p.add(0,.08,0),p.subtract(0,reach,0),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,source));
        if (face.getType()!=HitResult.Type.BLOCK || face.getDirection()!=Direction.UP
                || !level.getFluidState(face.getBlockPos()).isEmpty()) return null;
        var contact=face.getLocation();
        var kind=SkyBurst.material(level,face.getBlockPos());
        return kind==SkyBurst.Kind.SOIL || kind==SkyBurst.Kind.STONE ? new GroundBurst(contact,kind,scale) : null;
    }

    static void send(ServerLevel level,Entity source,Vec3 p,float scale,double reach,int range) {
        var ground=sample(level,source,p,scale,reach);
        if (ground==null) return;
        for (var player:level.players())
            if ((player.distanceToSqr(p)<=range*range || DroneView.cameraSees(player,p,range))
                    && FlightControl.supports(player,FlightControl.GROUND_BURST))
                PacketDistributor.sendToPlayer(player,ground);
    }

    void write(FriendlyByteBuf buf) {
        buf.writeVec3(point);
        buf.writeEnum(material);
        buf.writeFloat(scale);
    }
    static GroundBurst read(FriendlyByteBuf buf) {
        return new GroundBurst(buf.readVec3(),buf.readEnum(SkyBurst.Kind.class),buf.readFloat());
    }
}
