package dev.kvn;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class Igla extends Item {
    public static final int LOCK_TICKS = 30;
    public static final int RELOAD_TICKS = 60;
    public static final int RELOAD_START = 14;
    private static final double RANGE = 128;

    Igla() {
        super(new Properties().stacksTo(1));
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity user) {
        return 72000;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND) return InteractionResultHolder.pass(stack);
        if (!level.isClientSide) clearTarget(stack);
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    private static ItemStack missile(Player player) {
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (stack.is(KvnMod.IGLA_MISSILE.get())) return stack;
        }
        return ItemStack.EMPTY;
    }

    public static boolean hasAmmo(Player player) {
        return player.getAbilities().instabuild || !missile(player).isEmpty();
    }

    public static int targetId(ItemStack stack) {
        return StackData.read(stack).getInt("IglaTarget");
    }

    public static boolean locked(ItemStack stack) {
        return StackData.read(stack).getBoolean("IglaLocked");
    }

    public static float trackingTicks(ItemStack stack, Level level, float partial) {
        var tag = StackData.read(stack);
        return tag.getInt("IglaTarget") == 0 ? 0 : level.getGameTime() - tag.getLong("IglaSince") + partial;
    }

    public static float shotTicks(ItemStack stack, Level level, float partial) {
        var tag = StackData.read(stack);
        if (!tag.contains("IglaFired")) return RELOAD_TICKS;
        return Math.max(0, level.getGameTime() - tag.getLong("IglaFired") + partial);
    }

    // Keep the tube empty after the last shot. Only start the insertion once a spare is available.
    public static boolean emptyTube(ItemStack stack) {
        return StackData.read(stack).getBoolean("IglaEmpty");
    }

    public static float reloadTicks(ItemStack stack, Level level, float partial) {
        if (emptyTube(stack)) return RELOAD_START;
        if (StackData.contains(stack, "IglaReload")) {
            return RELOAD_START + Math.max(0, level.getGameTime() - StackData.read(stack).getLong("IglaReload") + partial);
        }
        return shotTicks(stack, level, partial);
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
        if (!selected || !(holder instanceof ServerPlayer player) || !emptyTube(stack)
                || shotTicks(stack, level, 0) < RELOAD_START || !hasAmmo(player)) return;
        StackData.update(stack, tag -> {
            tag.remove("IglaEmpty");
            tag.putLong("IglaReload", level.getGameTime());
        });
        player.getCooldowns().addCooldown(this, RELOAD_TICKS - RELOAD_START);
    }

    private static void clearTarget(ItemStack stack) {
        StackData.update(stack, tag -> {
            tag.remove("IglaTarget");
            tag.remove("IglaSince");
            tag.remove("IglaLocked");
        });
    }

    @Override
    public void onStopUsing(ItemStack stack, LivingEntity user, int remaining) {
        if (!user.level().isClientSide) clearTarget(stack);
    }

    public static Vec3 center(Drone drone, float partial) {
        if (drone instanceof Swift swift) return drone.getPosition(partial).add(0, swift.pivot(), 0);
        return drone.getPosition(partial).add(0, drone instanceof Mavic m ? m.bodyOffset() + 4.9 / 40 : Drone.SCALE / 2, 0);
    }

    private static double alignment(Player player, Drone drone, boolean tracking) {
        if (!drone.isAlive()) return -1;
        Vec3 eye = player.getEyePosition();
        Vec3 aim = center(drone, 1).subtract(eye);
        Vec3 look = player.getLookAngle();
        double dot = NativeCommon.lockScore(aim.x, aim.y, aim.z, look.x, look.y, look.z, RANGE, tracking);
        if (dot < 0 || player.level().clip(new ClipContext(eye, eye.add(aim),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getType() != HitResult.Type.MISS) return -1;
        return dot;
    }

    // Keep an existing lock through small aim corrections. Never transfer its timer to another drone.
    private static Drone acquire(Player player) {
        Vec3 eye = player.getEyePosition();
        AABB search = new AABB(eye, eye.add(player.getLookAngle().scale(RANGE))).inflate(10);
        Drone best = null;
        double score = -1;
        for (Drone drone : player.level().getEntitiesOfClass(Drone.class, search)) {
            double dot = alignment(player, drone, false);
            if (dot > score) {
                best = drone;
                score = dot;
            }
        }
        return best;
    }

    @Override
    public void onUseTick(Level level, LivingEntity user, ItemStack stack, int remaining) {
        if (!(user instanceof ServerPlayer player)) return;
        if (player.isSpectator() || player.getCooldowns().isOnCooldown(this)
                || reloadTicks(stack, level, 0) < RELOAD_TICKS || !hasAmmo(player)) {
            clearTarget(stack);
            return;
        }
        if (targetId(stack) != 0 && level.getEntity(targetId(stack)) instanceof Drone drone && alignment(player, drone, true) >= 0) {
            if (!locked(stack) && trackingTicks(stack, level, 0) >= LOCK_TICKS) {
                StackData.update(stack, tag -> tag.putBoolean("IglaLocked", true));
            }
            return;
        }
        clearTarget(stack);
        Drone drone = acquire(player);
        if (drone == null) return;
        StackData.update(stack, tag -> {
            tag.putInt("IglaTarget", drone.getId());
            tag.putLong("IglaSince", level.getGameTime());
        });
    }

    // The packet identifies the lock shown to the shooter. The server owns the timer, aim and ammo.
    record Fire(int targetId) implements CustomPacketPayload {
        @Override public Type<Fire> type() { return FlightControl.IGLA; }

        void handle(ServerPlayer player) {
            if (player == null || !player.isAlive() || player.isSpectator()) return;
            ItemStack stack = player.getMainHandItem();
            var level = player.serverLevel();
            if (!stack.is(KvnMod.IGLA.get()) || player.getUseItem() != stack
                    || player.getCooldowns().isOnCooldown(stack.getItem()) || reloadTicks(stack, level, 0) < RELOAD_TICKS || !locked(stack)
                    || player.getTicksUsingItem() < LOCK_TICKS || trackingTicks(stack, level, 0) < LOCK_TICKS
                    || targetId != Igla.targetId(stack) || !(level.getEntity(targetId) instanceof Drone drone)
                    || alignment(player, drone, true) < 0) return;
            var ammo = missile(player);
            if (!player.getAbilities().instabuild && ammo.isEmpty()) return;
            var shot = KvnMod.FLYING_MISSILE.get().create(level);
            if (shot == null) return;
            shot.launch(player, drone);
            if (!level.addFreshEntity(shot)) return;
            if (!player.getAbilities().instabuild) ammo.shrink(1);
            clearTarget(stack);
            StackData.update(stack, tag -> {
                tag.remove("IglaReload");
                if (!hasAmmo(player)) tag.putBoolean("IglaEmpty", true);
                tag.putLong("IglaFired", level.getGameTime());
            });
            player.getCooldowns().addCooldown(stack.getItem(), RELOAD_TICKS);
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    KvnMod.IGLA_FIRE.get(), SoundSource.PLAYERS, 3f, 1f);
        }
    }
}
