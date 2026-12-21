package dev.kvn.mixin;

import dev.kvn.DroneView;
import dev.kvn.NativeFire;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.player.firesystem.fire.FireWind;
import ru.player.firesystem.fire.WorldFire;

@Mixin(value = WorldFire.class, remap = false)
abstract class WorldFireMixin implements NativeFire.World {
    @Shadow @Final private Long2ObjectOpenHashMap<FireCellAccess> cells;
    @Shadow @Final private Long2FloatOpenHashMap heat;
    @Shadow private Vec3 wind;
    @Shadow private void remove(long key) { throw new AssertionError(); }
    @Shadow abstract void clearScorch(BlockPos pos);
    @Shadow private void sync(ServerLevel level, long time) { throw new AssertionError(); }
    @Shadow private static DamageSource smokeDamage(ServerLevel level) { throw new AssertionError(); }
    @Shadow static boolean allowed(ServerLevel level) { throw new AssertionError(); }
    @Unique private NativeFire kvn$fire;

    @Override public void kvn$remove(long key) { remove(key); }
    @Override public void kvn$clear(BlockPos pos) { clearScorch(pos); }
    @Override public DamageSource kvn$smoke(ServerLevel level) { return smokeDamage(level); }

    // Preserve AFS's SavedData, command/API entry points and network deltas.
    // Exactly one solver runs, including when a level only needs a removal delta.
    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private void kvn$update(ServerLevel level, long time, CallbackInfo ci) {
        ci.cancel();
        if (!cells.isEmpty() || !heat.isEmpty()) {
            if (kvn$fire == null) kvn$fire = new NativeFire();
            wind = FireWind.at(level);
            WorldFire data = (WorldFire)(Object)this;
            kvn$fire.step(level, time, wind, allowed(level), data, this, cells, heat);
            if (!cells.isEmpty()) data.setDirty();
        }
        sync(level, time);
    }

    @Inject(method = "igniteBlock", at = @At("RETURN"))
    private void kvn$stain(ServerLevel level, BlockPos pos, float power, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ() && cells.containsKey(pos.asLong())) NativeFire.stain(level, pos, false);
    }

    @Inject(method = "igniteSurface(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;IBB)Z",
            at = @At("RETURN"))
    private void kvn$ground(ServerLevel level, BlockPos pos, int fuel, byte smoke, byte generation,
                            CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ()) NativeFire.stain(level, pos, true);
    }

    @Inject(method = "near", at = @At("RETURN"), cancellable = true)
    private static void kvn$fpv(ServerPlayer player, long key, CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValueZ() && DroneView.seesFire(player, key)) result.setReturnValue(true);
    }
}
