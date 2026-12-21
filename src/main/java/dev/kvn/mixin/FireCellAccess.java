package dev.kvn.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Fire System retains ownership of persistence, replication and the public ignition API. */
@Mixin(targets = "ru.player.firesystem.fire.WorldFire$Cell", remap = false)
public interface FireCellAccess {
    @Accessor("pos") long kvn$key();
    @Accessor("surface") boolean kvn$surface();
    @Accessor("intensity") float kvn$power();
    @Accessor("intensity") void kvn$power(float value);
    @Accessor("peak") float kvn$peak();
    @Accessor("peak") void kvn$peak(float value);
    @Accessor("fuel") int kvn$fuel();
    @Accessor("fuel") void kvn$fuel(int value);
    @Accessor("maxFuel") int kvn$capacity();
    @Accessor("age") int kvn$age();
    @Accessor("age") void kvn$age(int value);
    @Accessor("gen") byte kvn$generation();
    @Accessor("smoke") byte kvn$smoke();
}
