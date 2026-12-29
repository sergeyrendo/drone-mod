package dev.kvn;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.Vec3;

/** One launch and at most one impact per round. Vector is the initial
 * velocity on launch, or the outward surface normal on impact. */
public record SkyBurst(long round, Kind kind, Vec3 point, Vec3 vector) implements CustomPacketPayload {
    // Include the offset of a pulled-back chase camera at maximum range.
    public static final int VIEW_RANGE = SkyBallistics.RANGE + 32;

    @Override public Type<SkyBurst> type() { return FlightControl.SKY_BURST; }

    public enum Kind { SHOT, STONE, WOOD, SOIL, GLASS, METAL, SOFT, AIRBURST, SALVO, LAUNCH, MISSILE_BLAST,
        HORNET_HIT, HORNET_MISSILE }

    static long key(SkyRanger sky, int launch) {
        return (long)sky.getId()<<32 | Integer.toUnsignedLong(launch);
    }

    public int vehicleId() { return (int)(round>>>32); }

    // Keep the barrel in the two low bits and identify remote impacts even
    // when the firing vehicle is outside the client's tracking distance.
    static long pantsirRound(Pantsir truck,int barrel) {
        return key(truck,0x40000000 | ((truck.tickCount*4+barrel)&0x3fffffff));
    }
    public boolean pantsirShell() { return ((int)round>>>30)==1; }

    /** Start just off the struck face so that an exposed wall doesn't muffle its own impact. */
    public boolean behindCover(BlockGetter level,Vec3 listener,Entity camera) {
        Vec3 source=point.add(vector.scale(0.08));
        return level.clip(new ClipContext(listener,source,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,camera)).getType()!=HitResult.Type.MISS;
    }

    static SkyBurst impact(ServerLevel level,long round,SkySight.Hit hit,Vec3 flight) {
        var e = hit.entity();
        if (e instanceof Hornet && !e.isInvulnerable() && !hit.denied())
            return new SkyBurst(round,Kind.HORNET_HIT,hit.point(),flight.normalize().reverse());
        if (hit.block()==null) {
            Kind kind = e==null || (e instanceof Drone && !e.isInvulnerable()) ? Kind.AIRBURST
                    : e instanceof LivingEntity ? Kind.SOFT : Kind.METAL;
            return new SkyBurst(round,kind,hit.point(),flight.normalize().reverse());
        }
        return new SkyBurst(round,material(level,hit.block().getBlockPos()),hit.point(),
                Vec3.atLowerCornerOf(hit.block().getDirection().getNormal()));
    }

    public static Kind material(net.minecraft.world.level.Level level,net.minecraft.core.BlockPos pos) {
        var state = level.getBlockState(pos);
        var sound = state.getSoundType(level,pos,null);
        Kind kind;
        if (sound==SoundType.GLASS) kind = Kind.GLASS;
        else if (state.is(BlockTags.LOGS) || state.is(BlockTags.PLANKS) || sound==SoundType.WOOD
                || sound==SoundType.NETHER_WOOD || sound==SoundType.BAMBOO_WOOD) kind = Kind.WOOD;
        else if (state.is(BlockTags.MINEABLE_WITH_SHOVEL) || state.is(BlockTags.LEAVES)) kind = Kind.SOIL;
        else if (sound==SoundType.METAL || sound==SoundType.COPPER || sound==SoundType.CHAIN
                || sound==SoundType.ANVIL) kind = Kind.METAL;
        else kind = Kind.STONE;
        return kind;
    }

    void write(FriendlyByteBuf buf) {
        buf.writeLong(round);
        buf.writeEnum(kind);
        buf.writeDouble(point.x).writeDouble(point.y).writeDouble(point.z);
        buf.writeFloat((float)vector.x).writeFloat((float)vector.y).writeFloat((float)vector.z);
    }

    static SkyBurst read(FriendlyByteBuf buf) {
        return new SkyBurst(buf.readLong(),buf.readEnum(Kind.class),
                new Vec3(buf.readDouble(),buf.readDouble(),buf.readDouble()),
                new Vec3(buf.readFloat(),buf.readFloat(),buf.readFloat()));
    }
}
