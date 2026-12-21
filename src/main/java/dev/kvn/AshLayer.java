package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Settled ash has terrain geometry and no ticker or block entity. */
public final class AshLayer extends Block {
    private static final VoxelShape SHAPE = box(0,0,0,16,1,16);

    AshLayer() {
        super(Properties.of().mapColor(MapColor.COLOR_GRAY).sound(SoundType.SAND)
                .strength(0.08f).replaceable().noOcclusion().noCollission());
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos support = pos.below();
        return level.getBlockState(support).isFaceSturdy(level, support, Direction.UP);
    }

    @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                               LevelAccessor level, BlockPos pos, BlockPos other) {
        return side == Direction.DOWN && !state.canSurvive(level, pos)
                ? net.minecraft.world.level.block.Blocks.AIR.defaultBlockState() : state;
    }

    public static void settle(ServerLevel level, BlockPos start) {
        if (!level.hasChunkAt(start)) return;
        BlockPos.MutableBlockPos cursor = start.mutable();
        for (int i = 0; i < 16 && !level.isOutsideBuildHeight(cursor); i++) {
            if (!level.isEmptyBlock(cursor)) return;
            cursor.move(Direction.DOWN);
            BlockState floor = level.getBlockState(cursor);
            if (floor.isAir()) continue;
            if (floor.getFluidState().isEmpty() && floor.isFaceSturdy(level, cursor, Direction.UP)) {
                level.setBlock(cursor.above(), KvnMod.ASH.get().defaultBlockState(), Block.UPDATE_ALL);
            }
            return;
        }
    }
}
