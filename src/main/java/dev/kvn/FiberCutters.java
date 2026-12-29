package dev.kvn;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class FiberCutters extends Item {
    FiberCutters() { super(new Properties().durability(128)); }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack=player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.success(stack);
        return player instanceof ServerPlayer server && cut(server,hand)
                ? InteractionResultHolder.consume(stack) : InteractionResultHolder.fail(stack);
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        if (context.getLevel().isClientSide) return InteractionResult.SUCCESS;
        return context.getPlayer() instanceof ServerPlayer player && cut(player,context.getHand())
                ? InteractionResult.CONSUME : InteractionResult.FAIL;
    }

    static boolean cut(ServerPlayer player, InteractionHand hand) {
        if (!player.mayBuild() || player.isSpectator() || !player.getItemInHand(hand).is(KvnMod.CUTTERS.get())) return false;
        var world=player.serverLevel();
        Vec3 eye=player.getEyePosition(), look=player.getLookAngle();
        double reach=player.blockInteractionRange();
        Drone target=null;
        Vec3 hit=null;
        for (var entity:world.getAllEntities()) {
            if (!(entity instanceof Drone drone) || drone.serverFiber==null || !drone.isAlive()) continue;
            Vec3 point=drone.serverFiber.hit(eye,look,reach);
            if (point==null || eye.distanceTo(point)>reach || !world.mayInteract(player,net.minecraft.core.BlockPos.containing(point))) continue;
            var ray=world.clip(new ClipContext(eye,point,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player));
            if (ray.getType()!=HitResult.Type.MISS) continue;
            target=drone;
            hit=point;
            reach=eye.distanceTo(point);
        }
        if (target==null) return false;
        target.cutFiber(hit);
        world.playSound(null,hit.x,hit.y,hit.z,SoundEvents.SHEEP_SHEAR,SoundSource.BLOCKS,.85f,1.3f);
        player.getItemInHand(hand).hurtAndBreak(1,player,hand==InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
        return true;
    }
}
