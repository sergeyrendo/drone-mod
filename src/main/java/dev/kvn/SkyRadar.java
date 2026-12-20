package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.FlyingMob;
import net.minecraft.world.entity.animal.FlyingAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Both the sight and the operator console use server-verified contacts. */
public final class SkyRadar {
    public static final int RANGE = 192;

    public static Vec3 center(Entity e, float partial) {
        if (e instanceof Hornet) return e.getPosition(partial).add(0,Hornet.PIVOT,0);
        if (e instanceof Mavic m) return Igla.center(m,partial);
        if (e instanceof Drone d) {
            Vec3 origin = d.getPosition(partial).add(0,Drone.SCALE/2,0);
            return origin.add(OrientedBox.rotate(d.orientation(partial),new Vec3(0,5*Drone.SCALE/32,0)));
        }
        return e.getPosition(partial).add(0,e.getBbHeight()*0.5,0);
    }

    private static boolean aircraft(Entity e) {
        return e instanceof Drone && !e.onGround() || e instanceof FlyingMob && !e.onGround()
                || e instanceof FlyingAnimal animal && animal.isFlying()
                || e instanceof Player p && (p.isFallFlying() || p.getAbilities().flying);
    }

    static boolean visible(SkyRanger sky, Vec3 origin, Entity e) {
        if (e == null || !aircraft(e) || !e.isAlive() || e.isSpectator() || e.isInvisible()
                || e.isPassengerOfSameVehicle(sky)) return false;
        var point = center(e,1);
        var delta = point.subtract(origin);
        if (delta.lengthSqr() > RANGE*RANGE) return false;
        var level = sky.level();
        // Never load distant chunks in order to scan through them.
        int steps = (int)Math.ceil(delta.length()/8);
        for (int i=1; i<=steps; i++) {
            if (!level.hasChunkAt(BlockPos.containing(origin.lerp(point,(double)i/steps)))) return false;
        }
        return level.clip(new ClipContext(origin,point,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,sky)).getType()==HitResult.Type.MISS;
    }

    static List<Entity> contacts(SkyRanger sky) {
        var origin = sky.radarOrigin(1);
        return sky.level().getEntities(sky,new AABB(origin,origin).inflate(RANGE),e -> visible(sky,origin,e));
    }

    public enum Type {
        MAVIC, HORNET, FPV, PLAYER, MOB;

        static Type of(Entity e) {
            return e instanceof Mavic ? MAVIC : e instanceof Hornet ? HORNET : e instanceof Drone ? FPV
                    : e instanceof Player ? PLAYER : MOB;
        }
    }

    public record Contact(int id, Vec3 point, Vec3 motion, boolean friendly, Type type) {
        public Vec3 position(Level level, float partial) {
            Entity e = level.getEntity(id);
            return e == null ? point : center(e,partial);
        }
    }

    // Report only visible aircraft to operators. Some mobs and Mavics have
    // a shorter vanilla entity tracking distance than the radar display.
    public record Sweep(int vehicle, List<Contact> contacts) implements CustomPacketPayload {
        @Override public CustomPacketPayload.Type<Sweep> type() { return FlightControl.SWEEP; }

        static Sweep capture(SkyRanger sky, Player observer, List<Entity> aircraft) {
            return new Sweep(sky.getId(),aircraft.stream().map(e -> new Contact(e.getId(),center(e,1),
                    e.getDeltaMovement(),e instanceof Drone d ? d.alliedTo(observer) : observer.isAlliedTo(e),SkyRadar.Type.of(e))).toList());
        }

        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(vehicle);
            buf.writeCollection(contacts,(b,c) -> {
                b.writeVarInt(c.id)
                    .writeDouble(c.point.x).writeDouble(c.point.y).writeDouble(c.point.z)
                    .writeFloat((float)c.motion.x).writeFloat((float)c.motion.y).writeFloat((float)c.motion.z)
                    .writeBoolean(c.friendly);
                b.writeEnum(c.type);
            });
        }

        static Sweep read(FriendlyByteBuf buf) {
            return new Sweep(buf.readVarInt(),buf.readList(b -> new Contact(b.readVarInt(),
                    new Vec3(b.readDouble(),b.readDouble(),b.readDouble()),
                    new Vec3(b.readFloat(),b.readFloat(),b.readFloat()),b.readBoolean(),b.readEnum(SkyRadar.Type.class))));
        }
    }

    public static Contact select(List<Contact> contacts, Level level, Vec3 eye, Vec3 look) {
        if (contacts.isEmpty()) return null;
        double[] positions = new double[contacts.size() * 3];
        int i = 0;
        for (Contact contact : contacts) {
            Vec3 point = contact.position(level, 1);
            positions[i++] = point.x - eye.x;
            positions[i++] = point.y - eye.y;
            positions[i++] = point.z - eye.z;
        }
        int selected = NativeCommon.selectContact(positions, look.x, look.y, look.z);
        return selected < 0 ? null : contacts.get(selected);
    }
}
