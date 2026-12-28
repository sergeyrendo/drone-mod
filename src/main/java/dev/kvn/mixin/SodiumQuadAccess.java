package dev.kvn.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets="net.caffeinemc.mods.sodium.client.render.frapi.mesh.QuadViewImpl",remap=false)
public interface SodiumQuadAccess {
    @Invoker("x") float kvn$x(int i);
    @Invoker("y") float kvn$y(int i);
    @Invoker("z") float kvn$z(int i);
}
