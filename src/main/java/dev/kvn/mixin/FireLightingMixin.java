package dev.kvn.mixin;

import dev.kvn.client.Display;
import dev.kvn.client.FireDetail;
import dev.kvn.client.FireHeat;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.multiplayer.ClientLevel;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.player.firesystem.client.FireLighting;
import ru.player.firesystem.client.BlockFireClient;
import ru.player.firesystem.api.client.FireClientHooks;

import java.util.List;

@Mixin(value = FireLighting.class, remap = false)
abstract class FireLightingMixin {
    @Shadow private static List<FireLighting.Light> lights;
    @Shadow private static List<AABB> boxList;
    @Shadow private static long boxesAt;
    @Shadow private static BlockPos origin;
    @Shadow private static void buildLayer(ClientLevel level,int layer) { throw new AssertionError(); }

    // Keep AFS's depth copy, light hooks, packed voxel grid and shader-pack
    // opt-out. Substitute only the program that shades the fullscreen quad.
    @ModifyExpressionValue(method="render0",at=@At(value="FIELD",
            target="Lru/player/firesystem/client/FireLighting;shader:Lnet/minecraft/client/renderer/ShaderInstance;"))
    private static ShaderInstance kvn$softLight(ShaderInstance original) {
        return FireHeat.lightingShader(original);
    }

    // The light pass copies the *main* framebuffer. A drone renders to a different one.
    @Inject(method = "render0", at = @At("HEAD"), cancellable = true)
    private static void kvn$mainViewOnly(CallbackInfo ci) {
        if (Display.capturing()) ci.cancel();
    }

    @ModifyExpressionValue(method="gather",at=@At(value="INVOKE",
            target="Lru/player/firesystem/client/BlockFireClient;fireLights()Ljava/util/List;"))
    private static List<BlockFireClient.FireLight> kvn$interpolate(List<BlockFireClient.FireLight> source,Vec3 eye,float partial) {
        return FireHeat.smooth(source,partial);
    }

    @Inject(method = "gather", at = @At("RETURN"), cancellable = true)
    private static void kvn$nearLights(Vec3 camera, float partial, CallbackInfoReturnable<List<FireLighting.Light>> ci) {
        ci.setReturnValue(FireHeat.lights(ci.getReturnValue(),camera,partial));
    }

    @Inject(method="boxes",at=@At("HEAD"))
    private static void kvn$frame(ClientLevel level,Vec3 eye,BlockPos grid,CallbackInfoReturnable<float[]> ci) {
        if (level.getGameTime()==boxesAt) boxList=FireHeat.frameBoxes(level);
        else FireHeat.beginCasters();
    }

    // Respect any custom occluders supplied by a third-party renderer.
    @WrapOperation(method="boxes",at=@At(value="INVOKE",
            target="Lru/player/firesystem/api/client/FireClientHooks;shadowBoxes(Lnet/minecraft/world/entity/Entity;J)Ljava/util/List;"))
    private static List<AABB> kvn$movingShadows(FireClientHooks hooks,Entity entity,long tick,Operation<List<AABB>> original) {
        List<AABB> custom=original.call(hooks,entity,tick);
        return FireHeat.remember(entity,custom);
    }

    // Only the final return is reached after AFS has actually applied its lighting.
    @Inject(method="render0",at=@At("TAIL"))
    private static void kvn$risingHeat(RenderLevelStageEvent event,CallbackInfo ci) {
        FireHeat.draw(event,lights);
    }

    // Flicker can move the centroid across an eight-block grid boundary every
    // frame. Reuse the current 96x48x96 volume for small centre changes.
    @Redirect(method = "render0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/core/BlockPos;equals(Ljava/lang/Object;)Z"))
    private static boolean kvn$stableGrid(BlockPos wanted, Object existing) {
        return existing instanceof BlockPos origin && FireDetail.keepShadowGrid(
                wanted.getX()-origin.getX(),wanted.getY()-origin.getY(),wanted.getZ()-origin.getZ());
    }

    // Upload changed layers before drawing, without rebuilding the entire grid.
    @Inject(method="render0",at=@At(value="INVOKE",target="Lnet/minecraft/client/multiplayer/ClientLevel;getTimeOfDay(F)F"))
    private static void kvn$changedLayers(RenderLevelStageEvent event,CallbackInfo ci) {
        for (int i=0;i<4;i++) {
            int y=FireHeat.nextChanged(origin);
            if (y<0) break;
            buildLayer(net.minecraft.client.Minecraft.getInstance().level,y);
        }
    }

    // Refresh two 96x96 shadow layers per tick. Initial grid creation remains intact.
    @ModifyConstant(method = "render0", constant = @Constant(intValue = 6))
    private static int kvn$shadowUpdates(int original) {
        return 2;
    }
}
