package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.network.NetworkHooks;

import java.util.Comparator;
import java.util.UUID;

/** A placed laptop retains the actual controller stack. The monitor only mirrors its video. */
public final class VideoDevice extends Entity {
    public static final float SCALE = 0.71f;
    private static final int CABLE_LENGTH = 8;
    private static final int VIEW_DISTANCE = 12;
    private static final EntityDataAccessor<Integer> OTHER = SynchedEntityData.defineId(VideoDevice.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> PILOT = SynchedEntityData.defineId(VideoDevice.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<ItemStack> VIDEO = SynchedEntityData.defineId(VideoDevice.class, EntityDataSerializers.ITEM_STACK);
    private UUID owner, peer;
    private BlockPos peerPos;
    private ItemStack device = ItemStack.EMPTY;

    public VideoDevice(EntityType<? extends VideoDevice> type, Level level) {
        super(type, level);
    }

    static final class MonitorItem extends Item {
        MonitorItem() { super(new Properties().stacksTo(1)); }
        @Override public InteractionResult useOn(UseOnContext context) { return place(context); }
    }

    static InteractionResult place(UseOnContext context) {
        var player = context.getPlayer();
        var level = context.getLevel();
        var pos = context.getClickedPos();
        var stack = context.getItemInHand();
        if (player == null || context.getClickedFace() != Direction.UP || !player.mayBuild()
                || !player.mayUseItemAt(pos.above(), Direction.UP, stack) || !level.mayInteract(player, pos)
                || !level.mayInteract(player, pos.above())) return InteractionResult.FAIL;
        if (level.isClientSide) return InteractionResult.SUCCESS;
        var type = stack.is(KvnMod.LAPTOP.get()) ? KvnMod.DESK_LAPTOP : KvnMod.DESK_MONITOR;
        VideoDevice unit = type.get().create(level);
        if (unit == null) return InteractionResult.FAIL;
        unit.owner = player.getUUID();
        unit.device = stack.copyWithCount(1);
        unit.setYRot(player.getDirection().getOpposite().toYRot());
        unit.setPos(pos.getX()+0.5, context.getClickLocation().y, pos.getZ()+0.5);
        var box = unit.getBoundingBox();
        if (!unit.supported() || !level.noCollision(box) || !level.getWorldBorder().isWithinBounds(box)
                || box.maxY > level.getMaxBuildHeight() || !level.getEntitiesOfClass(VideoDevice.class, box).isEmpty()) {
            player.displayClientMessage(Component.translatable("kvn.video.space"),true);
            return InteractionResult.FAIL;
        }
        if (!level.addFreshEntity(unit)) return InteractionResult.FAIL;
        if (!player.getAbilities().instabuild) stack.shrink(1);
        unit.click();
        return InteractionResult.CONSUME;
    }

    public boolean monitor() { return getType() == KvnMod.DESK_MONITOR.get(); }
    @Override public boolean isPickable() { return true; }
    @Override public AABB getBoundingBoxForCulling() {
        var display = monitor() ? null : other();
        return display == null ? getBoundingBox() : getBoundingBox().minmax(display.getBoundingBox());
    }
    @Override public ItemStack getPickResult() {
        return new ItemStack(monitor() ? KvnMod.MONITOR.get() : KvnMod.LAPTOP.get());
    }

    @Override protected AABB makeBoundingBox() {
        boolean alongX = getDirection().getAxis() == Direction.Axis.X;
        double w = getBbWidth()/2, d = monitor() ? 0.17 : 0.32;
        double x = alongX ? d : w, z = alongX ? w : d;
        return new AABB(getX()-x,getY(),getZ()-z,getX()+x,getY()+getBbHeight(),getZ()+z);
    }

    @Override public void setYRot(float yaw) {
        super.setYRot(yaw);
        setBoundingBox(makeBoundingBox());
    }

    private boolean supported() {
        return level().getBlockCollisions(this,new AABB(getX()-.08,getY()-.03,getZ()-.08,
                getX()+.08,getY(),getZ()+.08)).iterator().hasNext();
    }

    private void click() {
        level().playSound(null,blockPosition(),SoundEvents.LEVER_CLICK, SoundSource.BLOCKS,0.5f,1.3f);
    }

    public VideoDevice other() {
        return level().getEntity(entityData.get(OTHER)) instanceof VideoDevice unit
                && unit.entityData.get(OTHER) == getId() ? unit : null;
    }

    public ItemStack video() { return entityData.get(VIDEO); }

    // Only the owner at the keyboard can send controls. Watching a screen never grants a link.
    public static ItemStack controls(Player player) {
        ItemStack held = player.getMainHandItem();
        if (!held.isEmpty()) return held;
        for (var unit : player.level().getEntitiesOfClass(VideoDevice.class, player.getBoundingBox().inflate(5))) {
            if (unit.entityData.get(PILOT) == player.getId() && unit.distanceToSqr(player) <= 25) {
                return player.level().isClientSide ? unit.video() : unit.device;
            }
        }
        return held;
    }

    // The chunk streamer has one extra camera window per player. Use the closest live screen.
    public static ItemStack nearby(Player player) {
        double best = VIEW_DISTANCE * VIEW_DISTANCE;
        ItemStack selected = ItemStack.EMPTY;
        for (var unit : player.level().getEntitiesOfClass(VideoDevice.class, player.getBoundingBox().inflate(VIEW_DISTANCE))) {
            double dist = unit.distanceToSqr(player);
            if (dist > best) continue;
            var laptop = unit.monitor() ? unit.other() : unit;
            if (laptop == null || laptop.video().isEmpty()) continue;
            best = dist;
            selected = laptop.video();
        }
        return selected;
    }

    private boolean accessible(Player player) {
        return !isRemoved() && player.mayBuild() && !player.isSpectator() && owner.equals(player.getUUID())
                && level().mayInteract(player, blockPosition());
    }

    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        var held = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND || !(held.isEmpty() || held.is(KvnMod.VIDEO_CABLE.get())))
            return InteractionResult.PASS;
        if (!(player instanceof ServerPlayer server)) return InteractionResult.SUCCESS;
        if (!accessible(player)) return InteractionResult.FAIL;
        if (!held.isEmpty()) {
            wire(server,held);
        } else if (player.isShiftKeyDown()) {
            removeDevice(server);
        } else if (monitor()) {
            if (peer != null) unlink(server);
            else player.displayClientMessage(Component.translatable("hint.kvn.video.cable"),true);
        } else if (entityData.get(PILOT) == -1 && controls(player).isEmpty()) {
            if (FlightControl.saved(server, device) instanceof Hornet craft) {
                FlightControl.activate(server,device,craft);
            } else {
                var frame = level().getEntitiesOfClass(Launcher.class, getBoundingBox().inflate(8),
                        f->f.distanceToSqr(this)<=64 && f.readyFor(server)).stream()
                        .min(Comparator.comparingDouble(f->f.distanceToSqr(this))).orElse(null);
                if (frame == null) player.displayClientMessage(Component.translatable("kvn.video.frame"),true);
                else frame.launch(server,device);
            }
            if (FlightControl.powered(device)) {
                entityData.set(PILOT,player.getId());
                updateVideo(server);
            }
        }
        click();
        return InteractionResult.CONSUME;
    }

    private void wire(ServerPlayer player, ItemStack cable) {
        var tag = cable.getOrCreateTag();
        if (peer != null) {
            player.displayClientMessage(Component.translatable("kvn.video.busy"),true);
            return;
        }
        if (!monitor()) {
            tag.putUUID("Laptop", getUUID());
            player.displayClientMessage(Component.translatable("kvn.video.selected"),true);
            return;
        }
        if (!tag.hasUUID("Laptop") || !(player.serverLevel().getEntity(tag.getUUID("Laptop")) instanceof VideoDevice laptop)
                || laptop.monitor() || !laptop.accessible(player) || laptop.peer != null
                || laptop.distanceToSqr(this)>CABLE_LENGTH*CABLE_LENGTH) {
            player.displayClientMessage(Component.translatable("hint.kvn.video.cable"),true);
            return;
        }
        link(laptop);
        laptop.link(this);
        tag.remove("Laptop");
        if (!player.getAbilities().instabuild) cable.shrink(1);
        player.displayClientMessage(Component.translatable("kvn.video.connected"),true);
    }

    private void link(VideoDevice other) {
        peer = other == null ? null : other.getUUID();
        peerPos = other == null ? null : other.blockPosition();
        entityData.set(OTHER,other == null ? -1 : other.getId());
    }

    // The laptop owns the single cable, including when one end is in an unloaded chunk.
    private void unlink(ServerPlayer player) {
        if (peer == null) return;
        boolean returnCable = !monitor();
        if (((ServerLevel)level()).getEntity(peer) instanceof VideoDevice other && getUUID().equals(other.peer)) {
            returnCable = true;
            other.link(null);
        }
        link(null);
        if (!returnCable) return;
        var cable = new ItemStack(KvnMod.VIDEO_CABLE.get());
        if (player == null) spawnAtLocation(cable);
        else if (!player.isCreative()) player.getInventory().placeItemBackInInventory(cable);
    }

    private void removeDevice(ServerPlayer player) {
        if (FlightControl.powered(device)) FlightControl.stop(device,level());
        if (player == null) spawnAtLocation(device);
        else player.setItemInHand(InteractionHand.MAIN_HAND,device);
        unlink(player);
        discard();
    }

    private void updateVideo(ServerPlayer player) {
        var drone = player == null || !player.isAlive() || player.isSpectator() ? null : FlightControl.saved(player,device);
        if (entityData.get(PILOT) != -1 && (drone == null || !drone.controlledBy(player)
                || !FlightControl.powered(device) || controls(player) != device || player.isPassenger())) {
            entityData.set(PILOT,-1);
            if (FlightControl.powered(device)) FlightControl.stop(device,level());
        }
        if (!(drone instanceof Hornet)) {
            if (!video().isEmpty()) entityData.set(VIDEO,ItemStack.EMPTY);
        } else if (!FlightControl.linked(video(),drone) || video().getTag().getInt("DroneId") != drone.getId()) {
            var signal = new ItemStack(KvnMod.LAPTOP.get());
            var tag = signal.getOrCreateTag();
            tag.putUUID("Drone",drone.getUUID());
            tag.putInt("DroneId",drone.getId());
            tag.putLong("PoweredAt",level().getGameTime());
            entityData.set(VIDEO,signal);
        }
    }

    @Override public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel server)) return;
        if (!supported()) {
            removeDevice(null);
            return;
        }
        if (peer != null && other() == null) {
            if (server.getEntity(peer) instanceof VideoDevice unit && getUUID().equals(unit.peer)) {
                entityData.set(OTHER,unit.getId());
            } else if (tickCount % 40 == 0 && server.isPositionEntityTicking(peerPos)) {
                unlink(null);
            }
        }
        if (!monitor()) updateVideo(server.getPlayerByUUID(owner) instanceof ServerPlayer player ? player : null);
    }

    @Override protected void defineSynchedData() {
        entityData.define(OTHER,-1);
        entityData.define(PILOT,-1);
        entityData.define(VIDEO,ItemStack.EMPTY);
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putUUID("Owner",owner);
        tag.put("Device",device.save(new CompoundTag()));
        if (peer != null) {
            tag.putUUID("Peer",peer);
            tag.putLong("PeerPos",peerPos.asLong());
        }
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : getUUID();
        device = ItemStack.of(tag.getCompound("Device"));
        if (!device.is(getPickResult().getItem())) device = getPickResult();
        if (FlightControl.powered(device)) FlightControl.stop(device,level());
        if (tag.hasUUID("Peer")) {
            peer = tag.getUUID("Peer");
            peerPos = BlockPos.of(tag.getLong("PeerPos"));
        }
        setBoundingBox(makeBoundingBox());
    }

    @Override public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
