package dev.kvn;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.UUID;

final class FiberModem extends HorizontalDirectionalBlock implements EntityBlock {
    private static final MapCodec<FiberModem> CODEC = simpleCodec(FiberModem::new);
    private static final BooleanProperty LIT = BlockStateProperties.LIT;
    private static final VoxelShape NS = Shapes.or(box(4, 0, 3, 12, 4, 13), box(5, 4, 4, 11, 14, 12));
    private static final VoxelShape EW = Shapes.or(box(3, 0, 4, 13, 4, 12), box(4, 4, 5, 12, 14, 11));

    FiberModem() {
        this(Properties.of().strength(0.7f).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
    }

    private FiberModem(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(LIT, false));
    }

    @Override protected MapCodec<FiberModem> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, LIT);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(FACING).getAxis() == Direction.Axis.X ? EW : NS;
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Port(pos, state); }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        if (placer != null && level.getBlockEntity(pos) instanceof Port port) {
            port.owner = placer.getUUID();
            port.setChanged();
        }
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                         Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty()) return InteractionResult.PASS;
        if (player instanceof ServerPlayer server && level.getBlockEntity(pos) instanceof Port port) {
            if (!port.accessible(server)) player.displayClientMessage(Component.translatable("kvn.fiber.denied"), true);
            else if (!port.occupied()) player.displayClientMessage(Component.translatable("hint.kvn.fiber"), true);
            else {
                var cable = port.release();
                if (!cable.isEmpty() && !player.addItem(cable)) player.drop(cable, false);
                player.displayClientMessage(Component.translatable("kvn.fiber.unplugged"), true);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!next.is(this) && !level.isClientSide && level.getBlockEntity(pos) instanceof Port port && port.occupied()) {
            popResource(level, pos, port.release());
        }
        super.onRemove(state, level, pos, next, moving);
    }

    // The outlet is centred on the front of the base in fiber_modem.bbmodel.
    static Vec3 outlet(BlockPos pos, Direction facing) {
        return Vec3.atBottomCenterOf(pos).add(0, 2.0 / 16, 0).relative(facing, 6.25 / 16);
    }

    static final class Port extends BlockEntity {
        private UUID owner, droneId;
        private int returnMeters;

        Port(BlockPos pos, BlockState state) { super(KvnMod.FIBER_PORT.get(), pos, state); }

        boolean accessible(ServerPlayer player) {
            return player.mayBuild() && !player.isSpectator() && (owner == null || owner.equals(player.getUUID()))
                    && player.serverLevel().mayInteract(player, worldPosition);
        }

        boolean occupied() { return droneId != null; }
        boolean matches(Drone drone) { return drone.getUUID().equals(droneId); }

        boolean connect(ServerPlayer player, Drone drone, int meters) {
            Direction facing = getBlockState().getValue(FACING);
            double distance = drone.position().distanceTo(outlet(worldPosition, facing));
            if (distance >= meters) return false;
            owner = player.getUUID();
            droneId = drone.getUUID();
            returnMeters = player.getAbilities().instabuild ? 0 : meters;
            drone.attachFiber(player, worldPosition, facing, meters, distance);
            update();
            return true;
        }

        // The socket owns the only refundable spool, even when the aircraft is unloaded.
        ItemStack release() {
            if (!occupied()) return ItemStack.EMPTY;
            if (((ServerLevel)level).getEntity(droneId) instanceof Drone drone
                    && drone.cableAnchor().filter(worldPosition::equals).isPresent()) {
                drone.clearFiber();
            }
            var cable = FiberSpool.spool(returnMeters);
            droneId = null;
            returnMeters = 0;
            update();
            return cable;
        }

        private void update() {
            setChanged();
            var state = level.getBlockState(worldPosition);
            if (state.is(KvnMod.FIBER_MODEM.get())) level.setBlockAndUpdate(worldPosition, state.setValue(LIT, occupied()));
            level.playSound(null, worldPosition, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.45f, occupied() ? 1.4f : 0.8f);
        }

        @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
            super.saveAdditional(tag, registries);
            if (owner != null) tag.putUUID("Owner", owner);
            if (droneId != null) tag.putUUID("Drone", droneId);
            tag.putInt("ReturnMeters", returnMeters);
        }

        @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
            super.loadAdditional(tag, registries);
            owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
            droneId = tag.hasUUID("Drone") ? tag.getUUID("Drone") : null;
            returnMeters = tag.getInt("ReturnMeters");
        }
    }
}
