package dev.kvn.mixin;

import dev.kvn.SkyArmor;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

@Mixin(value=LevelEntityGetterAdapter.class, remap=false)
abstract class SkySectionMixin {
    @Shadow @Final private EntityLookup<?> visibleEntities;

    // Vanilla's section search allows two blocks to either side of the origin
    // and four above it. A player can be on the nose beyond that search.
    @Inject(method="get(Lnet/minecraft/world/phys/AABB;Ljava/util/function/Consumer;)V", at=@At("TAIL"))
    private void kvn$overhang(AABB query, Consumer<EntityAccess> accept, CallbackInfo ci) {
        var vehicles=((SkyArmor.TrackedVehicles)visibleEntities).kvn$vehicles();
        for (int i=vehicles.size()-1;i>=0;i--) {
            var sky=vehicles.get(i);
            var bounds=sky.getBoundingBox();
            if (!query.intersects(bounds)) continue;
            var pos=sky.blockPosition();
            int x=pos.getX()>>4, y=pos.getY()>>4, z=pos.getZ()>>4;
            if (x>=SectionPos.posToSectionCoord(query.minX-2) && x<=SectionPos.posToSectionCoord(query.maxX+2)
                    && z>=SectionPos.posToSectionCoord(query.minZ-2) && z<=SectionPos.posToSectionCoord(query.maxZ+2)
                    && y>=SectionPos.posToSectionCoord(query.minY-4) && y<=SectionPos.posToSectionCoord(query.maxY)) continue;
            if (bounds.intersects(query)) accept.accept(sky);
        }
    }
}
