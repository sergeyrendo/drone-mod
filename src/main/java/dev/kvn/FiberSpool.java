package dev.kvn;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;

/** Selecting a drone only marks this stack. The modem commits both ends together. */
public final class FiberSpool extends Item {
    private static final String TARGET = "FiberDrone";
    final int meters;

    FiberSpool(int meters) {
        super(new Properties().stacksTo(1));
        this.meters = meters;
    }

    static ItemStack spool(int meters) {
        return switch (meters) {
            case 5000 -> new ItemStack(KvnMod.FIBER_5KM.get());
            case 10000 -> new ItemStack(KvnMod.FIBER_10KM.get());
            case 15000 -> new ItemStack(KvnMod.FIBER_15KM.get());
            default -> ItemStack.EMPTY;
        };
    }

    public static boolean selected(ItemStack stack) {
        return StackData.read(stack).hasUUID(TARGET);
    }

    private static boolean eligible(ServerPlayer player, Drone drone) {
        return drone.getType() == KvnMod.FLYING_DRONE.get() && drone.isAlive() && !drone.damaged()
                && drone.canService(player) && drone.cableAnchor().isEmpty() && player.mayBuild()
                && !player.isSpectator() && player.serverLevel().mayInteract(player, drone.blockPosition());
    }

    static void select(ServerPlayer player, ItemStack stack, Drone drone) {
        boolean valid = eligible(player, drone);
        StackData.update(stack, tag -> {
            if (valid) tag.putUUID(TARGET, drone.getUUID());
            else tag.remove(TARGET);
        });
        player.displayClientMessage(Component.translatable(valid ? "kvn.fiber.selected" : "kvn.fiber.invalid"), true);
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        var level = context.getLevel();
        var pos = context.getClickedPos();
        if (!level.getBlockState(pos).is(KvnMod.FIBER_MODEM.get())) return InteractionResult.PASS;
        if (context.getPlayer() instanceof ServerPlayer player && level.getBlockEntity(pos) instanceof FiberModem.Port port) {
            var stack = context.getItemInHand();
            var tag = StackData.read(stack);
            String message;
            if (!port.accessible(player)) message = "kvn.fiber.denied";
            else if (port.occupied()) message = "kvn.fiber.busy";
            else if (!tag.hasUUID(TARGET)) message = "hint.kvn.fiber";
            else if (!(player.serverLevel().getEntity(tag.getUUID(TARGET)) instanceof Drone drone)
                    || !eligible(player, drone)) message = "kvn.fiber.invalid";
            else if (!port.connect(player, drone, meters)) message = "kvn.fiber.short";
            else {
                StackData.update(stack, data -> data.remove(TARGET));
                if (!player.getAbilities().instabuild) stack.shrink(1);
                message = "kvn.fiber.connected";
            }
            player.displayClientMessage(Component.translatable(message, meters / 1000), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
