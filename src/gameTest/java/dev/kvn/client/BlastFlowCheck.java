package dev.kvn.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Check the same collision shapes as the visible LANCET scene. */
public final class BlastFlowCheck {
    public static void run(ClientLevel level,BlockPos origin) {
        Vec3 p=Vec3.atBottomCenterOf(origin);
        var hill=new BlastFlow(p,true);
        var wall=new BlastFlow(p,true);
        var gas=new BlastFlow(p.add(0,.4,0),true);
        for (int i=1;i<=18;i++) {
            hill.ground(level,0,-.3,i);
            wall.ground(level,-.22,0,i);
            gas.smoke(level,new Vec3(-.28,.018,0),.23);
        }
        if (hill.position.y<p.y+1.99 || wall.position.x<p.x-2.51 || gas.position.x<p.x-2.51 || gas.position.y<p.y+.95)
            throw new AssertionError("Plume collision at "+p+" hill "+hill.position+" dust "+wall.position+" gas "+gas.position);
        com.mojang.logging.LogUtils.getLogger().info("Plume check passed, dust climbed both steps and smoke rose against wall");
    }
}
