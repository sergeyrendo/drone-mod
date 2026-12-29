package dev.kvn.client;

import dev.kvn.Drone;
import net.minecraft.client.Minecraft;

public final class FiberCheck {
    public static void inspect(Minecraft mc,String capture,int droneId) {
        for (var e:mc.level.entitiesForRendering()) {
            if (!(e instanceof Drone drone) || drone.getId()!=droneId || drone.cableAnchor().isEmpty()) continue;
            var line=FiberCable.attached(drone);
            if (line==null) continue;
            if (line.size() <= NativeClient.FIBER_NODES || line.sample(0,1).distanceToSqr(drone.fiberOutlet()) > 1e-8)
                throw new AssertionError("Missing long cable or displaced plug at "+capture+" size="+line.size()+" pos="+drone.position());
            if (capture.equals("fiber-120.png") || capture.equals("fiber-150.png")) return;
            if (capture.equals("fiber-voxy.png")) {
                if (!VoxyView.active() || mc.player.distanceTo(drone)<320
                        || VoxyView.loaded(mc.level,drone.getX(),drone.getZ()))
                    throw new AssertionError("Expected Voxy cable in distant terrain");
                System.out.println("VOXY FIBER distance="+mc.player.distanceTo(drone)+" nodes="+line.size());
                return;
            }
            boolean removed=capture.equals("fiber-327.png");
            int floor=0,slab=0;
            for (int i=1;i<line.size();i++) {
                var p=line.sample(i,1);
                if (p.x<140 || p.x>=183) continue;
                boolean overSlab=p.x>=165 && p.x<175;
                double surface=overSlab && !removed ? 153.5 : 150;
                if (Math.abs(p.y-surface-.012)>.001)
                    throw new AssertionError("Cable hangs at "+p+" above "+surface+" in "+capture);
                if (overSlab) slab++; else floor++;
            }
            if (floor<40 || slab<10) throw new AssertionError("Insufficient cable coverage in "+capture);
            System.out.println("FIBER "+capture+" nodes="+line.size()+" ground="+floor+" overSlab="+slab+" removed="+removed);
            return;
        }
        var entity=mc.level.getEntity(droneId);
        throw new AssertionError("No cable in "+capture+" drone="+entity+" id="+droneId+
                (entity instanceof Drone d ? " anchor="+d.cableAnchor() : ""));
    }
}
