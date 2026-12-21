package dev.kvn;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static dev.kvn.OrientedBox.Part.*;
import static dev.kvn.PantsirArmor.*;

public final class PantsirArmorTest {
    private static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
    }

    private static List<OrientedBox> pose(float door,float yaw,float elevation,float radar) {
        var parts=new ArrayList<OrientedBox>();
        var bounds=build(parts,Vec3.ZERO,new Quaternionf(),yaw,elevation,radar,0,
                doorAngle(1,door),doorAngle(2,door),doorAngle(3,door),doorAngle(4,door),null,1);
        check(bounds.getYsize()>5.25 && bounds.getZsize()>10,"Vehicle bounds");
        return parts;
    }

    private static SkyArmor.Access pick(List<OrientedBox> parts,Vec3 from,Vec3 to) {
        SkyArmor.Hit closest=null;
        for (var part:parts) {
            var point=part.pick(from,to);
            if (point!=null && (closest==null || point.distanceToSqr(from)<closest.point().distanceToSqr(from)))
                closest=new SkyArmor.Hit(part,point);
        }
        return closest==null ? null : access(closest);
    }

    private static OrientedBox part(List<OrientedBox> parts,int id) {
        return parts.stream().filter(b->b.index==id).findFirst().orElseThrow();
    }

    public static void main(String[] args) {
        var closed=pose(0,0,0,0);
        var open=pose(11,0,0,0);
        for (int i=1;i<=4;i++) {
            var point=i==4 ? new Vec3(11,32.25,-63.75) : seatPoint(i);
            var from=new Vec3(i<=2 ? -44 : 44,31,point.z).scale(1/16.);
            var to=point.add(0,-1,0).scale(1/16.);
            var shut=pick(closed,from,to);
            check(shut!=null && shut.lid()==i && shut.seat()==0,"Door shields seat "+i);
            var visible=pick(open,from,to);
            if (i!=4) check(visible!=null && visible.seat()==i,"Seat accessible through open door "+i+" hit="+visible);
            check(Math.abs(part(open,1100+i).center.x)>Math.abs(part(closed,1100+i).center.x)+0.38,
                    "Door swings outwards "+i);
        }
        check(closed.stream().filter(b->b.part==TRACK).map(b->b.index).distinct().count()==8,"Eight tyre groups");
        for (int s:new int[]{-1,1}) {
            var tank=part(closed,s<0 ? 1013 : 1020);
            var start=new Vec3(s*3,1,0.75);
            check(tank.pick(start,tank.center)!=null && tank.intersects(new net.minecraft.world.phys.AABB(
                    tank.center,tank.center).inflate(0.1)),"Solid fuel tank "+s);
            for (double z:new double[]{-62.5,-22.5,40,64.5}) {
                var edge=new Vec3(17.4*s,24.75,z).scale(1/16.);
                check(closed.stream().anyMatch(b->b.index==(s<0 ? 1015 : 1022) && b.contains(edge)),"Wheel cover "+s+" "+z);
            }
        }
        var side=part(closed,1013);
        var obstacle=new OrientedBox(BODY,999,side.center.add(-1.4,0,0.7),new Vec3(0.5,0.5,1),new Quaternionf());
        var travel=new Vec3(-1,0,0.3);
        double contact=side.contact(obstacle,travel);
        var normal=PantsirContacts.surfaceNormal(side,obstacle,travel,contact);
        check(contact>0 && contact<1 && normal.x>0.99 && Math.abs(normal.z)<0.01,"Glancing side contact");
        check(closed.stream().filter(b->b.part==BARREL).count()==16,"Four barrels and twelve tubes");
        check(pick(closed,new Vec3(0,0.12,-8),new Vec3(0,0.12,8))==null,"Clear gap beneath frame");
        var raised=pose(0,90,60,90);
        for (int i=0;i<4;i++) {
            var b=part(closed,1060+i);
            check(b.pick(muzzle(i).scale(1/16.).add(0,0,-1),b.center)!=null,"Muzzle ray "+i);
            check(part(raised,1060+i).center.y>b.center.y+1,"Bore elevates "+i);
        }
        var slots=new HashSet<Integer>();
        for (int i=0;i<12;i++) {
            int tube=tubeAt(i);
            check(slots.add(tube) && tube>=0 && tube<12 && (tube>=6)==(i%2==1),"Alternating launch sequence");
            var b=part(closed,1070+tube);
            var mouth=b.center.add(OrientedBox.rotate(b.rotation,new Vec3(0,0,-b.half.z)));
            var offset=cap(tube).subtract(RACK_PIVOT);
            double sin=Math.sin(Math.toRadians(3)), cos=Math.cos(Math.toRadians(3));
            var expected=RACK_PIVOT.add(offset.x,offset.y*cos-offset.z*sin,offset.y*sin+offset.z*cos).scale(1/16.);
            check(mouth.distanceTo(expected)<1e-5 && mouth.y>52/16.,"Launch position "+tube);
            var axis=OrientedBox.rotate(part(raised,1070+tube).rotation,new Vec3(0,0,-1));
            check(Math.abs(axis.y-Math.sin(Math.toRadians(10)))<0.0001,"Rack clearance");
        }
        var scan=part(pose(0,0,0,90),1053);
        check(scan.bounds.getZsize()>2 && scan.bounds.getXsize()<1,"Radar sweeps its own OBB");
        check(PantsirMissile.POWER==8,"Doubled rocket explosion power");
    }
}
