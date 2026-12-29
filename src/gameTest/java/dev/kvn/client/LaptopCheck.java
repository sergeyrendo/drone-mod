package dev.kvn.client;

import dev.kvn.FlightControl;
import dev.kvn.Hornet;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.InputEvent;

/** Drive the virtual mouse through the displayed lens, without sending a lock packet directly. */
public final class LaptopCheck {
    public static volatile Vec3 marked;

    private static float lastYaw, lastPitch;

    public static void ground(Minecraft mc,float pitch) {
        var ray = HornetHud.cursorRay();
        float previous = (float)Math.toDegrees(-Math.atan2(ray.y,ray.horizontalDistance()));
        mc.player.setYRot(mc.player.getYRot()-8);
        mc.player.setXRot(mc.player.getXRot()+pitch-previous);
    }

    public static void hover(Minecraft mc, int targetId, boolean first) {
        var vehicle = (SkyRanger)mc.level.getEntity(targetId);
        if (vehicle==null) throw new AssertionError("No vehicle "+targetId+" in client world");
        var wing = (Hornet) FlightControl.find(mc.level,mc.player.getMainHandItem());
        if (!DroneInput.wingControls(wing).freeLook() || DroneInput.cursorX()!=0 || DroneInput.cursorY()!=0)
            throw new AssertionError("X did not enter centred free look");
        // Keep moving the mouse as the vehicle crosses the view during the pan.
        var d = Hornet.targetCenter(vehicle).subtract(wing.lens(1)).subtract(wing.getDeltaMovement().scale(2));
        var forward = wing.orientation(1).transformPositiveZ(new org.joml.Vector3f());
        float dx = (float)Math.toDegrees(Math.atan2(forward.x,forward.z)-Math.atan2(d.x,d.z));
        float dy = (float)Math.toDegrees(-Math.atan2(d.y,d.horizontalDistance()));
        if (first) {
            var ray = HornetHud.cursorRay();
            lastYaw = (float)Math.toDegrees(Math.atan2(forward.x,forward.z)-Math.atan2(ray.x,ray.z));
            lastPitch = (float)Math.toDegrees(-Math.atan2(ray.y,ray.horizontalDistance()));
        }
        mc.player.setYRot(mc.player.getYRot() + 2*net.minecraft.util.Mth.wrapDegrees(dx - lastYaw));
        mc.player.setXRot(mc.player.getXRot() + dy - lastPitch);
        lastYaw=dx;
        lastPitch=dy;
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
        if (p == null || p.distance(HornetHud.W/2,HornetHud.H/2)>95)
            throw new AssertionError("Selected position drifted on "+wing.variant()+" "+p);
        System.out.println("LAPTOP "+wing.variant()+" tracking "+aim+" at "+p);
    }
}
