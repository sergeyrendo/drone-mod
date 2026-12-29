package dev.kvn.mixin;

import dev.kvn.client.Display;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.function.Supplier;

@Pseudo
@Mixin(targets="me.cortex.voxy.client.core.rendering.ViewportSelector",remap=false)
abstract class VoxyViewportMixin {
    @Shadow @Final private Supplier<?> creator;
    @Shadow @Final private Map<Object,Object> extraViewports;
    @Unique private final Object kvn$feed = new Object();

    // Give the video pass its own depth history and occlusion state.
    // Voxy frees all extra viewports together on renderer shutdown.
    @Inject(method="getViewport",at=@At("HEAD"),cancellable=true,require=0)
    private void kvn$feedViewport(CallbackInfoReturnable<Object> result) {
        if (!Display.capturing()) return;
        Object viewport=extraViewports.get(kvn$feed);
        if (viewport==null) {
            viewport=creator.get();
            extraViewports.put(kvn$feed,viewport);
        }
        result.setReturnValue(viewport);
    }
}
