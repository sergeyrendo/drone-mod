package dev.kvn.mixin;

import dev.kvn.client.Display;
import dev.kvn.client.FireDetail;
import dev.kvn.client.FireAudio;
import dev.kvn.client.FireFront;
import dev.kvn.client.FireOrder;
import dev.kvn.client.FireScorch;
import dev.kvn.client.SkyParticles;
import dev.kvn.client.VoxyView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.player.firesystem.client.BlockFireClient;
import ru.player.firesystem.client.particle.FireEmberParticle;
import ru.player.firesystem.client.particle.FireSmokeParticle;
import ru.player.firesystem.fire.FireCellsPayload;
import ru.player.firesystem.fire.ScorchPayload;

import java.util.function.Supplier;

/** The upstream tick orders cells nearest first. Budget before geometry and particle allocation. */
@Mixin(value = BlockFireClient.class, remap = false)
abstract class BlockFireMixin {
    @Unique private static final FireOrder kvn$order = new FireOrder();
    @Unique private static int kvn$flames;
    @Unique private static int kvn$depth;
    @Unique private static int kvn$embers;
    @Unique private static double kvn$radius;
    @Unique private static Vec3 kvn$eye;
    @Unique private static ParticleStatus kvn$quality;

    @Inject(method = "acceptScorch", at = @At("RETURN"))
    private static void kvn$scorch(ScorchPayload packet, CallbackInfo ci) {
        FireScorch.changed(packet);
    }

    @Inject(method = "accept", at = @At("HEAD"))
    private static void kvn$kindle(FireCellsPayload packet, CallbackInfo ci) {
        SkyParticles.ignitions(packet);
    }

    @Redirect(method = "tick0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;getPosition()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 kvn$view(net.minecraft.client.Camera camera) {
        return kvn$eye;
    }

    @Inject(method = "tick0", at = @At("HEAD"))
    private static void kvn$begin(CallbackInfo ci) {
        kvn$order.begin();
        Minecraft mc = Minecraft.getInstance();
        FireAudio.begin(mc);
        kvn$quality = mc.options.particles().get();
        kvn$flames = FireDetail.budget(kvn$quality, 192);
        kvn$depth = FireDetail.budget(kvn$quality, 192);
        kvn$embers = FireDetail.budget(kvn$quality, 4);
        kvn$eye = Display.fireEye(mc);
        kvn$radius = VoxyView.active() ? 192 : Math.min(192, mc.options.getEffectiveRenderDistance() * 16);
        // Upstream returns early without retiring lights when the last fire goes out.
        if (BlockFireClient.cells().isEmpty() || mc.level == null) BlockFireClient.fireLights().clear();
    }

    @Redirect(method = "tick0", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(Lnet/minecraft/core/Position;)D"))
    private static double kvn$distance(net.minecraft.core.BlockPos pos, net.minecraft.core.Position camera) {
        FireAudio.visit(pos);
        double d = pos.distToCenterSqr(camera);
        if (d < kvn$radius*kvn$radius) kvn$order.record(d);
        return d;
    }

    @Redirect(method = "tick0", at = @At(value = "INVOKE",
            target = "Ljava/util/ArrayList;sort(Ljava/util/Comparator;)V"))
    private static void kvn$nearest(java.util.ArrayList<Object> cells, java.util.Comparator<Object> byDistance) {
        kvn$order.nearest(cells,byDistance,FireDetail.budget(kvn$quality,240));
    }

    @Inject(method = "tick0", at = @At("RETURN"))
    private static void kvn$audio(CallbackInfo ci) {
        FireAudio.end();
        FireFront.connect(kvn$eye);
    }

    @Inject(method = "crackle", at = @At("HEAD"), cancellable = true)
    private static void kvn$replaceCrackle(CallbackInfo ci) { ci.cancel(); }

    @ModifyConstant(method = "tick0", constant = @Constant(doubleValue = 102400.0))
    private static double kvn$cellRadius(double original) {
        return kvn$radius * kvn$radius;
    }

    // The first 64 is the side-face cutoff. Leave the smoke emission LOD alone.
    @ModifyConstant(method = "tick0", constant = @Constant(doubleValue = 64.0, ordinal = 0))
    private static double kvn$sideFaces(double original) { return kvn$radius; }

    @ModifyConstant(method = "tick0", constant = @Constant(floatValue = 1.35f, ordinal = 0))
    private static float kvn$naturalHeight(float original) { return 1; }

    @ModifyConstant(method = "tick0", constant = @Constant(intValue = 1200))
    private static int kvn$cells(int original) {
        return FireDetail.budget(kvn$quality, 240) - 1;
    }

    @ModifyConstant(method = "tick0", constant = {@Constant(intValue = 8), @Constant(intValue = 16)})
    private static int kvn$smoke(int original) {
        return FireDetail.budget(kvn$quality, original / 2);
    }

    @Redirect(method = "tick0", require = 2, at = @At(value = "INVOKE",
            target = "Lru/player/firesystem/client/particle/FireSmokeParticle;spawn(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;FFIFFFFFLjava/util/function/Supplier;)Z"))
    private static boolean kvn$plume(ClientLevel level, Vec3 pos, Vec3 velocity, float start, float end,
                                     int life, float foot, float top, float lift, float alpha, float glow,
                                     Supplier<Vec3> wind) {
        double distance = pos.distanceToSqr(kvn$eye);
        float fade = FireDetail.fade(distance, Math.min(144,kvn$radius));
        if (fade < 0.08f) return false;
        // Retain material differences while limiting the area of overlapping smoke.
        return FireSmokeParticle.spawn(level,pos,velocity,Math.min(1.35f,start*1.5f),
                Math.min(5.8f,end*1.45f),FireDetail.smokeLife((int)(life*1.26f),distance),
                foot*.76f,top*.58f,lift*1.18f,Math.min(.88f,alpha*1.18f)*fade,
                Math.min(1.32f,glow*1.4f),wind);
    }

    @Redirect(method = "tick0", at = @At(value = "INVOKE",
            target = "Lru/player/firesystem/client/particle/FireEmberParticle;spawn(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Ljava/util/function/Supplier;)V"))
    private static void kvn$cinders(ClientLevel level, Vec3 pos, Vec3 velocity, Supplier<Vec3> wind) {
        if (kvn$embers>0 && pos.distanceToSqr(kvn$eye)<40*40) {
            kvn$embers--;
            FireEmberParticle.spawn(level,pos,velocity,wind);
        }
    }

    @Redirect(method = "tick0", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lru/player/firesystem/client/particle/AttachedFlameParticle;attachFire(ILnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;FFIF)V"))
    private static void kvn$emit(int key, Vec3 base, Vec3 footprint, Vec3 axis, Vec3 bend,
                                 float height, float heat, int count, float blaze) {
        if (kvn$flames == 0) return;
        double distance = base.distanceToSqr(kvn$eye);
        float fade = VoxyView.active() ? 1 : FireDetail.fade(distance, kvn$radius);
        if (fade <= 0.01f) return;
        int emit = FireDetail.layers(distance,kvn$depth);
        kvn$flames--;
        kvn$depth-=emit-1;
        FireFront.attach(key, base, footprint, axis, bend, height, heat * fade, emit, blaze);
    }

    // The second AFS call creates a flame in empty space at a vent. Only
    // the first call is attached to an actual burning block or surface.
    @Redirect(method = "tick0", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lru/player/firesystem/client/particle/AttachedFlameParticle;attachFire(ILnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;FFIF)V"))
    private static void kvn$skipVent(int key, Vec3 base, Vec3 footprint, Vec3 axis, Vec3 bend,
                                    float height, float heat, int count, float blaze) {}
}
