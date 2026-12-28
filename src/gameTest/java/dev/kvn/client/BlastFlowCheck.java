package dev.kvn.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Check the same collision shapes as the visible LANCET scene. */
public final class BlastFlowCheck {
    public static void vents(ClientLevel level,BlockPos source,boolean sealed) {
        var paths=SmokeVent.routes(level,Vec3.atCenterOf(source));
        boolean window=false,roof=false,slab=false;
        for (var path:paths) {
            var end=BlockPos.containing(path.path().getLast());
            if (end.getX()<=source.getX()-3)
                throw new AssertionError("Smoke went through a closed door "+path);
            if (end.equals(source.east(3))) window=true;
            if (end.equals(source.above(3))) roof=true;
            if (end.equals(source.north(3))) slab=true;
            if (end.equals(source.east(3)) || end.equals(source.above(3)) || end.equals(source.north(3))) {
                var probe=new SmokeVent(level,Vec3.atCenterOf(source),path,1,true);
                boolean escaped=false;
                for (int i=0;i<24 && probe.isAlive();i++) {
                    probe.tick();
                    if (probe.getBoundingBox().inflate(.15).contains(Vec3.atCenterOf(end))) {
                        escaped=true;
                        break;
                    }
                }
                if (!escaped) throw new AssertionError("Wisp did not pass "+path);
                probe.remove();
            }
        }
        if (window==sealed || roof==sealed || slab==sealed)
            throw new AssertionError("Air paths mismatch, sealed="+sealed+" window="+window+" roof="+roof+" slab="+slab);
        com.mojang.logging.LogUtils.getLogger().info("Vent check passed, sealed={} window={} roof={} slab={} door closed",
                sealed,window,roof,slab);
    }

    public static void run(ClientLevel level,BlockPos origin) {
        Vec3 p=Vec3.atBottomCenterOf(origin);
        var hill=new BlastFlow(p,true);
        var wall=new BlastFlow(p,true);
        var gas=new BlastFlow(p.add(0,.4,0),true);
        var other=new BlastFlow(p.add(0,.4,0),false);
        for (int i=1;i<=18;i++) {
            hill.ground(level,0,-.3,i);
            wall.ground(level,-.22,0,i);
            gas.smoke(level,new Vec3(-.28,.018,0),.23);
            other.smoke(level,new Vec3(-.28,.018,0),.23);
        }
        if (hill.position.y<p.y+1.99 || wall.position.x<p.x-2.51 || gas.position.x<p.x-2.51 || gas.position.y<p.y+.95)
            throw new AssertionError("Plume collision at "+p+" hill "+hill.position+" dust "+wall.position+" gas "+gas.position);
        var gasBox=GasSpace.limits(level,gas.position);
        if (Math.abs(gasBox.minX-(p.x-2.5))>.001 || gas.position.z>p.z-.6 || other.position.z<p.z+.6
                || other.position.x<p.x-2.5 || GasSpace.limits(level,p.add(0,3,6)).minX>=p.x-2.5)
            throw new AssertionError("Solid wall or open edge mismatch "+gasBox+" "+gas.position+" "+other.position);
        com.mojang.logging.LogUtils.getLogger().info("Plume check passed, dust climbed steps, smoke split along wall, edge open");
    }
}
