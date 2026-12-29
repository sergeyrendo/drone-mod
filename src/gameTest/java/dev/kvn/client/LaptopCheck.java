package dev.kvn.client;

import dev.kvn.FlightControl;
import dev.kvn.Hornet;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/** Drive the virtual mouse through the displayed lens, without sending a lock packet directly. */
public final class LaptopCheck {
    public static volatile Vec3 marked;

    private static float lastYaw, lastPitch;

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
        mc.player.setYRot(mc.player.getYRot() + net.minecraft.util.Mth.wrapDegrees(dx - (first ? 0 : lastYaw)));
        mc.player.setXRot(mc.player.getXRot() + dy - (first ? 0 : lastPitch));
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
