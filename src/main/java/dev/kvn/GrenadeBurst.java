package dev.kvn;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

// One server result per explosion. Clients draw the same short paths without spawning extra entities.
public record GrenadeBurst(Vec3 center, Grenade.Kind kind, List<Vec3> paths) implements CustomPacketPayload {
    @Override public Type<GrenadeBurst> type() { return FlightControl.GRENADE_BURST; }

    static void emit(ServerLevel level, Grenade grenade, Vec3 center, Grenade.Kind kind) {
        List<Vec3> paths = new ArrayList<>(kind.shards);
        if (kind.shards > 0) {
            var nearby = level.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(kind.reach + 1),
                    e -> e.isAlive() && e.isPickable() && !e.isSpectator());
            var struck = new HashSet<LivingEntity>();
            float phase = level.random.nextFloat() * 360;
            for (int i = 0; i < kind.shards; i++) {
                // Three staggered rings, with a different starting angle for each burst.
                float yaw = phase + 360f * i / kind.shards;
                float pitch = switch (i % 3) {
                    case 0 -> -7;
                    case 1 -> -30;
                    default -> 18;
                };
                Vec3 end = center.add(Vec3.directionFromRotation(pitch, yaw).scale(kind.reach));
                end = level.clip(new ClipContext(center, end, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, grenade)).getLocation();
                LivingEntity first = null;
                for (LivingEntity mob : nearby) {
                    AABB box = mob.getBoundingBox().inflate(0.06);
                    var hit = box.contains(center) ? center : box.clip(center, end).orElse(null);
                    if (hit != null) {
                        end = hit;
                        first = mob;
                    }
                }
                if (first != null) struck.add(first);
                paths.add(end.subtract(center));
            }
            // One fragment damage event per victim. Keep vanilla armour, shields and hurt cooldowns.
            var damage = level.damageSources().thrown(grenade, grenade.getOwner());
            for (var victim : struck) victim.hurt(damage, kind.shardDamage);
        }
        FlightControl.broadcast(level, new GrenadeBurst(center, kind, paths));
    }

    void write(FriendlyByteBuf buf) {
        buf.writeDouble(center.x).writeDouble(center.y).writeDouble(center.z);
        buf.writeEnum(kind);
        buf.writeByte(paths.size());
        for (Vec3 path : paths) buf.writeFloat((float)path.x).writeFloat((float)path.y).writeFloat((float)path.z);
    }

    static GrenadeBurst read(FriendlyByteBuf buf) {
        Vec3 center = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
        var kind = buf.readEnum(Grenade.Kind.class);
        int count = buf.readUnsignedByte();
        if (count > kind.shards) throw new IllegalArgumentException("Invalid fragment count");
        List<Vec3> paths = new ArrayList<>(count);
        for (int i = 0; i < count; i++) paths.add(new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat()));
        return new GrenadeBurst(center, kind, paths);
    }
}
