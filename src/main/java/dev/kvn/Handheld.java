package dev.kvn;

import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import dev.kvn.client.Grip;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;

import java.util.UUID;
import java.util.function.Consumer;

public final class Handheld {
    public static boolean supported(ItemStack stack) {
        return isRadio(stack) || stack.getItem() instanceof DroneItem || stack.getItem() instanceof Chuyka;
    }

    public static boolean isRadio(ItemStack stack) {
        return stack.getItem() instanceof Radio;
    }

    static final class DroneItem extends Item {
        private static final Multimap<Attribute, AttributeModifier> CARRY = ImmutableMultimap.of(
                Attributes.MOVEMENT_SPEED, new AttributeModifier(UUID.fromString("6abe6b5a-d87d-4044-98bd-b30e24e95016"),
                "KVN drone weight", -0.25, AttributeModifier.Operation.MULTIPLY_TOTAL));

        DroneItem() {
            super(new Properties().stacksTo(1));
        }

        @Override
        public InteractionResult useOn(UseOnContext context) {
            Level level = context.getLevel();
            var player = context.getPlayer();
            var face = context.getClickedFace();
            var pos = context.getClickedPos().relative(face);
            if (player == null || !player.mayUseItemAt(pos, face, context.getItemInHand())
                    || !level.mayInteract(player, pos)) return InteractionResult.FAIL;
            Vec3 base = Vec3.atBottomCenterOf(pos);
            if (face == Direction.UP) base = base.with(Direction.Axis.Y, context.getClickLocation().y);
            var type = this == KvnMod.DRONE_ITEM.get() ? KvnMod.FLYING_DRONE.get() : KvnMod.MAVIC_ENTITY.get();
            var box = type.getDimensions().makeBoundingBox(base);
            if (box.minY < level.getMinBuildHeight() || box.maxY > level.getMaxBuildHeight()
                    || !level.getWorldBorder().isWithinBounds(box) || !level.noCollision(box)
                    || !level.getEntitiesOfClass(Drone.class, box).isEmpty()) return InteractionResult.FAIL;
            if (!level.isClientSide) {
                Drone drone = type.create(level);
                if (drone == null) return InteractionResult.FAIL;
                drone.place(player, base);
                if (drone instanceof Mavic mavic) {
                    mavic.loadItem(context.getItemInHand());
                    if (!level.noCollision(mavic.getBoundingBox())) return InteractionResult.FAIL;
                }
                if (!level.addFreshEntity(drone)) return InteractionResult.FAIL;
                level.gameEvent(player, GameEvent.ENTITY_PLACE, base);
                if (!player.getAbilities().instabuild) context.getItemInHand().shrink(1);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public Multimap<Attribute, AttributeModifier> getDefaultAttributeModifiers(EquipmentSlot slot) {
            return this == KvnMod.DRONE_ITEM.get() && slot == EquipmentSlot.MAINHAND ? CARRY : super.getDefaultAttributeModifiers(slot);
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(Grip.INSTANCE);
        }
    }

    static final class Radio extends Item {
        Radio() {
            super(new Properties().stacksTo(1));
        }

        @Override public InteractionResult useOn(UseOnContext context) {
            if (this == KvnMod.LAPTOP.get() && context.isSecondaryUseActive()
                    && !FlightControl.powered(context.getItemInHand())) return VideoDevice.place(context);
            return InteractionResult.PASS;
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(Grip.INSTANCE);
        }

        @Override
        public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
            if (level.isClientSide || !FlightControl.powered(stack)) return;
            Drone drone = FlightControl.find(level, stack);
            if (!selected || (!FlightControl.lost(stack) && (drone == null || !drone.controlledBy(holder)))) {
                FlightControl.stop(stack, level);
            }
        }
    }
}
