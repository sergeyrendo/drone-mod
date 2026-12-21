package dev.kvn.mixin;

import dev.kvn.SkyArmor;
import dev.kvn.SkyRanger;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(value=EntityLookup.class, remap=false)
abstract class SkyLookupMixin implements SkyArmor.TrackedVehicles {
    @Unique private final List<SkyRanger> kvn$tracked = new ArrayList<>();

    @Override public List<SkyRanger> kvn$vehicles() { return kvn$tracked; }

    @Inject(method="add", at=@At("TAIL"))
    private void kvn$track(EntityAccess entity, CallbackInfo ci) {
        if (entity instanceof SkyRanger sky && ((EntityLookup<?>)(Object)this).getEntity(sky.getUUID())==sky
                && !kvn$tracked.contains(sky)) kvn$tracked.add(sky);
    }

    @Inject(method="remove", at=@At("TAIL"))
    private void kvn$untrack(EntityAccess entity, CallbackInfo ci) {
        if (entity instanceof SkyRanger sky) kvn$tracked.remove(sky);
    }
}
