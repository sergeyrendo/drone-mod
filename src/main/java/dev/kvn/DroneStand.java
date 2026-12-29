package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_AXIS;

/** Two loose bricks in one block space. The flight solver uses the same two shapes. */
final class DroneStand extends Block {
    private static final int HEIGHT = 3;
    // Swift motor centres are at +/-6.91, +/-5.57 pixels. KVN's feet are
    // at +/-6.33, +/-5.33. Leave the full middle ten pixels open.
    private static final VoxelShape ALONG_Z = Shapes.or(box(0,0,1,3,HEIGHT,15), box(13,0,1,16,HEIGHT,15));
    private static final VoxelShape ALONG_X = Shapes.or(box(1,0,0,15,HEIGHT,3), box(1,0,13,15,HEIGHT,16));

    static float yaw(BlockState stand, float yaw) {
        int axis = stand.getValue(HORIZONTAL_AXIS) == Direction.Axis.Z ? 0 : 90;
        return axis + 180 * Math.round((yaw - axis) / 180f);
    }

    DroneStand() {
        super(Properties.of().mapColor(MapColor.TERRACOTTA_RED).strength(.25f).noOcclusion().noLootTable());
    }

    static BlockState facing(Direction direction) {
        return KvnMod.DRONE_STAND.get().defaultBlockState().setValue(HORIZONTAL_AXIS, direction.getAxis());
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(HORIZONTAL_AXIS);
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        return rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90
                ? state.cycle(HORIZONTAL_AXIS) : state;
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(HORIZONTAL_AXIS) == Direction.Axis.Z ? ALONG_Z : ALONG_X;
    }

    @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos below = pos.below();
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
    }

    @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                                LevelAccessor level, BlockPos pos, BlockPos other) {
        return side == Direction.DOWN && !state.canSurvive(level, pos) ? Blocks.AIR.defaultBlockState() : state;
    }
}
