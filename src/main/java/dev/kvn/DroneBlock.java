package dev.kvn;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class DroneBlock extends HorizontalDirectionalBlock {
    private static final MapCodec<DroneBlock> CODEC = simpleCodec(DroneBlock::new);

    @Override protected MapCodec<DroneBlock> codec() { return CODEC; }

    private enum Pod implements StringRepresentable {
        STANDARD, OG7V, TBG7V;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private static final EnumProperty<Pod> POD = EnumProperty.create("pod", Pod.class);

    // The frame extends over the adjacent blocks. Leave the space under the arms open.
    private static final VoxelShape FRAME = Block.box(-7.5, 10, -7.5, 23.5, 12, 23.5);
    private static final VoxelShape NORTH_SOUTH = Shapes.or(FRAME,
            Block.box(3.5, 1, -4, 12.5, 10, 20),
            Block.box(5, 3, -14, 11, 9, 30),
            Block.box(3.5, 12, -1, 12.5, 18, 17));
    private static final VoxelShape EAST_WEST = Shapes.or(FRAME,
            Block.box(-4, 1, 3.5, 20, 10, 12.5),
            Block.box(-14, 3, 5, 30, 9, 11),
            Block.box(-1, 12, 3.5, 17, 18, 12.5));

    DroneBlock() {
        this(Properties.of().strength(0.4F).sound(SoundType.METAL).noOcclusion().noCollission());
    }

    private DroneBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.SOUTH).setValue(POD, Pod.STANDARD));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, POD);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            BlockState next = state.cycle(POD);
            if (level.setBlockAndUpdate(pos, next)) {
                level.playSound(null, pos, SoundEvents.ARMOR_EQUIP_IRON.value(), SoundSource.BLOCKS, 0.5F, 1.2F);
                player.displayClientMessage(Component.translatable("pod.kvn." + next.getValue(POD).getSerializedName()), true);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(FACING).getAxis() == Direction.Axis.Z ? NORTH_SOUTH : EAST_WEST;
    }
}
