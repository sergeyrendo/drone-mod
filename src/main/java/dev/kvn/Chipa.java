package dev.kvn;

import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class Chipa extends Item {
    public static final int RELOAD_TICKS = 30;
    public static final int RECOIL_TICKS = 16;

    Chipa() {
        super(new Properties().stacksTo(1));
    }

    public static boolean loaded(ItemStack stack) {
        return StackData.read(stack).getBoolean("NetLoaded");
    }

    public static float shotTicks(ItemStack stack, Level level, float partial) {
        var tag = StackData.read(stack);
        if (!tag.contains("NetFired")) return RECOIL_TICKS;
        return Math.max(0, level.getGameTime() - tag.getLong("NetFired") + partial);
    }

    private static ItemStack ammo(Player player) {
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (stack.is(KvnMod.NET.get())) return stack;
        }
        return ItemStack.EMPTY;
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND) return InteractionResultHolder.pass(stack);
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override public int getUseDuration(ItemStack stack, LivingEntity user) { return 72000; }

    public static boolean reloading(ItemStack stack) {
        return StackData.contains(stack, "NetReload");
    }

    public static float reloadTicks(ItemStack stack, Level level, float partial) {
        return level.getGameTime() - StackData.read(stack).getLong("NetReload") + partial;
    }

    public enum Action implements CustomPacketPayload {
        FIRE, RELOAD;
        @Override public Type<Action> type() { return FlightControl.CHIPA; }
    }

    static void handle(ServerPlayer player, Action action) {
        if (player == null || !player.isAlive() || player.isSpectator() || player.getVehicle() instanceof SkyRanger) return;
        var stack = player.getMainHandItem();
        if (!stack.is(KvnMod.CHIPA.get()) || reloading(stack) || player.getCooldowns().isOnCooldown(stack.getItem())) return;
        var level = player.serverLevel();
        if (action == Action.RELOAD) {
            if (loaded(stack)) return;
            if (!player.getAbilities().instabuild && ammo(player).isEmpty()) {
                player.displayClientMessage(Component.translatable("kvn.chipa.empty"), true);
                return;
            }
            StackData.update(stack, tag -> tag.putLong("NetReload", level.getGameTime()));
            return;
        }
        if (!loaded(stack)) {
            player.displayClientMessage(Component.translatable("kvn.chipa.reload"), true);
            return;
        }
        var net = KvnMod.FLYING_NET.get().create(level);
        if (net == null) return;
        net.launch(player);
        if (!level.addFreshEntity(net)) return;
        StackData.update(stack, tag -> {
            tag.remove("NetLoaded");
            tag.putLong("NetFired", level.getGameTime());
        });
        player.getCooldowns().addCooldown(stack.getItem(), RECOIL_TICKS);
        player.displayClientMessage(Component.translatable("kvn.chipa.fired"), true);
    }

    @Override public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
        if (level.isClientSide || !reloading(stack)) return;
        int ticks = (int) reloadTicks(stack, level, 0);
        if (!(holder instanceof ServerPlayer player) || !selected || player.getMainHandItem() != stack
                || ticks < 0 || ticks > RELOAD_TICKS || loaded(stack)) {
            StackData.update(stack, tag -> tag.remove("NetReload"));
            return;
        }
        if (ticks == 4 || ticks == 19) {
            level.playSound(null, player.blockPosition(), SoundEvents.CROSSBOW_LOADING_MIDDLE.value(),
                    SoundSource.PLAYERS, 0.55f, ticks == 4 ? 1.25f : 1.6f);
        }
        if (ticks != RELOAD_TICKS) return;
        StackData.update(stack, tag -> tag.remove("NetReload"));
        if (!player.getAbilities().instabuild) {
            var net = ammo(player);
            if (net.isEmpty()) {
                player.displayClientMessage(Component.translatable("kvn.chipa.empty"), true);
                return;
            }
            net.shrink(1);
        }
        StackData.update(stack, tag -> {
            tag.remove("NetFired");
            tag.putBoolean("NetLoaded", true);
        });
        level.playSound(null, player.blockPosition(), SoundEvents.CROSSBOW_LOADING_END.value(), SoundSource.PLAYERS, 0.8f, 1.3f);
        player.displayClientMessage(Component.translatable("kvn.chipa.loaded"), true);
    }

    @Override public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || !oldStack.is(newStack.getItem());
    }
}
