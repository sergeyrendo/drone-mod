package dev.kvn.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Check the same collision shapes as the visible LANCET scene. */
public final class BlastFlowCheck {
    public static void fire(String frame) {
        int rows=FireVolume.transferredRows();
        com.mojang.logging.LogUtils.getLogger().info("Fire atlas {} transferred {} of 768 rows",frame,rows);
        if (rows<=0 || rows>768) throw new AssertionError("Missing volume at "+frame);
    }

    public static void vents(ClientLevel level,BlockPos source,boolean sealed) {
        for (var direction:java.util.List.of(net.minecraft.core.Direction.EAST,net.minecraft.core.Direction.UP,
                net.minecraft.core.Direction.NORTH,net.minecraft.core.Direction.WEST)) {
            var step=Vec3.atLowerCornerOf(direction.getNormal());
            var flow=new BlastFlow(Vec3.atCenterOf(source),true);
            for (int i=0;i<12;i++) {
                flow.smoke(level,step.scale(.21),.23);
                if (flow.position.subtract(Vec3.atCenterOf(source)).dot(step)>=1.5)
                    throw new AssertionError("Smoke leaked through "+direction+", sealed="+sealed);
            }
        }
        com.mojang.logging.LogUtils.getLogger().info("Smoke stayed inside, sealed={}",sealed);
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
