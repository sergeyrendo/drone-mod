package dev.kvn.client;

import dev.kvn.FlightControl;
import dev.kvn.Hornet;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/** Drive the virtual mouse through the displayed lens, without sending a lock packet directly. */
public final class LaptopCheck {
    public static volatile Vec3 marked;

    public static void hover(Minecraft mc, int targetId) {
        var vehicle = (SkyRanger)mc.level.getEntity(targetId);
        if (vehicle==null) throw new AssertionError("No vehicle "+targetId+" in client world");
        var p = HornetHud.project(Hornet.targetCenter(vehicle));
        if (p == null) throw new AssertionError("Vehicle outside camera");
        mc.player.setYRot(mc.player.getYRot() + (2f*p.x/HornetHud.W-1-DroneInput.cursorX())*58);
        mc.player.setXRot(mc.player.getXRot() + (2f*p.y/HornetHud.H-1-DroneInput.cursorY())*35);
    }

    public static void inspect(Minecraft mc, int targetId) {
        var wing = (Hornet) FlightControl.find(mc.level,mc.player.getMainHandItem());
        var aim = DroneInput.markedPoint(wing);
        if (aim == null || aim.target()!=targetId || !DroneInput.wingControls(wing).observing())
            throw new AssertionError("Expected search mark "+targetId+" on "+wing.variant()+", got "+aim);
        marked = aim.point();
        var p = HornetHud.project(aim.focus(wing,1));
        if (p == null || p.distance(HornetHud.W/2,HornetHud.H/2)>3)
            throw new AssertionError("Selected position drifted on "+wing.variant()+" "+p);
        System.out.println("LAPTOP "+wing.variant()+" centered "+aim);
    }
}
