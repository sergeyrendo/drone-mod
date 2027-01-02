package dev.kvn.client;

import dev.kvn.FlightControl;
import dev.kvn.Hornet;
import dev.kvn.WingVariant;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.InputEvent;

/** Drive the virtual mouse through the displayed lens, without sending a lock packet directly. */
public final class LaptopCheck {
    public static volatile Vec3 marked;
    private static double initialOffset;

    // Read only on the render thread, after the explosion and landing.
    public static Vec3 checkJetFragment(Minecraft mc) {
        var manager = mc.getModelManager();
        var variant = WingVariant.GERAN_4;
        var engine = HornetSkin.original(manager.getModel(HornetModels.model(variant,"engine")));
        var shell = HornetSkin.original(manager.getModel(HornetModels.model(variant,"shell")));
        var whole = HornetSkin.original(manager.getModel(HornetModels.model(variant,"airframe")));
        if (engine.isEmpty() || shell.size()+engine.size()!=whole.size()) throw new AssertionError("Bad engine split");
        for (var face:engine) for (var corner:face.points()) {
            if (Math.abs(corner.pos().x)>.22) throw new AssertionError("Wing on jet fragment");
        }
        try {
            var all=HornetDebris.class.getDeclaredField("pieces");
            all.setAccessible(true);
            for (var part:(Iterable<?>)all.get(null)) {
                var faces=part.getClass().getDeclaredField("faces");
                faces.setAccessible(true);
                var list=(java.util.List<?>)faces.get(part);
                if (list.isEmpty() || list.getFirst()!=engine.getFirst()) continue;
                if (!list.equals(engine)) throw new AssertionError("Extra debris attached to jet");
                var pos=part.getClass().getDeclaredField("pos");
                pos.setAccessible(true);
                System.out.println("JET FRAGMENT standalone, faces="+list.size());
                return (Vec3)pos.get(part);
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
        throw new AssertionError("No detached jet in scene");
    }

    public static void checkPanels(Minecraft mc) {
        for (var variant : WingVariant.values()) {
            var hinge = variant.aileron();
            if (hinge == null) continue;
            var model = mc.getModelManager().getModel(HornetModels.model(variant, "airframe"));
            var p = HornetSkin.splitPanels(model, HornetSkin.original(model), variant);
            var original=HornetSkin.original(model);
            if (original.stream().anyMatch(f -> Math.abs(f.normal().lengthSqr()-1)>.00001))
                throw new AssertionError("Degenerate surface normal "+variant);
            if (variant.geran()) {
                for (String state : java.util.List.of("airframe", "mounted")) {
                    var baked=mc.getModelManager().getModel(HornetModels.model(variant, state));
                    var parts=state.equals("airframe") ? p : HornetSkin.splitPanels(baked,HornetSkin.original(baked),variant);
                    long n=parts.optics().stream().flatMap(f->f.points().stream()).map(v->v.pos()).distinct().count();
                    if (n!=300) throw new AssertionError("Camera sphere and glass "+variant+" "+state+" "+n);
                    System.out.println("GERAN_OPTICS_OK "+variant+" "+state+" "+n);
                }
                var hit=new Vec3(1.12,.08,-.94);
                var hole=HornetSkin.aperture(original,hit,.10,934);
                var cut=HornetSkin.cut(original,hit,.10,934,new HornetSection(model.getParticleIcon()));
                if (cut.size()<original.size()/2 || cut.stream().noneMatch(f->f.tint()==29) ||
                        Math.abs(hole.across().dot(hole.up()))>.00001 || hole.axis().lengthSqr()<.99)
                    throw new AssertionError("Aperture erased the airframe or left no rim "+variant);
                var charred=Scorch.apply(cut,new org.joml.Vector3f(4.5f,.5f,5.25f),8,true);
                var shades=charred.stream().flatMap(f->f.points().stream()).mapToInt(v->v.rgb()>>16).summaryStatistics();
                if (shades.getMin()>70 || shades.getMax()<226) throw new AssertionError("No partial scorching "+variant);
            }
            for (var side : java.util.List.of(p.positive(), p.negative())) {
                if (side.isEmpty()) throw new AssertionError("Missing panels " + variant);
                double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
                for (var face : side) for (var vertex : face.points()) {
                    lo = Math.min(lo, vertex.pos().z);
                    hi = Math.max(hi, vertex.pos().z);
                }
                if (Math.abs(lo-hinge.back()) > .003 || Math.abs(hi-hinge.z()) > .001)
                    throw new AssertionError("Wrong panel bounds " + variant + " " + lo + " " + hi);
            }
            System.out.println("AILERONS " + variant + " faces=" + p.positive().size() + "/" + p.negative().size());
        }
    }

    public static void fpv(Minecraft mc, String capture) {
        var wing = (Hornet)FlightControl.find(mc.level, mc.player.getMainHandItem());
        var controls = DroneInput.wingControls(wing);
        boolean inspect = capture.startsWith("inspect-");
        if (controls == null || controls.freeLook() != inspect || controls.manualFpv() == inspect ||
                DroneInput.perspective() != 0 || !wing.variant().fpvWing())
            throw new AssertionError("Unexpected camera state in " + capture);
        if (capture.equals("fpv-darts_white.png")) checkPanels(mc);
        System.out.println("FPV PANEL " + capture + " " + wing.aileronAngle(1));
        if (!inspect && (wing.variant().propellers() == 2 || wing.variant() == WingVariant.MOLNIYA_1_LITE)) {
            // Check the real captured eye against the swept model lens. The capture
            // can be up to a frame behind when the server advances in between.
            Vec3 eye = Display.fireEye(mc);
            double best = Double.POSITIVE_INFINITY;
            for (int i=0; i<=20; i++) {
                float t = i / 20f;
                var pose = wing.modelPose(t);
                var lens = wing.getPosition(t).add(0,wing.variant().pivot(),0).add(pose.offset())
                        .add(new Vec3(pose.rotation().transform(wing.variant().lens().toVector3f())));
                best = Math.min(best, eye.distanceTo(lens));
            }
            if (best > .22) throw new AssertionError("FPV camera offset " + best + " " + capture);
        }
    }

    public static void checkGeranLook(Minecraft mc, boolean locked) {
        var wing=(Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        var input=DroneInput.wingControls(wing);
        if (locked) {
            var mark=input.marked();
            var p=mark==null ? null : HornetHud.project(mark.point());
            if (p==null || Math.hypot(p.x-HornetHud.W/2,p.y-HornetHud.H/2)>52)
                throw new AssertionError("Geran camera not tracking "+p);
            System.out.println("GERAN_TRACK_OK "+p);
        } else {
            var forward=new Vec3(wing.orientation(1).transformPositiveZ(new org.joml.Vector3f()));
            double angle=Math.toDegrees(Math.acos(Math.clamp(HornetHud.cursorRay().dot(forward),-1,1)));
            if (!input.freeLook() || DroneInput.cursorX()!=0 || DroneInput.cursorY()!=0
                    || input.elevator()!=0 || input.bank()!=0 || angle<1 || angle>12)
                throw new AssertionError("Geran free look "+wing.variant()+" "+angle);
            var axis=wing.modelPose(1).rotation().mul(WingControls.lensPose(wing,1));
            if (new Vec3(axis.transformPositiveZ(new org.joml.Vector3f())).distanceTo(HornetHud.cursorRay())>.001)
                throw new AssertionError("Camera mesh does not follow pan "+wing.variant());
            System.out.println("GERAN_PAN_OK "+wing.variant()+" "+angle);
        }
    }

    // A real short click has no tick or HUD draw between the two mouse events.
    public static void tapGeran(Minecraft mc) {
        var wing=(Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        var input=DroneInput.wingControls(wing);
        var old=input.marked();
        if (old==null || input.mode()!=WingControls.Mode.ATTACK)
            throw new AssertionError("Lost previous selection before tap");
        var next=HornetHud.aimAt(wing,HornetHud.pointerX(),HornetHud.pointerY());
        if (next==null || next.point().distanceTo(old.point())<1)
            throw new AssertionError("Missing second test point "+next+" old "+old);
        for (int action : new int[]{org.lwjgl.glfw.GLFW.GLFW_PRESS,org.lwjgl.glfw.GLFW.GLFW_RELEASE}) {
            var event=new InputEvent.MouseButton.Pre(mc.options.keyAttack.getKey().getValue(),action,0);
            DroneInput.selectionMouse(event);
            if (!event.isCanceled()) throw new AssertionError("Unconsumed mouse edge "+action);
        }
        if (input.dragging() || !next.equals(input.marked()) || input.mode()!=WingControls.Mode.ATTACK)
            throw new AssertionError("Failed to replace selection "+input.marked()+" expected "+next);
        marked=next.point();
        System.out.println("GERAN_TAP_OK "+old.point()+" -> "+marked);
    }

    private static void moveTo(Minecraft mc,Vec3 position) {
        var pixel=HornetHud.project(position);
        if (pixel==null) throw new AssertionError("Test point behind the lens");
        float dx = 2f*pixel.x/HornetHud.W-1-DroneInput.cursorX();
        float dy = 2f*pixel.y/HornetHud.H-1-DroneInput.cursorY();
        mc.player.setYRot(mc.player.getYRot()+dx*58);
        mc.player.setXRot(mc.player.getXRot()+dy*35);
    }

    public static void pointer(Minecraft mc) {
        var wing=(Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        if (!DroneInput.wingControls(wing).freeLook() || DroneInput.cursorX()<.28f)
            throw new AssertionError("X pointer stayed at centre");
        System.out.println("LAPTOP pointer "+wing.variant()+" "+DroneInput.cursorX());
    }

    public static void down(Minecraft mc,float degrees) {
        var wing=(Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        DroneInput.wingControls(wing).move(0,degrees,1);
    }

    public static void ground(Minecraft mc,float pitch) {
        var wing=(Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        moveTo(mc,wing.lens(1).add(Vec3.directionFromRotation(pitch,-4).scale(100)));
    }

    public static void hover(Minecraft mc, int targetId) {
        var vehicle = (SkyRanger)mc.level.getEntity(targetId);
        if (vehicle==null) throw new AssertionError("No vehicle "+targetId+" in client world");
        var wing = (Hornet) FlightControl.find(mc.level,mc.player.getMainHandItem());
        if (!DroneInput.wingControls(wing).freeLook()) throw new AssertionError("X did not enter free look");
        var p=HornetHud.project(Hornet.targetCenter(vehicle));
        initialOffset=p.distance(HornetHud.W/2,HornetHud.H/2);
        moveTo(mc,Hornet.targetCenter(vehicle).subtract(wing.getDeltaMovement().scale(2)));
    }

    public static void cancelled(Minecraft mc) {
        var wing = (Hornet) FlightControl.find(mc.level,mc.player.getMainHandItem());
        var controls = DroneInput.wingControls(wing);
        if (controls.mode()!=WingControls.Mode.LOCKED || !marked.equals(controls.marked().point())
                || wing.waypoint()!=null || wing.getDeltaMovement().length()<.1)
            throw new AssertionError("Second Z must keep the camera and release the course");
        System.out.println("LAPTOP "+wing.variant()+" second Z retained "+marked);
    }

    public static void distant(Minecraft mc,boolean voxy) {
        var wing = (Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        var mark = DroneInput.markedPoint(wing);
        System.out.println("FAR_MARK voxy="+VoxyView.active()+" aim="+mark+" lens="+wing.lens(1));
        if (VoxyView.active()!=voxy || VoxyView.loaded(mc.level,32,448) || mark==null || mark.origin()==null
                || mark.directionOnly()==voxy || voxy && Math.abs(mark.point().z-448)>8)
            throw new AssertionError("Incorrect distant click "+mark);
        Vec3 along = mark.point().subtract(mark.origin());
        marked = mark.origin().add(along.scale((448-mark.origin().z)/along.z));
        System.out.println("FAR_MARK expected "+marked);
    }

    public static void aimGeran(Minecraft mc,Vec3 point) {
        var wing=(Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        var input=DroneInput.wingControls(wing);
        if (!input.dragging()) throw new AssertionError("No box in manual flight");
        // The box starts at the reticle, so its far corner is twice as far out as its centre.
        var pixel=HornetHud.project(point);
        if (pixel==null) throw new AssertionError("Test point behind the lens");
        float dx=2*(2f*pixel.x/HornetHud.W-1)-DroneInput.cursorX();
        float dy=2*(2f*pixel.y/HornetHud.H-1)-DroneInput.cursorY();
        mc.player.setYRot(mc.player.getYRot()+dx*58);
        mc.player.setXRot(mc.player.getXRot()+dy*35);
    }

    public static void mouse(Minecraft mc,int action) {
        var event=new InputEvent.MouseButton.Pre(mc.options.keyAttack.getKey().getValue(),action,0);
        DroneInput.selectionMouse(event);
        if (!event.isCanceled()) throw new AssertionError("Unconsumed mouse edge "+action);
    }

    public static void farBox(Minecraft mc) {
        var wing=(Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        var input=DroneInput.wingControls(wing);
        var mark=input.marked();
        boolean loaded=VoxyView.loaded(mc.level,36,448);
        System.out.println("GERAN_FAR loaded="+loaded+" voxy="+VoxyView.active()+" "+mark+" box="+input.boxWidth()+"x"+input.boxHeight());
        if (!VoxyView.active() || input.mode()!=WingControls.Mode.ATTACK || mark==null || mark.directionOnly()
                || mark.point().distanceTo(wing.lens(1))<300 || Math.abs(mark.point().z-448)>(loaded ? .01 : 8))
            throw new AssertionError("Distant selection failed "+input.mode()+" "+mark);
    }

    private static boolean initialWall;

    public static void wall(Minecraft mc,String shot) {
        var wing = (Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        if (VoxyView.loaded(mc.level,58,448) || !VoxyView.active())
            throw new AssertionError("Wall must be in Voxy only");
        var aim = HornetHud.aim(wing);
        boolean wall = aim!=null && !aim.directionOnly() && Math.abs(aim.point().z-448)<4;
        System.out.println("VOXY_WALL "+shot+" "+aim);
        if (shot.contains("before")) initialWall = wall;
        else if (wall || !initialWall) throw new AssertionError("Wrong Voxy wall depth: "+aim);
    }

    // The pointer takes the mouse travel up to the edge, and only the rest turns the lens.
    public static void lookLeft(Minecraft mc,float degrees) {
        float edge=(-.97f-DroneInput.cursorX())*58;
        mc.player.setYRot(mc.player.getYRot()+edge-2*degrees);
    }

    // At the edge the pointer can already be behind the wing, where a click is rejected.
    public static void centre(Minecraft mc) {
        var wing=(Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        report("edge",wing);
        mc.player.setYRot(mc.player.getYRot()-DroneInput.cursorX()*58);
    }

    public static void sideClick(Minecraft mc) {
        var wing=(Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        var controls=DroneInput.wingControls(wing);
        report("centre",wing);
        if (!controls.freeLook() || !wing.inObservationArc(HornetHud.cursorRay()))
            throw new AssertionError("Side view is outside the sector");
        DroneInput.useRadio(new InputEvent.InteractionKeyMappingTriggered(
                0, mc.options.keyAttack, InteractionHand.MAIN_HAND));
        if (controls.mode()!=WingControls.Mode.LOCKED || controls.marked()==null)
            throw new AssertionError("Side click left no mark "+controls.mode());
    }

    private static void report(String place,Hornet wing) {
        var forward=wing.orientation(1).transformPositiveZ(new org.joml.Vector3f());
        var ray=HornetHud.cursorRay();
        double angle=Math.toDegrees(Math.IEEEremainder(Math.atan2(ray.x,ray.z)-Math.atan2(forward.x,forward.z),2*Math.PI));
        System.out.println("LAPTOP side view "+place+" cursor="+DroneInput.cursorX()+" bearing="+angle
                +" inside="+wing.inObservationArc(ray));
    }

    public static void edgeClick(Minecraft mc, Hornet wing, boolean forward) {
        var controls = DroneInput.wingControls(wing);
        var before = controls.marked();
        var ray = HornetHud.cursorRay();
        if (before == null || controls.mode()!=WingControls.Mode.LOCKED || wing.inObservationArc(ray)!=forward)
            throw new AssertionError("Unexpected camera at side click "+controls.mode()+" "+ray);
        DroneInput.useRadio(new InputEvent.InteractionKeyMappingTriggered(
                0, mc.options.keyAttack, InteractionHand.MAIN_HAND));
        if (controls.mode()!=WingControls.Mode.LOCKED || (controls.marked()!=before)!=forward)
            throw new AssertionError("Incorrect lock after side click "+ray);
        System.out.println("LAPTOP edge click forward="+forward+" ray="+ray);
    }

    public static void inspect(Minecraft mc, int targetId) {
        var wing = (Hornet) FlightControl.find(mc.level,mc.player.getMainHandItem());
        if (!wing.hasObservationCamera()) {
            if (DroneInput.wingControls(wing)!=null || wing.waypoint()==null || wing.lockedTarget()!=null)
                throw new AssertionError("Hornet did not take a direct click");
            marked = wing.waypoint();
            System.out.println("LAPTOP original Hornet LMB "+marked);
            return;
        }
        var aim = DroneInput.markedPoint(wing);
        if (DroneInput.thermal() != (targetId<0)) throw new AssertionError("R thermal toggle failed");
        if (aim == null || aim.target()!=targetId || !DroneInput.wingControls(wing).observing())
            throw new AssertionError("Expected search mark "+targetId+" on "+wing.variant()+", got "+aim+
                    " mode="+DroneInput.wingControls(wing).mode()+" lens="+wing.lens(1));
        marked = aim.point();
        var p = HornetHud.project(aim.focus(wing,1));
        // A free click can be at the edge. Three ticks later the camera
        // should be closing the gap, still limited to 120 degrees per second.
        double limit=targetId<0 ? 95 : Math.max(95,initialOffset*.9);
        if (p == null || p.distance(HornetHud.W/2,HornetHud.H/2)>limit)
            throw new AssertionError("Selected position drifted on "+wing.variant()+" "+p);
        System.out.println("LAPTOP "+wing.variant()+" tracking "+aim+" at "+p);
    }
}
