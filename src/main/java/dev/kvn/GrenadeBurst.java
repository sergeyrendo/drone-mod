package dev.kvn;

import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

// One server result per explosion. Clients draw the same short paths without spawning extra entities.
public record GrenadeBurst(Vec3 center, Grenade.Kind kind, List<Vec3> paths, SkyBurst impact, Origin origin) implements CustomPacketPayload {
    public enum Origin { GRENADE, FPV, KVN }
    public static final float FPV_SCALE=1f/1.5f;

    public GrenadeBurst(Vec3 center, Grenade.Kind kind, List<Vec3> paths) {
        this(center, kind, paths, null, Origin.GRENADE);
    }

    public GrenadeBurst {
        if ((origin==Origin.GRENADE)!=(impact==null)) throw new IllegalArgumentException("Invalid burst origin");
    }

    @Override public Type<GrenadeBurst> type() { return FlightControl.GRENADE_BURST; }

    // The pathless OFSP packet is reserved for Igla. A real OFSP drop
    // always carries its 48 server-computed fragments, even on a direct hit.
    public boolean iglaImpact() {
        return origin==Origin.GRENADE && kind==Grenade.Kind.OFSP_25 && paths.isEmpty();
    }

    static void detonate(ServerLevel level, Entity source, Entity owner, Vec3 center, Grenade.Kind kind) {
        var blocks = Explosion.BlockInteraction.KEEP;
        Vec3 forward = Vec3.ZERO;
        if (source instanceof Swift swift) {
            blocks = level.getGameRules().getBoolean(GameRules.RULE_BLOCK_EXPLOSION_DROP_DECAY)
                    ? Explosion.BlockInteraction.DESTROY_WITH_DECAY : Explosion.BlockInteraction.DESTROY;
            forward = new Vec3(swift.orientation(1).transformPositiveZ(new Vector3f()));
        }
        var calculator = kind.shaped() ? new DirectionalDamage(source, forward) : null;
        float strength=source instanceof Swift ? kind.strength*FPV_SCALE : kind.strength;
        var blast = new Explosion(level, source, null, calculator, center.x, center.y, center.z, strength,
                false, blocks, ParticleTypes.EXPLOSION, ParticleTypes.EXPLOSION_EMITTER, SoundEvents.GENERIC_EXPLODE);
        if (EventHooks.onExplosionStart(level, blast)) return;
        blast.explode();
        // Resolve cover and surface material before removing any blocks.
        var paths = fragments(level, source, owner, center, kind);
        var burst = source instanceof Swift swift ? droneImpact(level, swift, center, kind)
                : new GrenadeBurst(center, kind, paths);
        if (burst.origin()==Origin.GRENADE) GroundBurst.send(level,source,center,.86f,.45,SkyBurst.VIEW_RANGE);
        blast.finalizeExplosion(false);
        blast.getHitPlayers().keySet().forEach(player -> player.hurtMarked = true);
        FlightControl.broadcast(level, burst);
    }

    static GrenadeBurst droneImpact(ServerLevel level, Drone drone, Vec3 point, Grenade.Kind kind) {
        // A crash reports the frame position, so find the closest face within the frame's reach.
        BlockHitResult face = null;
        for (var side : Direction.values()) {
            Vec3 end = point.relative(side, 0.85);
            var hit = level.clip(new ClipContext(point, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, drone));
            if (hit.getType() == HitResult.Type.BLOCK && (face == null
                    || hit.getLocation().distanceToSqr(point) < face.getLocation().distanceToSqr(point))) face = hit;
        }
        var hit = new SkySight.Hit(point, null, face);
        var impact = SkyBurst.impact(level, drone.getId(), hit, new Vec3(0, -1, 0));
        return new GrenadeBurst(point, kind, List.of(), impact, drone instanceof Swift ? Origin.FPV : Origin.KVN);
    }

    private static final class DirectionalDamage extends EntityBasedExplosionDamageCalculator {
        private final Vec3 forward;

        DirectionalDamage(Entity source, Vec3 forward) {
            super(source);
            this.forward = forward;
        }

        @Override public float getEntityDamageAmount(Explosion blast, Entity target) {
            Vec3 offset = target.getBoundingBox().getCenter().subtract(blast.center());
            double facing = Math.max(0, forward.dot(offset.normalize()));
            return super.getEntityDamageAmount(blast, target) * (float)(0.5 + facing * facing);
        }
    }

    private static List<Vec3> fragments(ServerLevel level, Entity source, Entity owner, Vec3 center, Grenade.Kind kind) {
        List<Vec3> paths = new ArrayList<>(kind.shards);
        if (kind.shards > 0) {
            double reach=source instanceof Swift ? kind.reach*FPV_SCALE : kind.reach;
            var nearby = level.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(reach + 1),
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
                Vec3 end = center.add(Vec3.directionFromRotation(pitch, yaw).scale(reach));
                end = level.clip(new ClipContext(center, end, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, source)).getLocation();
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
            var damage = level.damageSources().thrown(source, owner);
            for (var victim : struck) victim.hurt(damage, kind.shardDamage);
        }
        return paths;
    }

    void write(FriendlyByteBuf buf) {
        buf.writeEnum(origin);
        if (impact != null) {
            buf.writeEnum(kind);
            impact.write(buf);
            return;
        }
        buf.writeDouble(center.x).writeDouble(center.y).writeDouble(center.z);
        buf.writeEnum(kind);
        buf.writeByte(paths.size());
        for (Vec3 path : paths) buf.writeFloat((float)path.x).writeFloat((float)path.y).writeFloat((float)path.z);
    }

    static GrenadeBurst read(FriendlyByteBuf buf) {
        var origin=buf.readEnum(Origin.class);
        if (origin!=Origin.GRENADE) {
            var charge = buf.readEnum(Grenade.Kind.class);
            var impact = SkyBurst.read(buf);
            return new GrenadeBurst(impact.point(), charge, List.of(), impact, origin);
        }
        Vec3 center = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
        var kind = buf.readEnum(Grenade.Kind.class);
        int count = buf.readUnsignedByte();
        if (count > kind.shards) throw new IllegalArgumentException("Invalid burst path count");
        List<Vec3> paths = new ArrayList<>(count);
        for (int i = 0; i < count; i++) paths.add(new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat()));
        return new GrenadeBurst(center, kind, paths);
    }
}
