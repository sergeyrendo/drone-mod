package dev.kvn.mixin;

import dev.kvn.DroneView;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity", remap = false)
abstract class EntityViewMixin {
    @ModifyVariable(method = {"updatePlayer", "m_140497_"}, at = @At("STORE"), ordinal = 0)
    private Vec3 kvn$nearestView(Vec3 offset, ServerPlayer player) {
        return DroneView.trackingDistance(player, offset);
    }
}
