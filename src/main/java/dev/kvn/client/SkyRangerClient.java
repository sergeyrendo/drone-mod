package dev.kvn.client;

import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import dev.kvn.SkyRanger;
import dev.kvn.SkyRadar;
import net.minecraft.client.gui.GuiGraphics;
import dev.kvn.SkyRadar.Contact;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.lwjgl.glfw.GLFW;
import java.util.List;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class SkyRangerClient {
    static final KeyMapping RELOAD = new KeyMapping("key.kvn.sky.reload", GLFW.GLFW_KEY_R, "key.categories.kvn");
    static final KeyMapping MISSILE = new KeyMapping("key.kvn.pantsir.missile", GLFW.GLFW_KEY_J, "key.categories.kvn");
    static final KeyMapping RADAR = new KeyMapping("key.kvn.sky.radar", GLFW.GLFW_KEY_Z, "key.categories.kvn");
    static final KeyMapping LOCK = new KeyMapping("key.kvn.sky.lock", GLFW.GLFW_KEY_X, "key.categories.kvn");
    static {
        var crew = new IKeyConflictContext() {
            public boolean isActive() { return vehicle() != null && Minecraft.getInstance().screen == null; }
            public boolean conflicts(IKeyConflictContext other) { return this == other; }
        };
        RADAR.setKeyConflictContext(crew);
        LOCK.setKeyConflictContext(crew);
    }
    static final KeyMapping CONSOLE = new KeyMapping("key.kvn.sky.console", GLFW.GLFW_KEY_C, "key.categories.kvn");
    static final KeyMapping CABIN = new KeyMapping("key.kvn.sky.cabin", GLFW.GLFW_KEY_I, "key.categories.kvn");
    static final KeyMapping BELT = new KeyMapping("key.kvn.sky.belt", GLFW.GLFW_KEY_B, "key.categories.kvn");
    private static boolean interior=true;
    private static int viewedSeat, scoped;
    private static float seatHeading;
    private static List<Contact> contacts = List.of();

    public static void sweep(SkyRadar.Sweep report) {
        var sky = vehicle();
        if (sky != null && sky.getId()==report.vehicle()) contacts = report.contacts();
    }

    private static boolean used, useHeld = true;
    private static boolean clicked, held;
    private static SkyRanger brakeRequest;
    private static int requested;
    private static float projection = 1.4f;
    private static float chase=9, oldChase=9, desiredChase=9;
    static final org.joml.Quaternionf view = new org.joml.Quaternionf();
    static float viewYaw;

    private static SkyRanger vehicle() {
        var player = Minecraft.getInstance().player;
        return player != null && player.getVehicle() instanceof SkyRanger sky ? sky : null;
    }

    static boolean inside(SkyRanger sky) {
        var mc=Minecraft.getInstance();
        return interior && mc.options.getCameraType().isFirstPerson() && mc.getCameraEntity()==mc.player
                && mc.player!=null && mc.player.getVehicle()==sky;
    }

    private static void updateView(Minecraft mc,SkyRanger sky) {
        boolean change=false;
        while (CABIN.consumeClick()) change=true;
        if (sky==null) {
            interior=true;
            viewedSeat=0;
            return;
        }
        if (change && mc.screen==null && mc.options.getCameraType().isFirstPerson()) interior=!interior;
        int role=sky.seat(mc.player);
        int next=inside(sky) ? role : 0;
        if (viewedSeat==next) return;
        // Seat-relative free look. Returning to the sight starts on the
        // actual bore line, even after looking behind the seat.
        if (next!=0) {
            seatHeading=sky.seatHeading(role,1);
            mc.player.setYRot(seatHeading);
            mc.player.setXRot(role==SkyRanger.DRIVER?34:24);
            var hint=Component.translatable("kvn.sky.view",CABIN.getTranslatedKeyMessage(),BELT.getTranslatedKeyMessage());
            if (role==SkyRanger.DRIVER) {
                var key=Component.translatable("key.keyboard.space");
                hint.append("    ").append(Component.translatable("kvn.sky.parking",key));
            }
            mc.gui.setOverlayMessage(hint,false);
        } else if (role==SkyRanger.GUNNER) {
            var dir=sky.barrelDirection(1);
            mc.player.setYRot((float)Math.toDegrees(Math.atan2(-dir.x,dir.z)));
            mc.player.setXRot((float)-Math.toDegrees(Math.asin(Mth.clamp(dir.y,-1,1))));
        } else {
            mc.player.setYRot(sky.heading(1));
            mc.player.setXRot(0);
        }
        mc.player.yRotO=mc.player.getYRot();
        mc.player.xRotO=mc.player.getXRot();
        viewedSeat=next;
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

    @SubscribeEvent public static void overlay(RenderGuiLayerEvent.Pre event) {
        if (Minecraft.getInstance().screen instanceof SkyRadarScreen) {
            event.setCanceled(true);
            return;
        }
        if (!SkyOptics.active() && !(vehicle()!=null && inside(vehicle()))) return;
        var id = event.getName();
        if (id.equals(VanillaGuiLayers.CROSSHAIR) || id.equals(VanillaGuiLayers.HOTBAR)) event.setCanceled(true);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void seat(InputEvent.Key event) {
        var mc = Minecraft.getInstance();
        var sky=vehicle();
        if (sky==null || mc.screen!=null || event.getAction()==GLFW.GLFW_RELEASE) return;
        // B is also the default waypoint shortcut. Give it to the seat belt
        // only in a crew seat and leave all key bindings intact on foot.
        if (BELT.matches(event.getKey(),event.getScanCode())) {
            for (var key:mc.options.keyMappings) {
                if (key==BELT || !key.matches(event.getKey(),event.getScanCode())) continue;
                if (!key.getName().toLowerCase(java.util.Locale.ROOT).contains("xaero")) continue;
                key.setDown(false);
                while (key.consumeClick()) {}
            }
        }
        if (event.getAction()!=GLFW.GLFW_PRESS) return;
        // A press is a single edge. Never consume the global jump binding.
        if (event.getKey()==GLFW.GLFW_KEY_SPACE
                && sky.seat(mc.player)==SkyRanger.DRIVER) brakeRequest=sky;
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

    @SubscribeEvent public static void joined(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() && event.getEntity() instanceof SkyRanger sky) SkyEngine.watch(sky);
    }

    @SubscribeEvent public static void unload(net.neoforged.neoforge.event.level.LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            SkyEngine.clear();
            SkyAudio.clear();
            SkyParticles.clear();
            SkyCases.clear();
            SkyRadarScreen.range=SkyRadar.RANGE;
            scoped=0;
            chase=oldChase=desiredChase=9;
            contacts = List.of();
        }
    }

    @SubscribeEvent public static void wheel(InputEvent.MouseScrollingEvent event) {
        var mc=Minecraft.getInstance();
        var sky=vehicle();
        if (sky==null || mc.screen!=null || mc.getCameraEntity()!=mc.player) return;
        float steps=(float)event.getScrollDeltaY();
        if (!mc.options.getCameraType().isFirstPerson()) {
            desiredChase=Mth.clamp(desiredChase-steps*1.5f,5,27);
        } else if (!inside(sky) && sky.seat(mc.player)==SkyRanger.GUNNER && sky.lockId()<=0) {
            SkyOptics.adjust(steps);
        } else return;
        event.setCanceled(true);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var sky = vehicle();
        if (!mc.isPaused()) {
            oldChase=chase;
            chase=Mth.lerp(0.36f,chase,desiredChase);
            if (Math.abs(chase-desiredChase)<0.01f) chase=desiredChase;
            updateView(mc,sky);
            SkyOptics.tick(sky);
            SkyEngine.tick(mc);
            SkyAudio.tick(mc);
            SkyCases.tick(mc);
        }
        boolean reload = false, radar = false, lock = false;
        boolean missile = false;
        while (MISSILE.consumeClick()) missile = true;
        boolean parking=sky!=null && brakeRequest==sky;
        brakeRequest=null;
        while (RELOAD.consumeClick()) reload = true;
        while (RADAR.consumeClick()) radar = true;
        while (LOCK.consumeClick()) lock = true;
        boolean belt=false;
        while (BELT.consumeClick()) belt=true;
        boolean open = false;
        while (CONSOLE.consumeClick()) open = true;
        if (sky != null && scoped != sky.getId()) {
            // The Pantsir and SkyRanger have different radar ranges.
            scoped = sky.getId();
            SkyRadarScreen.range = sky.radarRange();
        }
        if (sky != null && !mc.isPaused()) {
            var keys = mc.options;
            boolean active = mc.screen == null && mc.isWindowActive();
            boolean attack = active && (clicked || keys.keyAttack.isDown());
            int role = sky.seat(mc.player);
            boolean operator = role==SkyRanger.GUNNER || role==SkyRanger.COMMANDER;
            if (!operator || !sky.radarOn()) contacts = List.of();
            if (operator && active && (open || lock) && inside(sky)) {
                interior=false;
                updateView(mc,sky);
            }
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
                    missile = screen.missile;
                    attack = screen.firing() && role==SkyRanger.GUNNER;
                }
                screen.consume();
            }
            boolean hatch = active && !useHeld && (used || keys.keyUse.isDown());
            useHeld = keys.keyUse.isDown();
            boolean action = attack && (!inside(sky) || console) && (role == SkyRanger.GUNNER || (role == SkyRanger.COMMANDER && !held));
            int throttle = active ? Boolean.compare(keys.keyUp.isDown(), keys.keyDown.isDown()) : 0;
            int steer = active ? Boolean.compare(keys.keyRight.isDown(), keys.keyLeft.isDown()) : 0;
            if (requested != 0 || role == SkyRanger.DRIVER || role == SkyRanger.GUNNER || action || hatch
                    || belt || operator && (radar || lock)) {
                boolean input = (active || console) && mc.isWindowActive();
                new FlightControl.Crew(requested,throttle,steer,action,input && reload,hatch,
                        input && operator && radar,input && operator && lock,selection,inside(sky),active && belt,
                        input && missile && role==SkyRanger.GUNNER && (!inside(sky) || console),
                        active && parking && role==SkyRanger.DRIVER).send();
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

    @SubscribeEvent public static void seatbelt(net.neoforged.neoforge.client.event.MovementInputUpdateEvent event) {
        var player=event.getEntity();
        if (player.getVehicle() instanceof SkyRanger v && v.seat(player)==SkyRanger.DRIVER)
            event.getInput().jumping=false;
        if (player.getVehicle() instanceof SkyRanger sky && sky.belted(sky.seat(player))
                && event.getInput().shiftKeyDown) {
            event.getInput().shiftKeyDown=false;
            Minecraft.getInstance().gui.setOverlayMessage(
                    Component.translatable("kvn.sky.unbuckle",BELT.getTranslatedKeyMessage()),false);
        }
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
        if (camera.isDetached()) {
            if (sky.seat(mc.player)==SkyRanger.GUNNER) shake(event,sky,0.6f);
            return;
        }
        float partial = (float)event.getPartialTick();
        if (inside(sky)) {
            if (sky.seat(mc.player)!=SkyRanger.DRIVER)
                event.setYaw(event.getYaw()+sky.seatHeading(sky.seat(mc.player),partial)-seatHeading);
            if (sky.seat(mc.player)==SkyRanger.GUNNER) shake(event,sky,0.7f);
            return;
        }
        if (sky.seat(mc.player) != SkyRanger.GUNNER) return;
        event.setPitch(Mth.clamp(event.getPitch(), -SkyRanger.MAX_ELEVATION, -SkyRanger.MIN_ELEVATION));
        SkyOptics.stabilize(event, sky, tracked(sky, partial), partial);
        shake(event,sky,1/SkyOptics.zoom(partial));
    }

    private static void shake(ViewportEvent.ComputeCameraAngles event,SkyRanger sky,float scale) {
        float age=sky.shotAge((float)event.getPartialTick());
        if (age<0 || age>=2) return;
        // Camera only. Do not feed recoil back into the player's aim or the lock.
        float envelope=scale*(1-age*0.5f)*(1-age*0.5f);
        float side=(sky.ammo()&1)==0 ? 1 : -1;
        event.setPitch(event.getPitch()-0.82f*envelope*Mth.sin(4.8f*age));
        event.setYaw(event.getYaw()+side*0.27f*envelope*Mth.sin(6.3f*age));
        event.setRoll(event.getRoll()+side*0.34f*envelope*Mth.sin(5.5f*age));
    }

    public static void positionCamera(Camera camera, float partial) {
        var mc = Minecraft.getInstance();
        var sky = vehicle();
        if (sky == null || camera != mc.gameRenderer.getMainCamera() || camera.getEntity() != mc.player) return;
        viewYaw = camera.getYRot();
        // HUD projection uses positive Z for forward, the render camera uses negative Z.
        view.set(camera.rotation()).rotateY(Mth.PI);
        if (camera.isDetached()) {
            Vec3 origin = sky.camera(0,partial);
            camera.setPosition(origin);
            float distance=Mth.lerp(partial,oldChase,chase);
            var look=new Vec3(camera.getLookVector());
            if (look.y<=0) {
                camera.setPosition(origin.subtract(look.scale(camera.getMaxZoom(distance))));
            } else {
                // Looking nearly straight up would put the chase camera under
                // the tracks. Swing behind the vehicle, preserving the aim.
                Vec3 back=Vec3.directionFromRotation(0,camera.getYRot()).reverse();
                Vec3 offset=back.scale(distance).add(0,Math.min(2.1,look.y*7),0).normalize().scale(distance);
                camera.setPosition(chasePosition(sky,origin,offset));
            }
        } else {
            int role = sky.seat(mc.player);
            camera.setPosition(inside(sky) ? sky.seatEye(role,partial)
                    : role==SkyRanger.GUNNER ? sky.gunnerEye(partial) : sky.camera(role,partial));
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
            if (!Display.receiver(mc).isEmpty()) return;
            var hit = v.access(mc.player);
            if (hit == null || (hit.lid() == 0 && hit.seat() == 0)) return;
            Component label;
            if (hit.lid() != 0) {
                label = Component.translatable(v.hatchTime(hit.lid(),1)>0 ? "kvn.sky.close" : "kvn.sky.open");
            } else {
                label = Component.translatable(v.occupied(hit.seat()) ? "kvn.sky.taken" : "kvn.sky.sit",
                        Component.translatable("kvn.sky.role."+hit.seat()));
            }
            g.drawString(mc.font,label,cx-mc.font.width(label)/2,cy+19,
                    hit.seat()!=0 ? 0xff9ef3bb : 0xffffffff,false);
            return;
        }
        int role = sky.seat(mc.player);
        if (role==SkyRanger.DRIVER) SkyDashboard.hud(g,sky);
        if (inside(sky) && sky instanceof dev.kvn.Pantsir truck) {
            int door=truck.lookedAtDoor(mc.player);
            if (door!=0) {
                var label=Component.translatable(truck.doorAngle(door,1)!=0 ? "kvn.sky.close" : "kvn.sky.open");
                g.fill(cx-1,cy-1,cx+1,cy+1,0xffffffff);
                g.drawString(mc.font,label,cx-mc.font.width(label)/2,cy+19,0xffffffff,false);
            }
        }
        if (role == 0 || inside(sky)) return;
        if (role==SkyRanger.GUNNER && sky instanceof dev.kvn.Pantsir truck) {
            var text=Component.translatable("kvn.pantsir.tubes",MISSILE.getTranslatedKeyMessage(),truck.missiles());
            g.drawString(mc.font,text,cx-mc.font.width(text)/2,g.guiHeight()-49,
                    truck.launchReady() ? 0xff9ef3bb : 0xffffb457);
        }
        boolean scanning = (role == SkyRanger.GUNNER || role == SkyRanger.COMMANDER) && sky.radarOn();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 target = scanning ? tracked(sky,partial) : null;
        if (role == SkyRanger.GUNNER && target==null && mc.options.getCameraType().isFirstPerson()) {
            SkyOptics.manual(g,sky,partial,projection);
        } else if (role == SkyRanger.GUNNER && target==null) {
            // The mouse requests a direction. Project the actual barrel so
            // the gunner can see when the traverse motor has caught up.
            var axis=sky instanceof dev.kvn.Pantsir
                    ? SkyOptics.gunPoint(sky,partial).subtract(mc.gameRenderer.getMainCamera().getPosition()).normalize()
                    : sky.barrelDirection(partial);
            var bore = view.transformInverse(axis.toVector3f());
            float focal = cy*projection/Math.max(0.01f,bore.z);
            int bx = Mth.clamp(Math.round(cx-bore.x*focal),22,g.guiWidth()-22);
            int by = Mth.clamp(Math.round(cy-bore.y*focal),18,g.guiHeight()-44);
            if (bore.z <= 0) bx = bore.x < 0 ? g.guiWidth()-22 : 22;
            int color = sky.canFire() && bore.z>0.999f ? 0xff9ef3bb : 0xffffbd56;
            g.fill(bx-19,by,bx-8,by+1,color);
            g.fill(bx+9,by,bx+20,by+1,color);
            g.fill(bx,by+9,bx+1,by+17,color);
            g.fill(bx,by-16,bx+1,by-7,color);
            g.fill(bx-1,by-1,bx+2,by+2,color);
        }
        Vec3 mark = sky.marker(partial);
        if (mark != null) marker(g,mark,5,0xffffbf47);
        if (scanning) {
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
        // positionCamera converts the render orientation to HUD axes (+Z forward, +X left).
        float scale = cy * projection / Math.max(0.01f,local.z);
        int x = Mth.clamp(Math.round(cx - local.x*scale),22,g.guiWidth()-22);
        int y = Mth.clamp(Math.round(cy - local.y*scale),14,g.guiHeight()-52);
        if (local.z <= 0) x = local.x >= 0 ? 22 : g.guiWidth()-22;
        g.renderOutline(x-size,y-size,size*2+1,size*2+1,color);
        g.drawCenteredString(mc.font,Component.translatable("kvn.sky.range",Math.round(delta.length())),x,y+size+3,color);
    }

}
