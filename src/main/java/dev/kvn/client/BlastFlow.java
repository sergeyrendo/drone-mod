package dev.kvn.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ru.player.firesystem.client.BlockFireClient;

import java.util.List;

/** One moving centre per cloud lobe. Only sample terrain on simulation ticks,
 * never per slice or vertex. Distant views must not request missing chunks. */
final class BlastFlow {
    Vec3 previous, position;
    private double floor;
    private final boolean clockwise;
    private final GasSpace.Clearance clearance=new GasSpace.Clearance();

    BlastFlow(Vec3 origin,boolean clockwise) {
        previous=position=origin;
        floor=origin.y;
        this.clockwise=clockwise;
    }

    static Vec3 wind() {
        var v=BlockFireClient.wind();
        return new Vec3(v.x,0,v.z).scale(.027/Math.max(1,v.horizontalDistance()));
    }

    // Keep the low dust on the local surface, not on the highest roof in the
    // column. A bank of one block is climbable. Taller faces split the flow.
    void ground(ClientLevel level,double dx,double dz,int age) {
        previous=position;
        int steps=Math.max(1,Mth.ceil(Math.max(Math.abs(dx),Math.abs(dz))/.48));
        dx/=steps;
        dz/=steps;
        for (int i=0;i<steps;i++) {
            if (walk(level,dx,dz,age%5==1)) continue;
            boolean xFirst=Math.abs(dx)>Math.abs(dz);
            if (xFirst && Math.abs(dz)>.01 && walk(level,0,dz,true)) continue;
            if (!xFirst && Math.abs(dx)>.01 && walk(level,dx,0,true)) continue;
            double side=clockwise ? .48 : -.48;
            walk(level,-dz*side,dx*side,true);
        }
        double dy=Mth.clamp(floor-position.y,-.24,.43);
        position=position.add(0,dy,0);
    }

    private boolean walk(ClientLevel level,double dx,double dz,boolean refresh) {
        double x=position.x+dx, z=position.z+dz;
        int bx=Mth.floor(x),bz=Mth.floor(z);
        if ((refresh || bx!=Mth.floor(position.x) || bz!=Mth.floor(position.z)) && VoxyView.loaded(level,x,z)) {
            int y=Mth.floor(floor+.01);
            var pos=new BlockPos.MutableBlockPos();
            double next=floor;
            for (int j=y+1;j>=y-3;j--) {
                pos.set(bx,j,bz);
                var state=level.getBlockState(pos);
                if (!state.getFluidState().isEmpty()) return false;
                var shape=state.getCollisionShape(level,pos);
                if (shape.isEmpty()) continue;
                next=j+shape.max(Direction.Axis.Y);
                if (next>floor+1.01 || next>position.y+1.12) return false;
                break;
            }
            floor=next;
        }
        position=new Vec3(x,position.y,z);
        return true;
    }

    void smoke(ClientLevel level,Vec3 movement,double width) {
        previous=position;
        if (!VoxyView.loaded(level,position.x,position.z)
                || !VoxyView.loaded(level,position.x+movement.x,position.z+movement.z)) {
            position=position.add(movement);
            return;
        }
        var box=AABB.ofSize(position,width,width,width);
        if (clearance.open(level,box,movement)) {
            position=GasSpace.constrain(level,position,position.add(movement));
            return;
        }
        var allowed=Entity.collideBoundingBox(null,movement,box,level,List.of());
        double blocked=movement.subtract(allowed).horizontalDistance();
        // Split the blocked flow along the wall. A head-on hit sends lobes
        // in both directions until a free edge lets them round the corner.
        if (blocked>1e-5 || allowed.y+1e-5<movement.y) {
            double side=(clockwise ? .80 : -.80)*(blocked+Math.max(0,movement.y-allowed.y));
            var normal=blocked>1e-5 ? movement.subtract(allowed) : movement;
            var along=new Vec3(-normal.z,0,normal.x);
            if (along.lengthSqr()<1e-10) along=new Vec3(1,0,0);
            var turn=along.normalize().scale(side).add(0,blocked*.42,0);
            allowed=allowed.add(Entity.collideBoundingBox(null,turn,box.move(allowed),level,List.of()));
        }
        position=GasSpace.constrain(level,position,position.add(allowed));
    }
}
