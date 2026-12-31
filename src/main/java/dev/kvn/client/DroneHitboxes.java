package dev.kvn.client;

import dev.kvn.Airframe;
import dev.kvn.Drone;
import dev.kvn.Drum;
import dev.kvn.FlightControl;
import dev.kvn.Handheld;
import dev.kvn.Hornet;
import dev.kvn.KvnMod;
import dev.kvn.Mavic;
import dev.kvn.OrientedBox;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class DroneHitboxes {
    @SubscribeEvent
    public static void socketHint(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui || !mc.options.getCameraType().isFirstPerson()
                || !Display.receiver(mc).isEmpty()) return;
        var hand = mc.player.getMainHandItem();
        if (!hand.isEmpty() && Drum.type(hand) == 0) return;
        var hit = Airframe.pick(mc.player,event.getPartialTick().getGameTimeDeltaPartialTick(false));
        if (hit == null || !(hit.drone() instanceof Mavic m)
                || (hit.box().part != OrientedBox.Part.SOCKET && hit.box().part != OrientedBox.Part.POD)) return;
        int i = hit.box().index, type = Drum.slotType(m.layout(),i);
        var name = type == 0 ? Component.translatable("kvn.drum.empty",i+1)
                : Component.literal((i+1)+"  •  ").append(Drum.round(type).getHoverName());
        var g = event.getGuiGraphics();
        int x=g.guiWidth()/2, y=g.guiHeight()/2+19, half=mc.font.width(name)/2+5;
        g.fill(x-half,y-3,x+half,y+11,0xc4121720);
        g.drawCenteredString(mc.font,name,x,y,type == 0 ? 0xff70ffc8 : 0xffffce72);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void pick(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.player.isSpectator()
                || Handheld.isRadio(mc.player.getMainHandItem()) || !Display.receiver(mc).isEmpty()) return;
        var hit = Airframe.pick(mc.player,1);
        if (mc.hitResult instanceof EntityHitResult other && !(other.getEntity() instanceof Drone)
                && (hit == null || mc.player.getEyePosition().distanceToSqr(other.getLocation())
                <= mc.player.getEyePosition().distanceToSqr(hit.point()))) return;
        if (hit != null) {
            mc.hitResult = new EntityHitResult(hit.drone(),hit.point());
            mc.crosshairPickEntity = hit.drone();
        } else if (mc.hitResult instanceof EntityHitResult old && old.getEntity() instanceof Drone) {
            // A gap between the arms should pass through to the block behind it.
            mc.hitResult = mc.player.pick(mc.player.blockInteractionRange(),1,false);
            mc.crosshairPickEntity = null;
        }
    }

    @SubscribeEvent
    public static void outline(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.options.hideGui || event.getCamera()!=mc.gameRenderer.getMainCamera()
                || FlightControl.powered(mc.player.getMainHandItem()) || !Display.receiver(mc).isEmpty()) return;
        boolean debug = mc.getEntityRenderDispatcher().shouldRenderHitBoxes();
        boolean loading = Drum.type(mc.player.getMainHandItem()) != 0;
        if (!debug && !loading && !mc.player.getMainHandItem().isEmpty()) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var pick = Airframe.pick(mc.player,partial);
        boolean socket = pick != null && pick.drone() instanceof Mavic &&
                (pick.box().part == OrientedBox.Part.SOCKET || pick.box().part == OrientedBox.Part.POD);
        if (!debug && !loading && !socket) return;
        var camera = event.getCamera().getPosition();
        var pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        var lines = buffers.getBuffer(RenderType.lines());
        for (var drone : mc.level.getEntitiesOfClass(Drone.class,mc.player.getBoundingBox().inflate(debug ? 24 : 5))) {
            if (drone instanceof Hornet) continue; // SkyDebugMixin draws the rail and the aircraft.
            if (!debug && (!(drone instanceof Mavic m) || m.layout()<0)) continue;
            for (var box : new Airframe(drone,partial).boxes()) {
                boolean slot = box.part == OrientedBox.Part.SOCKET;
                boolean selected = slot && socket && pick.drone()==drone && pick.box().index==box.index;
                if (!debug && !(slot && (selected || loading))) continue;
                int color = switch (box.part) {
                    case BLADE -> 0x54d8ff;
                    case MOTOR -> 0xe7d15b;
                    case CAMERA, POD -> 0xff794d;
                    case SOCKET -> Drum.slotType(((Mavic)drone).layout(),box.index) == 0 ? 0x56ffae : 0xffad43;
                    default -> 0xa39aff;
                };
                var size = box.half.scale(selected ? 1.10 : 1);
                var p = box.center.subtract(camera);
                pose.pushPose();
                pose.translate(p.x,p.y,p.z);
                pose.mulPose(box.rotation);
                LevelRenderer.renderLineBox(pose,lines,-size.x,-size.y,-size.z,size.x,size.y,size.z,
                        (color>>16)/255f, (color>>8&255)/255f, (color&255)/255f,selected || debug ? 1f : 0.45f);
                pose.popPose();
            }
        }
        buffers.endBatch(RenderType.lines());
    }
}
