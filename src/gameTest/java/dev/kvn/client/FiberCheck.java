package dev.kvn.client;

import dev.kvn.Drone;
import net.minecraft.client.Minecraft;

public final class FiberCheck {
    private static double sag;
    public static void overlay(Minecraft mc) {
        var marker=net.minecraft.network.chat.Component.literal("KVN");
        mc.player.displayClientMessage(marker,true);
        mc.player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                "[me.cx.vy.ct.ce.rg.hl.NodeManager]: Tried processing request for pos: 4@[-45, -1, 47] but its type was a request, ignoring!"),true);
        try {
            var message=net.minecraft.client.gui.Gui.class.getDeclaredField("overlayMessageString");
            message.setAccessible(true);
            if (!marker.equals(message.get(mc.gui))) throw new AssertionError("Voxy replaced an action bar message");
            System.out.println("VOXY duplicate request suppressed, normal overlay retained");
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    public static void inspect(Minecraft mc,String capture,int droneId) {
        if (capture.startsWith("fiber-rest-")) {
            var line = FiberCable.fallen(droneId);
            if (capture.equals("fiber-rest-2260.png")) {
                if (line!=null) throw new AssertionError("Cable failed to expire");
                System.out.println("FIBER expired after 90 seconds");
                return;
            }
            if (line==null || line.size()<100) throw new AssertionError("Missing cable after explosion, nodes="+(line==null ? "none" : line.size()));
            var tail = line.sample(line.size()-1,1);
            if (capture.endsWith("-push.png") || capture.endsWith("-return.png")) {
                double push=0;
                for (int i=1;i<line.size();i++)
                    push=Math.max(push,line.raw(i,1).distanceTo(line.sample(i,1)));
                if (capture.endsWith("-push.png") ? push<.15 : push>.01)
                    throw new AssertionError("Cable displacement "+capture+" "+push);
                System.out.println("BODY "+capture+" "+push);
            }
            if (capture.equals("fiber-rest-680.png") || capture.equals("fiber-rest-2110.png")) {
                double bottom=Double.POSITIVE_INFINITY;
                for (int i=1;i<line.size();i++) {
                    var p=line.sample(i,1);
                    if (p.x>=260 && p.x<261) bottom=Math.min(bottom,p.y);
                }
                if (bottom<149.1 || bottom>=150.01) throw new AssertionError("Gap not bridged: "+bottom);
                if (capture.equals("fiber-rest-680.png")) sag=bottom;
                else if (Math.abs(sag-bottom)>.001) throw new AssertionError("Fibre still falling "+sag+" -> "+bottom);
                System.out.println("BRIDGED GAP "+bottom);
                int curved=0;
                for (int i=1;i+1<line.size();i++) {
                    var p=line.sample(i,1);
                    if (p.x<267 || p.x>275) continue;
                    double bend=line.sample(i-1,1).y+line.sample(i+1,1).y-2*p.y;
                    if (bend<.005 || bend>.06) throw new AssertionError("Uneven arc at "+p+" bend="+bend);
                    curved++;
                }
                if (curved<12) throw new AssertionError("Missing wide span");
                System.out.println("ROUNDED SPAN "+curved);
            }
            if (Math.abs(tail.y-150.012)>.01) throw new AssertionError("Cable tail still airborne: "+tail);
            System.out.println("FIBER "+capture+" nodes="+line.size()+" tail="+tail);
            return;
        }
        for (var e:mc.level.entitiesForRendering()) {
            if (!(e instanceof Drone drone) || drone.getId()!=droneId || drone.cableAnchor().isEmpty()) continue;
            var line=FiberCable.attached(drone);
            if (line==null) continue;
            if (capture.equals("fiber-port.png") || capture.equals("fiber-ready.png")) {
                var port=FiberCable.port(drone.position().add(0,Drone.SCALE*.5,0),drone.orientation(1));
                if (line.sample(line.size()-1,1).distanceToSqr(port)>1e-8)
                    throw new AssertionError("Cable detached from spool "+capture);
                System.out.println("FIBER ready "+drone.getId()+" nodes="+line.size());
                return;
            }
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
