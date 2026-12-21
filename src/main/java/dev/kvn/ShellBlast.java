package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.EventHooks;

import java.util.List;

/** A direct hit can break one tough block, without raising the blast radius. */
final class ShellBlast extends Explosion {
    private final BlockPos target;
    private final Door door;
    private final boolean breakable;
    private record Door(BlockPos base, BlockPos top, BlockState lower, BlockState upper) {}

    ShellBlast(ServerLevel level, SkyRanger sky, Player gunner, Vec3 p, float power, BlockPos target) {
        super(level,sky,level.damageSources().explosion(sky,gunner),null,p.x,p.y,p.z,power,false,
                level.getGameRules().getBoolean(GameRules.RULE_TNT_EXPLOSION_DROP_DECAY)
                        ? BlockInteraction.DESTROY_WITH_DECAY : BlockInteraction.DESTROY,
                ParticleTypes.EXPLOSION,ParticleTypes.EXPLOSION_EMITTER,SoundEvents.GENERIC_EXPLODE);
        this.target=target.immutable();
        BlockState state=level.getBlockState(target);
        breakable=canBreak(level,target,state);
        door=breakable && state.getBlock() instanceof DoorBlock ? door(level,target,state) : null;
    }

    static boolean canBreak(ServerLevel level, BlockPos pos, BlockState state) {
        return !state.isAir() && !state.is(Blocks.BEDROCK) && !state.is(Blocks.OBSIDIAN)
                && !state.is(Tags.Blocks.OBSIDIANS) && state.getDestroySpeed(level,pos)>=0
                && level.getWorldBorder().isWithinBounds(pos);
    }

    private static Door door(ServerLevel level, BlockPos pos, BlockState state) {
        BlockPos base=state.getValue(DoorBlock.HALF)==DoubleBlockHalf.UPPER ? pos.below() : pos.immutable();
        BlockPos top=base.above();
        BlockState lower=level.getBlockState(base), upper=level.getBlockState(top);
        if (!lower.is(state.getBlock()) || !upper.is(state.getBlock())
                || lower.getValue(DoorBlock.HALF)!=DoubleBlockHalf.LOWER
                || upper.getValue(DoorBlock.HALF)!=DoubleBlockHalf.UPPER
                || lower.hasBlockEntity() || upper.hasBlockEntity()
                || !canBreak(level,base,lower) || !canBreak(level,top,upper)
                || lower.getShape(level,base).isEmpty()) return null;
        return new Door(base,top,lower,upper);
    }

    void include(List<BlockPos> affected) {
        if (!breakable) {
            affected.remove(target);
        } else if (door!=null) {
            if (!affected.contains(door.base)) affected.add(door.base);
            if (!affected.contains(door.top)) affected.add(door.top);
        } else if (!affected.contains(target)) affected.add(target);
    }

    /** Only allow ignition at the impact if the direct block survived protection checks. */
    boolean detonate(ServerLevel level, BlockHitResult hit, Vec3 flight) {
        if (EventHooks.onExplosionStart(level,this)) return false;
        explode();
        if (door==null) {
            boolean allowed=breakable && getToBlow().contains(target);
            finalizeExplosion(false);
            return allowed;
        }
        BlockPos base=door.base, top=door.top;
        BlockState lower=door.lower, upper=door.upper;
        boolean bottomAllowed=getToBlow().remove(base);
        boolean topAllowed=getToBlow().remove(top);
        FallingDoor panel=null;
        if (bottomAllowed && topAllowed && level.getBlockState(base)==lower && level.getBlockState(top)==upper) {
            panel=new FallingDoor(KvnMod.FALLING_DOOR.get(),level);
            panel.release(base,lower,upper,hit,flight);
            // Vanilla breaks the matching upper half and evaluates the lower half's
            // loot table once. Carry its result with the panel until it settles.
            var drops=panel.drops;
            lower.onExplosionHit(level,base,this,(stack,pos)->drops.add(stack));
        }
        finalizeExplosion(false);
        if (panel==null) return false;
        if (level.getBlockState(base).is(lower.getBlock()) || level.getBlockState(top).is(upper.getBlock())
                || !level.addFreshEntity(panel)) {
            for (var stack:panel.drops) Block.popResource(level,base,stack);
            return false;
        }
        panel.playBreak();
        return true;
    }
}
