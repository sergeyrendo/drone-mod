package dev.kvn.client;

import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import dev.kvn.SkyRanger;
import dev.kvn.SkyRadar;
import net.minecraft.client.gui.GuiGraphics;
import dev.kvn.SkyRadar.Contact;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import java.util.List;

@Mod.EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class SkyRangerClient {
    static final KeyMapping RELOAD = new KeyMapping("key.kvn.sky.reload", GLFW.GLFW_KEY_R, "key.categories.kvn");
    static final KeyMapping RADAR = new KeyMapping("key.kvn.sky.radar", GLFW.GLFW_KEY_Z, "key.categories.kvn");
    static final KeyMapping LOCK = new KeyMapping("key.kvn.sky.lock", GLFW.GLFW_KEY_X, "key.categories.kvn");
    static final KeyMapping CONSOLE = new KeyMapping("key.kvn.sky.console", GLFW.GLFW_KEY_C, "key.categories.kvn");
    private static List<Contact> contacts = List.of();

    public static void sweep(SkyRadar.Sweep report) {
        var sky = vehicle();
        if (sky != null && sky.getId()==report.vehicle()) contacts = report.contacts();
    }

    private static boolean used, useHeld = true;
    private static boolean clicked, held;
    private static int requested;
    private static float projection = 1.4f;
    private static float chase=9, oldChase=9, desiredChase=9;
    static final org.joml.Quaternionf view = new org.joml.Quaternionf();
    static float viewYaw;

    private static SkyRanger vehicle() {
        var player = Minecraft.getInstance().player;
        return player != null && player.getVehicle() instanceof SkyRanger sky ? sky : null;
    }

    public static boolean observing(int entityId) {
        var sky = vehicle();
        return sky!=null && sky.lockId()==entityId;
    }

    private static Vec3 tracked(SkyRanger sky,float partial) {
        if (sky.lockId()<=0) return null;
        var target = sky.level().getEntity(sky.lockId());
        if (target!=null) return SkyRadar.center(target,partial);
        for (Contact c : contacts) if (c.id()==sky.lockId()) return c.point();
        return null;
    }

    @SubscribeEvent public static void zoom(ViewportEvent.ComputeFov event) {
        if (!event.usedConfiguredFov()) return;
        double zoom = SkyOptics.zoom((float)event.getPartialTick());
        if (zoom>1) event.setFOV(Math.toDegrees(2*Math.atan(Math.tan(Math.toRadians(event.getFOV())/2)/zoom)));
    }

    @SubscribeEvent public static void overlay(RenderGuiOverlayEvent.Pre event) {
        if (Minecraft.getInstance().screen instanceof SkyRadarScreen) {
            event.setCanceled(true);
            return;
        }
        if (!SkyOptics.active()) return;
        var id = event.getOverlay().id();
        if (id.equals(VanillaGuiOverlay.CROSSHAIR.id()) || id.equals(VanillaGuiOverlay.HOTBAR.id())) event.setCanceled(true);
    }

    @SubscribeEvent public static void seat(InputEvent.Key event) {
        var mc = Minecraft.getInstance();
        if (vehicle() == null || mc.screen != null || event.getAction() != GLFW.GLFW_PRESS) return;
        for (int i=0; i<3; i++) {
            var key = mc.options.keyHotbarSlots[i];
            if (key.matches(event.getKey(),event.getScanCode())) {
                requested = i+1;
                key.consumeClick();
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void interact(InputEvent.InteractionKeyMappingTriggered event) {
        if (vehicle() == null) return;
        if (event.isAttack()) clicked = true;
        if (event.isUseItem()) used = true;
        event.setSwingHand(false);
        event.setCanceled(true);
    }

    @SubscribeEvent public static void joined(net.minecraftforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() && event.getEntity() instanceof SkyRanger sky) SkyEngine.watch(sky);
    }

    @SubscribeEvent public static void unload(net.minecraftforge.event.level.LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            SkyEngine.clear();
            SkyParticles.clear();
            SkyCases.clear();
            chase=oldChase=desiredChase=9;
            contacts = List.of();
        }
    }

    @SubscribeEvent public static void wheel(InputEvent.MouseScrollingEvent event) {
        var mc=Minecraft.getInstance();
        var sky=vehicle();
        if (sky==null || mc.screen!=null || mc.getCameraEntity()!=mc.player) return;
        float steps=(float)event.getScrollDelta();
        if (!mc.options.getCameraType().isFirstPerson()) {
            desiredChase=Mth.clamp(desiredChase-steps*1.5f,5,27);
        } else if (sky.seat(mc.player)==SkyRanger.GUNNER && sky.lockId()<=0) {
            SkyOptics.adjust(steps);
        } else return;
        event.setCanceled(true);
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        var sky = vehicle();
        if (!mc.isPaused()) {
            oldChase=chase;
            chase=Mth.lerp(0.36f,chase,desiredChase);
            if (Math.abs(chase-desiredChase)<0.01f) chase=desiredChase;
            SkyOptics.tick(sky);
            SkyEngine.tick(mc);
            SkyCases.tick(mc);
        }
        boolean reload = false, radar = false, lock = false;
        while (RELOAD.consumeClick()) reload = true;
        if (reload && sky == null && mc.player != null && mc.screen == null && !mc.isPaused()
                && mc.player.getMainHandItem().is(KvnMod.CHIPA.get())) {
            FlightControl.chipa(dev.kvn.Chipa.Action.RELOAD);
        }
        while (RADAR.consumeClick()) radar = true;
        while (LOCK.consumeClick()) lock = true;
        boolean open = false;
        while (CONSOLE.consumeClick()) open = true;
        if (sky != null && !mc.isPaused()) {
            var keys = mc.options;
            boolean active = mc.screen == null && mc.isWindowActive();
            boolean attack = active && (clicked || keys.keyAttack.isDown());
            int role = sky.seat(mc.player);
            boolean operator = role==SkyRanger.GUNNER || role==SkyRanger.COMMANDER;
            if (!operator || !sky.radarOn()) contacts = List.of();
            if (open && active && operator) {
                mc.setScreen(new SkyRadarScreen(sky));
                active = attack = false;
            }
            int selection = 0;
            boolean console = mc.screen instanceof SkyRadarScreen;
            if (mc.screen instanceof SkyRadarScreen screen && operator) {
                screen.update(contacts);
                if (mc.isWindowActive()) {
                    radar = screen.power;
                    lock = screen.acquire;
                    selection = screen.request;
                    reload = screen.reload;
                    attack = screen.firing() && role==SkyRanger.GUNNER;
                }
                screen.consume();
            }
            boolean hatch = active && !useHeld && (used || keys.keyUse.isDown());
            useHeld = keys.keyUse.isDown();
            boolean action = attack && (role == SkyRanger.GUNNER || (role == SkyRanger.COMMANDER && !held));
            int throttle = active ? Boolean.compare(keys.keyUp.isDown(), keys.keyDown.isDown()) : 0;
            int steer = active ? Boolean.compare(keys.keyRight.isDown(), keys.keyLeft.isDown()) : 0;
            if (requested != 0 || role == SkyRanger.DRIVER || role == SkyRanger.GUNNER || action || hatch
                    || operator && (radar || lock)) {
                boolean input = (active || console) && mc.isWindowActive();
                new FlightControl.Crew(requested,throttle,steer,action,input && reload,hatch,
                        input && operator && radar,input && operator && lock,selection).send();
            }
            held = attack;
        } else {
            held = false;
            useHeld = true;
            contacts = List.of();
        }
        used = false;
        clicked = false;
        requested = 0;
    }

    @SubscribeEvent public static void crew(RenderPlayerEvent.Pre event) {
        if (event.getEntity().getVehicle() instanceof SkyRanger) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hand(RenderHandEvent event) {
        if (vehicle() != null) event.setCanceled(true);
    }

    @SubscribeEvent public static void camera(ViewportEvent.ComputeCameraAngles event) {
        var mc = Minecraft.getInstance();
        var sky = vehicle();
        var camera = event.getCamera();
        if (sky == null || camera.getEntity() != mc.player) return;
        float partial = (float)event.getPartialTick();
        if (camera.isDetached()) {
            Vec3 origin = sky.camera(0,partial);
            camera.setPosition(origin);
            double distance=Mth.lerp(partial,oldChase,chase);
            var look=new Vec3(camera.getLookVector());
            if (look.y<=0) {
                camera.setPosition(origin.subtract(look.scale(camera.getMaxZoom(distance))));
            } else {
                // Looking nearly straight up would put the chase camera under
                // the tracks. Swing behind the vehicle, preserving the aim.
                Vec3 back=Vec3.directionFromRotation(0,event.getYaw()).reverse();
                Vec3 offset=back.scale(distance).add(0,Math.min(2.1,look.y*7),0).normalize().scale(distance);
                camera.setPosition(chasePosition(sky,origin,offset));
            }
        } else {
            int role = sky.seat(mc.player);
            camera.setPosition(role==SkyRanger.GUNNER ? sky.gunnerEye(partial) : sky.camera(role,partial));
            if (role == SkyRanger.GUNNER) {
                event.setPitch(Mth.clamp(event.getPitch(),-SkyRanger.MAX_ELEVATION,-SkyRanger.MIN_ELEVATION));
                SkyOptics.stabilize(event,sky,tracked(sky,partial),partial);
            }
        }
    }

    private static Vec3 chasePosition(SkyRanger sky,Vec3 origin,Vec3 offset) {
        double length=offset.length(), allowed=length;
        for (int i=0;i<8;i++) {
            Vec3 start=origin.add((i&1)==0?-0.12:0.12,(i&2)==0?-0.12:0.12,(i&4)==0?-0.12:0.12);
            var hit=sky.level().clip(new ClipContext(start,start.add(offset),ClipContext.Block.VISUAL,
                    ClipContext.Fluid.NONE,sky));
            if (hit.getType()!=HitResult.Type.MISS) allowed=Math.min(allowed,start.distanceTo(hit.getLocation()));
        }
        return origin.add(offset.scale(allowed/length));
    }

    // Forge applies camera event angles to the render matrix without
    // updating Camera.rotation(). Project the overlays in the same frame.
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void sightFrame(ViewportEvent.ComputeCameraAngles event) {
        if (vehicle()==null) return;
        viewYaw = event.getYaw();
        view.rotationYXZ(-viewYaw*Mth.DEG_TO_RAD,event.getPitch()*Mth.DEG_TO_RAD,0);
    }

    @SubscribeEvent public static void projection(RenderLevelStageEvent event) {
        if (event.getStage()==RenderLevelStageEvent.Stage.AFTER_ENTITIES) SkyCases.render(event);
        if (vehicle() != null && event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            projection = event.getProjectionMatrix().m11();
        }
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        var sky = vehicle();
        if (mc.player == null || mc.screen != null || mc.options.hideGui) return;
        var g = event.getGuiGraphics();
        int cx = g.guiWidth()/2, cy = g.guiHeight()/2;
        if (sky == null) {
            if (!(mc.hitResult instanceof EntityHitResult target) || !(target.getEntity() instanceof SkyRanger v)) return;
            var hit = v.access(mc.player);
            if (hit == null) return;
            int seat = Math.max(hit.lid(),hit.seat());
            Component label;
            if (seat == 0) {
                label = Component.translatable(mc.player.getY() < v.getY()+2 ? "kvn.sky.climb" : "kvn.sky.board");
            } else {
                String key = hit.lid() != 0 ? (v.hatchTime(seat,1)>0 ? "close" : "open")
                        : v.occupied(seat) ? "taken" : "sit";
                label = Component.translatable("kvn.sky."+key,Component.translatable("kvn.sky.role."+seat));
            }
            int width = mc.font.width(label)/2+6;
            g.fill(cx-width,cy+15,cx+width,cy+31,0xd00d161b);
            g.drawCenteredString(mc.font,label,cx,cy+19,hit.seat()!=0 ? 0xff9ef3bb : 0xfff3f6ed);
            return;
        }
        int role = sky.seat(mc.player);
        if (role == 0) return;
        boolean scanning = (role == SkyRanger.GUNNER || role == SkyRanger.COMMANDER) && sky.radarOn();
        Vec3 target = scanning ? tracked(sky,event.getPartialTick()) : null;
        if (role == SkyRanger.GUNNER && target==null && mc.options.getCameraType().isFirstPerson()) {
            SkyOptics.manual(g,sky,event.getPartialTick(),projection);
        } else if (role == SkyRanger.GUNNER && target==null) {
            // The mouse requests a direction. Project the actual barrel so
            // the gunner can see when the traverse motor has caught up.
            var bore = view.transformInverse(sky.barrelDirection(event.getPartialTick()).toVector3f());
            float focal = cy*projection/Math.max(0.01f,bore.z);
            int bx = Mth.clamp(Math.round(cx-bore.x*focal),22,g.guiWidth()-22);
            int by = Mth.clamp(Math.round(cy-bore.y*focal),18,g.guiHeight()-44);
            if (bore.z <= 0) bx = bore.x < 0 ? g.guiWidth()-22 : 22;
            int color = sky.reload()==0 && sky.ammo()>0 && bore.z>0.999f ? 0xff9ef3bb : 0xffffbd56;
            g.fill(bx-19,by,bx-8,by+1,color);
            g.fill(bx+9,by,bx+20,by+1,color);
            g.fill(bx,by+9,bx+1,by+17,color);
            g.fill(bx,by-16,bx+1,by-7,color);
            g.fill(bx-1,by-1,bx+2,by+2,color);
        }
        Vec3 mark = sky.marker(event.getPartialTick());
        if (mark != null) marker(g,mark,5,0xffffbf47);
        if (scanning) {
            float partial = event.getPartialTick();
            Contact selected = SkyRadar.select(contacts,sky.level(),sky.camera(role,partial),mc.player.getViewVector(partial));
            SkyScope.draw(g,sky,contacts,selected,partial);
            if (target!=null) {
                SkyOptics.draw(g,sky,target,partial,projection,role==SkyRanger.GUNNER && mc.options.getCameraType().isFirstPerson());
            } else if (selected!=null) marker(g,selected.position(sky.level(),partial),8,0xffb2ff97);
        }
    }

    private static void marker(GuiGraphics g,Vec3 mark,int size,int color) {
        var mc = Minecraft.getInstance();
        int cx = g.guiWidth()/2, cy = g.guiHeight()/2;
        var camera = mc.gameRenderer.getMainCamera();
        Vec3 delta = mark.subtract(camera.getPosition());
        var local = view.transformInverse(delta.toVector3f());
        // Camera in 1.20.1 uses +Z forward and +X to the viewer's left.
        float scale = cy * projection / Math.max(0.01f,local.z);
        int x = Mth.clamp(Math.round(cx - local.x*scale),22,g.guiWidth()-22);
        int y = Mth.clamp(Math.round(cy - local.y*scale),14,g.guiHeight()-52);
        if (local.z <= 0) x = local.x >= 0 ? 22 : g.guiWidth()-22;
        g.renderOutline(x-size,y-size,size*2+1,size*2+1,color);
        g.drawCenteredString(mc.font,Component.translatable("kvn.sky.range",Math.round(delta.length())),x,y+size+3,color);
    }

}
