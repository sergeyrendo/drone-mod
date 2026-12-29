package dev.kvn.mixin;

import dev.kvn.SkyArmor;
import dev.kvn.ModelBounds;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Shapes.class, remap = false)
abstract class SkyCollisionMixin {
    // EntityGetter calls Shapes.create on each collidable entity's bounds.
    @Inject(method = "create(Lnet/minecraft/world/phys/AABB;)Lnet/minecraft/world/phys/shapes/VoxelShape;", at = @At("HEAD"), cancellable = true)
    private static void kvn$skyShape(AABB bounds, CallbackInfoReturnable<VoxelShape> result) {
        if (bounds instanceof SkyArmor.Target target) result.setReturnValue(target.shape());
        else if (bounds instanceof ModelBounds parts) result.setReturnValue(parts.shape());
    }
}
