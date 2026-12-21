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
    public static final int PIN_TICKS = 14;
    public static final int RECOIL_TICKS = 12;

    Chipa() {
        super(new Properties().stacksTo(1));
    }

    public static float pinTicks(ItemStack stack, Level level, float partial) {
        var tag = StackData.read(stack);
        if (!tag.contains("PinStart")) return 0;
        return Math.max(0, level.getGameTime() - tag.getLong("PinStart") + partial);
    }

    public static float shotTicks(ItemStack stack, Level level, float partial) {
        var tag = StackData.read(stack);
        return tag.contains("SpentAt") ? Math.max(0, level.getGameTime() - tag.getLong("SpentAt") + partial) : -1;
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND) return InteractionResultHolder.pass(stack);
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override public int getUseDuration(ItemStack stack, LivingEntity user) { return 72000; }

    public enum Action implements CustomPacketPayload {
        FIRE;
        @Override public Type<Action> type() { return FlightControl.CHIPA; }
    }

    static void handle(ServerPlayer player, Action action) {
        if (player == null || !player.isAlive() || player.isSpectator() || player.getVehicle() instanceof SkyRanger) return;
        var stack = player.getMainHandItem();
        var level = player.serverLevel();
        if (!stack.is(KvnMod.CHIPA.get()) || StackData.contains(stack, "SpentAt")
                || pinTicks(stack, level, 0) < PIN_TICKS || player.getCooldowns().isOnCooldown(stack.getItem())) return;
        var net = KvnMod.FLYING_NET.get().create(level);
        if (net == null) return;
        net.launch(player);
        if (!level.addFreshEntity(net)) return;
        // Mark spent immediately, keeping the model in hand only for the recoil clip.
        StackData.update(stack, tag -> {
            tag.putLong("SpentAt", level.getGameTime());
            tag.putBoolean("CreativeShot", player.getAbilities().instabuild);
        });
        player.getCooldowns().addCooldown(stack.getItem(), RECOIL_TICKS);
        player.displayClientMessage(Component.translatable("kvn.chipa.fired"), true);
    }

    @Override public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
        if (level.isClientSide || !(holder instanceof ServerPlayer player)) return;
        boolean held = selected && player.getMainHandItem() == stack && !player.isSpectator()
                && !(player.getVehicle() instanceof SkyRanger);
        if (StackData.contains(stack, "SpentAt")) {
            if (held && shotTicks(stack, level, 0) < RECOIL_TICKS) return;
            if (player.getUseItem() == stack) player.stopUsingItem();
            if (StackData.read(stack).getBoolean("CreativeShot") && player.getAbilities().instabuild) {
                StackData.update(stack, tag -> {
                    tag.remove("SpentAt");
                    tag.remove("CreativeShot");
                    tag.remove("PinStart");
                });
            } else stack.shrink(1);
            return;
        }
        if (!held) {
            if (StackData.contains(stack, "PinStart") && pinTicks(stack, level, 0) < PIN_TICKS)
                StackData.update(stack, tag -> tag.remove("PinStart"));
            return;
        }
        if (!StackData.contains(stack, "PinStart")) {
            StackData.update(stack, tag -> tag.putLong("PinStart", level.getGameTime()));
        } else if (pinTicks(stack, level, 0) == 7) {
            level.playSound(null, player.blockPosition(), SoundEvents.TRIPWIRE_CLICK_ON, SoundSource.PLAYERS, 0.8f, 1.35f);
        }
    }

    @Override public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || !oldStack.is(newStack.getItem());
    }
}
