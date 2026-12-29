package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A second, bounded view around a linked drone. The pilot stays in the normal player view. */
@EventBusSubscriber(modid = KvnMod.ID)
public final class DroneView {
    public static final int RADIUS = 8;
    private static final int CHUNKS_PER_TICK = 9;
    private static final int[] OFFSETS = new int[2 * (2 * RADIUS + 1) * (2 * RADIUS + 1)];

    static { FlightPhysics.viewRings(OFFSETS); }

    private static final TicketType<Integer> CAMERA = TicketType.create("kvn_camera", Integer::compare, 80);
    private static final TicketType<Integer> FLIGHT = TicketType.create("kvn_flight", Integer::compare, 35);
    // Keep requests alive until the aircraft reaches them, even without a viewer.
    private static final int LOOKAHEAD = 56;
    private static final TicketType<Integer> ROUTE = TicketType.create("kvn_hornet_route", Integer::compare, LOOKAHEAD + 10);
    private static final Map<ServerPlayer, DroneView> LINKS = new HashMap<>();
    private static final Set<UUID> DISTANT = new HashSet<>();

    // Only send live KVN entities. Voxy supplies its own terrain and should
    // never make a distant chunk eligible for vanilla block/light updates.
    public static boolean distantEntity(net.minecraft.world.entity.Entity e) {
        return e instanceof SkyRanger || e instanceof Drone || e instanceof Launcher
                || e instanceof PantsirMissile || e instanceof IglaMissile
                || e instanceof Grenade || e instanceof FlyingNet;
    }

    static void distantView(ServerPlayer player,boolean enabled) {
        if (enabled ? DISTANT.add(player.getUUID()) : DISTANT.remove(player.getUUID()))
            player.serverLevel().getChunkSource().move(player);
    }

    public static boolean distantTracking(ServerPlayer player,net.minecraft.world.entity.Entity entity) {
        return distantEntity(entity) && player.level()==entity.level() && distant(player,entity.position())
                // Igla starts hidden inside its tube. Pair before the reveal
                // so its first visible tick doesn't depend on crossing a chunk.
                && entity.broadcastToPlayer(player) && (entity instanceof IglaMissile || !entity.isInvisibleTo(player));
    }

    static boolean distant(ServerPlayer player,Vec3 pos) {
        if (!DISTANT.contains(player.getUUID())) return false;
        double limit=SkyBurst.VIEW_RANGE*SkyBurst.VIEW_RANGE;
        if (player.distanceToSqr(pos)<=limit) return true;
        var link=LINKS.get(player);
        return link!=null && link.level==player.level() && link.drone.distanceToSqr(pos)<=limit;
    }
    private static final Map<ServerPlayer, Chuyka.Receiver> RECEIVERS = new HashMap<>();
    private static final TicketType<Integer> RESUME = TicketType.create("kvn_resume", Integer::compare, 100);
    private record Pending(ServerLevel level, ItemStack radio, UUID id, int deadline) {}
    private static final Map<ServerPlayer, Pending> WAITING = new HashMap<>();

    private final ServerLevel level;
    private final Drone drone;
    private final int radius;
    private final Set<ChunkPos> sent = new HashSet<>();
    private ChunkPos center, ticket;

    private DroneView(Drone drone) {
        this.level = (ServerLevel) drone.level();
        this.drone = drone;
        // Include neighbours for meshing the outer visible ring.
        radius = drone instanceof Hornet ? Mth.clamp(level.getServer().getPlayerList().getViewDistance()+1, 7, RADIUS) : 5;
    }

    static boolean ready(Drone drone, Vec3 velocity) {
        var area = drone.getBoundingBox().expandTowards(velocity).inflate(1.0);
        var chunks = ((ServerLevel) drone.level()).getChunkSource();
        for (int x = Mth.floor(area.minX) >> 4; x <= (Mth.floor(area.maxX) >> 4); x++) {
            for (int z = Mth.floor(area.minZ) >> 4; z <= (Mth.floor(area.maxZ) >> 4); z++) {
                // hasChunk only tests the ticket. Wait for actual block data without blocking the server.
                if (chunks.getChunkNow(x,z) == null) return false;
            }
        }
        return true;
    }

    // Independent of the radio. Keep the KVN ticking during a fall or signal loss.
    // Distance 5 ticks entities within three chunks and prepares terrain farther ahead.
    static void loadFlightPath(Drone drone, Vec3 velocity) {
        ChunkPos here = drone.chunkPosition();
        var chunks = ((ServerLevel) drone.level()).getChunkSource();
        boolean hornet = drone instanceof Hornet;
        if (hornet) chunks.addRegionTicket(FLIGHT, here, 3, drone.getId());
        int[] columns = new int[10];
        int count = FlightPhysics.route(columns, drone.getX(), drone.getZ(), velocity.x, velocity.z,
                hornet ? LOOKAHEAD : 0);
        for (int i = 0; i < count * 2; i += 2) {
            var column = new ChunkPos(columns[i], columns[i + 1]);
            chunks.addRegionTicket(hornet ? ROUTE : FLIGHT, column, hornet ? 3 : 5, drone.getId());
        }
    }

    private static ChunkPos projected(Drone drone, Vec3 velocity, int ticks) {
        return new ChunkPos(BlockPos.containing(drone.position().add(velocity.scale(ticks))));
    }

    private int ticketRadius() {
        return drone instanceof Hornet ? 3 : radius + 1;
    }

    private static String locationKey(boolean mavic, boolean hornet) {
        return hornet ? "kvn:hornet_camera" : mavic ? "kvn:camera" : "kvn:fpv_camera";
    }

    // Store only a server-observed position. Never request chunks at coordinates supplied by an item.
    static void remember(ServerPlayer player, Drone drone) {
        CompoundTag location = new CompoundTag();
        location.putUUID("Id", drone.getUUID());
        location.putString("Level", drone.level().dimension().location().toString());
        location.putLong("Chunk", drone.chunkPosition().toLong());
        player.getPersistentData().put(locationKey(drone instanceof Mavic, drone instanceof Hornet), location);
    }

    static boolean wake(ServerPlayer player, ItemStack radio) {
        boolean mavic = radio.is(KvnMod.RC_PRO.get());
        boolean hornet = radio.is(KvnMod.LAPTOP.get());
        var location = player.getPersistentData().getCompound(locationKey(mavic, hornet));
        var level = player.serverLevel();
        var link = StackData.read(radio);
        if (!location.hasUUID("Id") || !link.hasUUID("Drone")
                || !location.getString("Level").equals(level.dimension().location().toString())) return false;
        UUID id = location.getUUID("Id");
        if (!id.equals(link.getUUID("Drone")) || level.getEntity(id) != null) return false;
        ChunkPos pos = new ChunkPos(location.getLong("Chunk"));
        if (mavic && pos.getChessboardDistance(player.chunkPosition()) > Mavic.RANGE / 16 + 1) return false;
        if (hornet && pos.getChessboardDistance(player.chunkPosition()) > Hornet.RANGE / 16 + 1) return false;
        if (WAITING.containsKey(player)) return true;
        level.getChunkSource().addRegionTicket(RESUME, pos, 2, player.getId());
        WAITING.put(player, new Pending(level, radio, id, player.tickCount + 90));
        return true;
    }

    private static void reconnect(ServerPlayer player, ItemStack radio, Pending request) {
        if (radio != request.radio || player.serverLevel() != request.level || !player.isAlive()
                || player.isSpectator() || FlightControl.powered(radio)) {
            WAITING.remove(player);
            return;
        }
        var entity = request.level.getEntity(request.id);
        if (entity == null && player.tickCount < request.deadline) return;
        WAITING.remove(player);
        if (entity instanceof Drone drone && FlightControl.compatible(radio, drone)
                && drone.available(player) && FlightControl.paired(radio, drone)) {
            FlightControl.activate(player, radio, drone);
        } else player.displayClientMessage(Component.translatable("kvn.link.failed"), true);
    }

    static void tune(ServerPlayer player, Chuyka.Tuning action) {
        var receiver = RECEIVERS.get(player);
        if (receiver != null && player.getMainHandItem().getItem() instanceof Chuyka) receiver.tune(player, action);
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ItemStack radio = VideoDevice.controls(player);
        Pending pending = WAITING.get(player);
        if (pending != null) reconnect(player, radio, pending);
        ItemStack source = Handheld.isRadio(radio) ? radio : player.getItemBySlot(EquipmentSlot.HEAD);
        Drone m = FlightControl.find(player.level(), source);
        DroneView link = LINKS.get(player);
        boolean scanning = radio.getItem() instanceof Chuyka && player.isAlive() && !player.isSpectator()
                && !(player.getVehicle() instanceof SkyRanger);
        if (!scanning) RECEIVERS.remove(player);
        if (scanning) {
            m = RECEIVERS.computeIfAbsent(player, Chuyka.Receiver::new).tick(player);
        } else if (m == null && !FlightControl.powered(source) && !player.isPassenger()) {
            // Read-only signal, validated against the laptop owner's link by VideoDevice.
            m = FlightControl.find(player.level(), VideoDevice.nearby(player));
        } else if (m != null && (!m.available(player) || (source == radio && !m.controlledBy(player)))) {
            m = null;
        }
        if (m == null || !player.isAlive()) {
            if (link != null) link.close(player);
            return;
        }
        if (link == null || link.drone != m) {
            if (link != null) link.close(player);
            link = new DroneView(m);
            LINKS.put(player, link);
        }
        link.update(player);
    }

    private boolean local(ServerPlayer player, ChunkPos pos) {
        return player.getChunkTrackingView().contains(pos);
    }

    private void update(ServerPlayer player) {
        var chunks = level.getChunkSource();
        ChunkPos next = drone.chunkPosition();
        boolean moved = !next.equals(center);
        // Put generation priority in front of the camera. The notification window
        // still follows the actual aircraft, so turns do not evict its current terrain.
        ChunkPos focus = next;
        if (drone instanceof Hornet hornet) {
            Vec3 velocity = hornet.flightTicks() < 15 ? hornet.getLookAngle().scale(1.55) : hornet.getDeltaMovement();
            focus = projected(drone, velocity, 43);
        }
        if (!focus.equals(ticket) || player.tickCount % 20 == 0) {
            chunks.addRegionTicket(CAMERA, focus, ticketRadius(), player.getId());
            if (ticket != null && !focus.equals(ticket)) chunks.removeRegionTicket(CAMERA, ticket, ticketRadius(), player.getId());
            ticket = focus;
        }
        if (moved) {
            if (!RECEIVERS.containsKey(player) && drone.available(player)) remember(player, drone);
            center = next;
        }
        // Forget the old edge before telling the client to move the extra cache window.
        sent.removeIf(pos -> {
            if (local(player, pos)) return true;
            if (pos.getChessboardDistance(next) <= radius) return false;
            player.connection.send(new ClientboundForgetLevelChunkPacket(pos));
            return true;
        });
        if (moved) FlightControl.window(player, center);

        int area = (radius * 2 + 1) * (radius * 2 + 1);
        if (!moved && sent.size() == area) return;
        // Only send completed chunks, nearest first. Never block on generation.
        int budget = CHUNKS_PER_TICK;
        for (int i = 0; i < area * 2; i += 2) {
            ChunkPos pos = new ChunkPos(center.x + OFFSETS[i], center.z + OFFSETS[i + 1]);
            if (local(player, pos) || sent.contains(pos)) continue;
            var chunk = chunks.getChunkNow(pos.x, pos.z);
            if (chunk == null || !chunk.isLightCorrect()) continue;
            player.connection.send(new ClientboundLevelChunkWithLightPacket(chunk, chunks.getLightEngine(), null, null));
            sent.add(pos);
            if (--budget == 0) break;
        }
        // Refresh entity pairing only after the client has received the terrain.
        if (moved || budget < CHUNKS_PER_TICK) chunks.move(player);
    }

    // Keep vanilla tracking and its normal visibility checks, using the nearer viewpoint.
    public static Vec3 trackingDistance(ServerPlayer player, Vec3 offset) {
        DroneView link = LINKS.get(player);
        if (link == null || link.level != player.level()) return offset;
        Vec3 remote = offset.add(link.drone.position().subtract(player.position()));
        double radius = link.radius * 16;
        return remote.horizontalDistanceSqr() <= radius * radius && remote.horizontalDistanceSqr() < offset.horizontalDistanceSqr()
                ? remote : offset;
    }

    public static boolean tracks(ChunkMap map, ServerPlayer player, int x, int z) {
        DroneView link = LINKS.get(player);
        return link != null && link.level.getChunkSource().chunkMap == map
                && link.sent.contains(new ChunkPos(x, z));
    }

    public static boolean seesFire(ServerPlayer player, long key) {
        DroneView link = LINKS.get(player);
        return link != null && link.level == player.level() && link.drone.distanceToSqr(
                BlockPos.getX(key) + 0.5, BlockPos.getY(key) + 0.5, BlockPos.getZ(key) + 0.5) <= 192 * 192;
    }

    static boolean sees(ServerPlayer player, Vec3 pos) {
        if (distant(player,pos)) return true;
        return cameraSees(player,pos,96);
    }

    // A remote sight and the player's own view have the same visual range.
    // No extra chunks or entity tracking are requested for these one-shot events.
    static boolean cameraSees(ServerPlayer player, Vec3 pos,int range) {
        DroneView link = LINKS.get(player);
        return link != null && link.level == player.level() && link.drone.distanceToSqr(pos) <= range*range;
    }

    // A transfer between sections can briefly hide a live entity from ServerLevel.getEntity.
    static Drone inTransit(ServerLevel level, int id) {
        for (var link : LINKS.values()) {
            if (link.level == level && link.drone.getId() == id && !link.drone.isRemoved()) return link.drone;
        }
        return null;
    }

    private void close(ServerPlayer player) {
        LINKS.remove(player);
        var chunks = level.getChunkSource();
        if (ticket != null) chunks.removeRegionTicket(CAMERA, ticket, ticketRadius(), player.getId());
        if (player.level() != level || player.isRemoved()) return;
        for (ChunkPos pos : sent) if (!local(player, pos)) {
            player.connection.send(new ClientboundForgetLevelChunkPacket(pos));
        }
        FlightControl.window(player, null);
        chunks.move(player);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            DISTANT.remove(player.getUUID());
            RECEIVERS.remove(player);
            WAITING.remove(player);
            if (LINKS.containsKey(player)) LINKS.get(player).close(player);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        DISTANT.clear();
        RECEIVERS.clear();
        WAITING.clear();
        LINKS.clear();
    }
}
