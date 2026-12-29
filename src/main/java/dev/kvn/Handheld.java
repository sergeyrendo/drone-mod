package dev.kvn;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;

public final class Handheld {
    public static boolean supported(ItemStack stack) {
        return isRadio(stack) || stack.getItem() instanceof DroneItem || stack.getItem() instanceof Chuyka;
    }

    public static boolean isRadio(ItemStack stack) {
        return stack.getItem() instanceof Radio;
    }

    static final class DroneItem extends Item {
        private static final ItemAttributeModifiers CARRY = ItemAttributeModifiers.builder()
                .add(Attributes.MOVEMENT_SPEED, new AttributeModifier(
                        ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "drone_weight"),
                        -0.25, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL), EquipmentSlotGroup.MAINHAND)
                .build();

        DroneItem() {
            this(false);
        }

        DroneItem(boolean heavy) {
            super(new Properties().stacksTo(1).attributes(heavy ? CARRY : ItemAttributeModifiers.EMPTY));
        }

        @Override
        public InteractionResult useOn(UseOnContext context) {
            Level level = context.getLevel();
            var player = context.getPlayer();
            var face = context.getClickedFace();
            var pos = context.getClickedPos().relative(face);
            boolean ground = face == Direction.UP && (this == KvnMod.DRONE_ITEM.get() || this == KvnMod.SWIFT.get());
            if (ground && level.getBlockState(context.getClickedPos()).is(KvnMod.DRONE_STAND.get()))
                pos = context.getClickedPos();
            if (player == null || !player.mayUseItemAt(pos, face, context.getItemInHand())
                    || !level.mayInteract(player, pos)) return InteractionResult.FAIL;
            Vec3 base = Vec3.atBottomCenterOf(pos);
            if (face == Direction.UP) base = base.with(Direction.Axis.Y, context.getClickLocation().y);
            var stand = ground ? DroneStand.facing(player.getDirection()) : null;
            boolean addStand = ground && player.mayBuild() && level.isEmptyBlock(pos) && stand.canSurvive(level, pos);
            boolean onStand = addStand || ground && level.getBlockState(pos).is(KvnMod.DRONE_STAND.get());
            if (onStand) {
                if (!addStand) stand = level.getBlockState(pos);
                if (addStand && !level.isUnobstructed(stand, pos, net.minecraft.world.phys.shapes.CollisionContext.empty()))
                    return InteractionResult.FAIL;
                base = Vec3.atBottomCenterOf(pos).add(0, stand.getShape(level, pos).max(Direction.Axis.Y), 0);
            }
            var type = this == KvnMod.DRONE_ITEM.get() ? KvnMod.FLYING_DRONE.get()
                    : this == KvnMod.SWIFT.get() ? KvnMod.SWIFT_ENTITY.get() : KvnMod.MAVIC_ENTITY.get();
            var box = type.getDimensions().makeBoundingBox(base);
            if (box.minY < level.getMinBuildHeight() || box.maxY > level.getMaxBuildHeight()
                    || !level.getWorldBorder().isWithinBounds(box) || !level.noCollision(box)
                    || !level.getEntitiesOfClass(Drone.class, box).isEmpty()) return InteractionResult.FAIL;
            if (!level.isClientSide) {
                Drone drone = type.create(level);
                if (drone == null) return InteractionResult.FAIL;
                drone.place(player, base, onStand ? DroneStand.yaw(stand, player.getYRot()) : player.getYRot());
                if (!(drone instanceof Swift)) drone.loadCharge(context.getItemInHand());
                if (drone instanceof Swift swift && !swift.fits()) return InteractionResult.FAIL;
                if (drone instanceof Mavic mavic) {
                    mavic.loadItem(context.getItemInHand());
                    if (!level.noCollision(mavic.getBoundingBox())) return InteractionResult.FAIL;
                }
                if (addStand && !level.setBlockAndUpdate(pos, stand)) return InteractionResult.FAIL;
                if (!level.addFreshEntity(drone)) {
                    if (addStand && level.getBlockState(pos) == stand) level.removeBlock(pos, false);
                    return InteractionResult.FAIL;
                }
                level.gameEvent(player, GameEvent.ENTITY_PLACE, base);
                if (!player.getAbilities().instabuild) context.getItemInHand().shrink(1);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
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
        public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
            if (level.isClientSide || !FlightControl.powered(stack)) return;
            Drone drone = FlightControl.find(level, stack);
            if (!selected || (!FlightControl.lost(stack) && (drone == null || !drone.controlledBy(holder)))) {
                FlightControl.stop(stack, level);
            }
        }
    }
}
