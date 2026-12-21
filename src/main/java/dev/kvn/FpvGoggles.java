package dev.kvn;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

final class FpvGoggles extends Item implements Equipable {
    FpvGoggles() {
        super(new Properties().stacksTo(1));
    }

    @Override
    public EquipmentSlot getEquipmentSlot() {
        return EquipmentSlot.HEAD;
    }

    static void pair(ServerPlayer player, ItemStack stack, Drone drone) {
        if (!FlightControl.compatible(stack, drone) || !drone.available(player)) {
            player.displayClientMessage(Component.translatable("kvn.goggles.failed"), true);
            return;
        }
        FlightControl.stop(stack, player.level());
        StackData.update(stack, tag -> tag.putUUID("Drone", drone.getUUID()));
        player.displayClientMessage(Component.translatable("kvn.goggles.paired"), true);
    }

    // A monitor-only session must never claim the pilot slot or start the motors.
    static void togglePreview(ServerPlayer player, ItemStack stack) {
        if (FlightControl.powered(stack)) {
            FlightControl.stop(stack, player.level());
            return;
        }
        Drone drone = FlightControl.saved(player, stack);
        if (drone == null) {
            player.displayClientMessage(Component.translatable("kvn.goggles.failed"), true);
            return;
        }
        if (!drone.checkSignal(player)) return;
        StackData.update(stack, tag -> {
            tag.putInt("DroneId", drone.getId());
            tag.putLong("PoweredAt", player.level().getGameTime());
        });
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
        if (!(holder instanceof ServerPlayer player) || !FlightControl.powered(stack)) return;
        Drone drone = FlightControl.find(level, stack);
        if (stack != player.getItemBySlot(EquipmentSlot.HEAD) || !FlightControl.previewHand(player.getMainHandItem(), stack)
                || (!FlightControl.lost(stack) && (drone == null || !drone.available(player) || !drone.signal()))) {
            FlightControl.stop(stack, level);
        }
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        return swapWithEquipmentSlot(this, level, player, hand);
    }
}
