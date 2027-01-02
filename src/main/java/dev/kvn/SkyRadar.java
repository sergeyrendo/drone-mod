package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.FlyingMob;
import net.minecraft.world.entity.animal.FlyingAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Both the sight and the operator console use server-verified contacts. */
public final class SkyRadar {
    public static final int RANGE = 1024;
    /** The Pantsir's search radar. Guns and effects keep the shorter RANGE. */
    public static final int LONG_RANGE = RANGE+5000;
    private static final List<Integer> SCALES = List.of(96,128,256,RANGE,2048,4096,LONG_RANGE);

    public static List<Integer> scales(SkyRanger sky) {
        return SCALES.stream().filter(scale -> scale<=sky.radarRange()).toList();
    }

    public static Vec3 center(Entity e, float partial) {
        if (e instanceof Hornet wing) return e.getPosition(partial).add(0,wing.variant().pivot(),0);
        if (e instanceof Mavic m) return Igla.center(m,partial);
        if (e instanceof Swift swift) return Igla.center(swift,partial);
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

    /** Ticks ahead. A multiple of the sweep interval, so that the later beam is exactly this one. */
    private static final int LEAD = 20;

    /** Unknown while the heights of an unloaded chunk on the way are being looked up. */
    enum Sight { CLEAR, BLOCKED, UNKNOWN }

    static boolean visible(SkyRanger sky, Vec3 origin, Entity e) {
        if (e == null || !aircraft(e) || !e.isAlive() || e.isSpectator() || e.isInvisible()
                || e.isPassengerOfSameVehicle(sky)) return false;
        var point = center(e,1);
        var delta = point.subtract(origin);
        double range = sky.radarRange();
        if (delta.lengthSqr() > range*range || sky.radarBlind(delta)) return false;
        // The beam follows a crossing target over new chunks all the time.
        // Ask for the ones it is about to reach, or the contact would drop out.
        var lead = e.position().subtract(e.xOld, e.yOld, e.zOld).scale(LEAD);
        if (lead.lengthSqr() > 1e-6 && lead.lengthSqr() < 400*400) sight(sky, origin, point.add(lead));
        return sky.echo(e, sight(sky, origin, point));
    }

    /** A line of sight through loaded chunks only. */
    static boolean clearSight(Entity observer, Vec3 origin, Vec3 point) {
        return trace(observer, origin, point, (x,z) -> Sight.BLOCKED) == Sight.CLEAR;
    }

    /** The radar's view. Between it and a distant drone most chunks aren't loaded.
     * Their surface is enough to find a hill in the way, without generating the corridor. */
    static Sight sight(Entity observer, Vec3 origin, Vec3 point) {
        var horizon = SkyHorizon.of(observer.level());
        return trace(observer, origin, point, (x,z) -> horizon == null ? Sight.CLEAR : horizon.across(x,z,origin,point));
    }

    private interface Missing { Sight chunk(int x, int z); }

    private static Sight trace(Entity observer, Vec3 origin, Vec3 point, Missing missing) {
        var level = observer.level();
        boolean[] unknown = {false};
        var ray = new ClipContext(origin,point,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,observer);
        // Walk 16-block sections first. A ray of several kilometres crosses mostly
        // empty or missing ones, and only the rest need a block-by-block check.
        return BlockGetter.traverseBlocks(origin.scale(1/16.0),point.scale(1/16.0),ray,(context,section)->{
            var chunk=level.getChunkSource().getChunkNow(section.getX(),section.getZ());
            if (chunk==null) return switch (missing.chunk(section.getX(),section.getZ())) {
                case CLEAR -> null;
                case BLOCKED -> Sight.BLOCKED;
                // Go on. Something farther away may hide the target for certain.
                case UNKNOWN -> { unknown[0]=true; yield null; }
            };
            int index=chunk.getSectionIndexFromSectionY(section.getY());
            if (index<0 || index>=chunk.getSectionsCount() || chunk.getSection(index).hasOnlyAir()) return null;
            return clearSection(context,chunk,section.immutable(),origin,point) ? null : Sight.BLOCKED;
        },context->unknown[0] ? Sight.UNKNOWN : Sight.CLEAR);
    }

    private static boolean clearSection(ClipContext context,LevelChunk chunk,BlockPos section,Vec3 origin,Vec3 point) {
        // The margin keeps a block whose face lies exactly on the section border.
        var box=new AABB(section.getX()*16,section.getY()*16,section.getZ()*16,
                section.getX()*16+16,section.getY()*16+16,section.getZ()*16+16).inflate(0.01);
        var from=box.contains(origin) ? origin : box.clip(origin,point).orElse(null);
        var to=box.contains(point) ? point : box.clip(point,origin).orElse(null);
        if (from==null || to==null) return true;
        return BlockGetter.traverseBlocks(from,to,context,(ray,pos)->{
            if (pos.getX()>>4!=section.getX() || pos.getY()>>4!=section.getY() || pos.getZ()>>4!=section.getZ()) return null;
            var state=chunk.getBlockState(pos);
            if (state.isAir()) return null;
            var shape=ray.getBlockShape(state,chunk,pos);
            return shape.clip(origin,point,pos)==null ? null : Boolean.FALSE;
        },ray->Boolean.TRUE);
    }

    static List<Entity> contacts(SkyRanger sky) {
        var origin = sky.radarOrigin(1);
        return sky.level().getEntities(sky,new AABB(origin,origin).inflate(sky.radarRange()),e -> visible(sky,origin,e));
    }

    public enum Type {
        MAVIC, HORNET, FPV, PLAYER, MOB, LANCET, BULAVA, DARTS, DARTS_TWIN, MOLNIYA, GERAN_2, GERAN_4;

        static Type of(Entity e) {
            if (e instanceof Hornet wing) return switch (wing.variant()) {
                case HORNET -> HORNET;
                case LANCET -> LANCET;
                case BULAVA -> BULAVA;
                case DARTS_WHITE, DARTS_BLACK -> DARTS;
                case DARTS_TWIN_WHITE, DARTS_TWIN_BLACK -> DARTS_TWIN;
                case MOLNIYA_1_LITE -> MOLNIYA;
                case GERAN_2_WHITE, GERAN_2_BLACK -> GERAN_2;
                case GERAN_4 -> GERAN_4;
            };
            return e instanceof Mavic ? MAVIC : e instanceof Drone ? FPV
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
