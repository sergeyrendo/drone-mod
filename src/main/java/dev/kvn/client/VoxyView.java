package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.kvn.Drone;
import dev.kvn.DroneView;
import dev.kvn.FlightControl.DistantView;
import dev.kvn.KvnMod;
import dev.kvn.SkyBurst;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.lang.reflect.Method;
import java.util.ArrayList;

/** Dynamic models stay in Minecraft's depth buffer, alongside Voxy's terrain. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class VoxyView {
    private static Method renderer;
    private static boolean checked,active;
    private static ClientLevel level;
    public static final int FAR=SkyBurst.VIEW_RANGE+128;

    public static boolean active() { return active; }

    // ClientLevel.hasChunk always returns true, even for empty placeholder chunks.
    public static boolean loaded(ClientLevel world,double x,double z) {
        return world.getChunkSource().hasChunk(Mth.floor(x)>>4,Mth.floor(z)>>4);
    }

    private static boolean rendering(LevelRenderer world) {
        // Voxy injects this public getter into LevelRenderer. No mod classes
        // are linked on the server or on clients without the optional mod.
        try {
            if (!checked) {
                checked=true;
                if (ModList.get().isLoaded("voxy")) renderer=world.getClass().getMethod("getVoxyRenderSystem");
            }
            return renderer!=null && renderer.invoke(world)!=null;
        } catch (ReflectiveOperationException e) {
            renderer=null;
            com.mojang.logging.LogUtils.getLogger().warn("Cannot query Voxy renderer, retaining vanilla view",e);
            return false;
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        var connection=mc.getConnection();
        boolean next=mc.level!=null && mc.player!=null && connection!=null && rendering(mc.levelRenderer);
        if (level==mc.level && next==active) return;
        boolean notify=active || next;
        level=mc.level;
        active=next;
        if (notify && connection!=null && mc.player!=null && NetworkRegistry.hasChannel(connection,DistantView.TYPE.id()))
            PacketDistributor.sendToServer(new DistantView(next));
    }

    public static boolean separate(Entity e,Vec3 eye) {
        if (!active || !DroneView.distantEntity(e) || e==Minecraft.getInstance().getCameraEntity()) return false;
        double near=Math.min(0.65*Minecraft.getInstance().gameRenderer.getRenderDistance(),e instanceof Projectile ? 8 : 32);
        return e.distanceToSqr(eye)>near*near;
    }

    // Only replace the normal outdoor distance fog during the KVN draw call.
    // Never disable terrain depth tests or environmental visibility effects.
    public static void draw(Runnable batch) {
        var camera=Minecraft.getInstance().gameRenderer.getMainCamera();
        if (!active || camera.getFluidInCamera()!=FogType.NONE || camera.getEntity() instanceof LivingEntity living
                && (living.hasEffect(MobEffects.BLINDNESS) || living.hasEffect(MobEffects.DARKNESS))) {
            batch.run();
            return;
        }
        float start=RenderSystem.getShaderFogStart(),end=RenderSystem.getShaderFogEnd();
        try {
            RenderSystem.setShaderFogStart(Math.max(start,SkyBurst.VIEW_RANGE*0.65f));
            RenderSystem.setShaderFogEnd(Math.max(end,FAR));
            batch.run();
        } finally {
            RenderSystem.setShaderFogStart(start);
            RenderSystem.setShaderFogEnd(end);
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (!active || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null) return;
        var buffers=mc.renderBuffers().bufferSource();
        var dispatcher=mc.getEntityRenderDispatcher();
        var pose=event.getPoseStack();
        var eye=event.getCamera().getPosition();
        float t=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var visible=new ArrayList<Entity>();
        for (var entity:mc.level.entitiesForRendering()) {
            if (!separate(entity,eye) || entity.isRemoved() || entity.isInvisibleTo(mc.player)) continue;
            if (entity.getPosition(t).distanceToSqr(eye)>SkyBurst.VIEW_RANGE*SkyBurst.VIEW_RANGE) continue;
            if (event.getFrustum().isVisible(entity.getBoundingBoxForCulling().inflate(
                    3+entity.position().distanceTo(entity.getPosition(0))))) visible.add(entity);
        }
        if (visible.isEmpty()) return;
        // Flush vanilla models before changing fog distances.
        buffers.endBatch();
        draw(()->{
            try {
                for (var entity:visible) {
                    Vec3 at=entity.getPosition(t).subtract(eye);
                    float yaw=Mth.rotLerp(t,entity.yRotO,entity.getYRot());
                    int light=loaded(mc.level,entity.getX(),entity.getZ()) ? dispatcher.getPackedLightCoords(entity,t)
                            : LightTexture.pack(0,15);
                    pose.pushPose();
                    try {
                        pose.translate(at.x,at.y,at.z);
                        // Retain a readable silhouette for subpixel aircraft and missiles.
                        if (entity instanceof Drone || entity instanceof Projectile) {
                            float size=entity instanceof Projectile ? 0.45f : entity.getBbWidth();
                            float scale=Mth.clamp(1.7f*SkyEffectView.pixelSize(at.length())/size,1,4);
                            pose.scale(scale,scale,scale);
                        }
                        dispatcher.getRenderer(entity).render(entity,yaw,t,pose,buffers,light);
                    } finally {
                        pose.popPose();
                    }
                }
            } finally {
                buffers.endBatch();
            }
        });
    }
}
