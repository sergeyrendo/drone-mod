package dev.kvn;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.List;

import static dev.kvn.OrientedBox.Part.*;

/** QMP bind pose, in Blockbench pixels. Local -Z points towards the cab.
 * The same joints place the muzzle, launch tube, radar and moving hitboxes. */
final class PantsirArmor {
    static final int BASE=1000;
    static final Vec3 TOWER=new Vec3(0,44.5,38), GUN=new Vec3(0,61.58,37.43),
            RACK_PIVOT=new Vec3(0,56.32,37.73), SCAN=new Vec3(0,61.73,62.2);
    private static final int DOOR=1100, SEAT=1200;

    static Vec3 muzzle(int i) {
        return new Vec3((i<2 ? -1 : 1)*((i&1)==0 ? 12.928 : 14.952),61.78,-21.45);
    }

    static Vec3 cap(int tube) {
        return new Vec3((tube<6 ? -1 : 1)*(tube%6<3 ? 18.59 : 22.88),52.16+4.26*(tube%3),3.17);
    }

    static boolean front(int door) { return door==1 || door==4; }

    static Vec3 seatPoint(int role) {
        return role==1 ? new Vec3(-11.42,32.25,-63.75) : new Vec3(role==2 ? -6.77 : 6.77,32.85,-18.49);
    }

    // Keep the bottom row above the crew cabin and the tube backs clear of the deck.
    static float rackAngle(float angle) { return Mth.clamp(angle,3,10); }
    static int tubeAt(int index) { return (index&1)*6+index/2; }

    static Pantsir.Tube socket(Pantsir truck,int tube,float t) {
        var rack=new Frame(truck.getPosition(t),Vec3.ZERO,truck.orientation(t),List.of())
                .yaw(TOWER,truck.traverse(t)).tilt(RACK_PIVOT,rackAngle(truck.elevation(t)));
        return new Pantsir.Tube(rack.world(cap(tube)),OrientedBox.rotate(rack.q,new Vec3(0,0,-1)).normalize());
    }

    static float doorAngle(int door,float tick) {
        float f=tick<=2 ? tick*0.06f : tick<=9 ? 0.12f+(tick-2)*0.79f/7 : 0.91f+(tick-9)*0.045f;
        return (door<=2 ? -1 : 1)*(front(door) ? 69 : 76)*Mth.clamp(f,0,1);
    }

    static int doorId(OrientedBox box) { return box.part==HATCH ? box.index-DOOR : 0; }

    static SkyArmor.Access access(SkyArmor.Hit hit) {
        int id=hit.box().index;
        return new SkyArmor.Access(doorId(hit.box()),
                id>SEAT && id<=SEAT+3 ? id-SEAT : 0,hit.point());
    }

    private record Frame(Vec3 origin,Vec3 pivot,Quaternionf q,List<OrientedBox> boxes) {
        Vec3 world(Vec3 p) { return origin.add(OrientedBox.rotate(q,p.subtract(pivot).scale(1/16.))); }
        Frame joint(Vec3 anchor,Quaternionf rotation) {
            return new Frame(world(anchor),anchor,new Quaternionf(q).mul(rotation),boxes);
        }
        Frame yaw(Vec3 p,float angle) { return joint(p,new Quaternionf().rotationY(angle*Mth.DEG_TO_RAD)); }
        Frame tilt(Vec3 p,float angle) { return joint(p,new Quaternionf().rotationX(angle*Mth.DEG_TO_RAD)); }
        void box(OrientedBox.Part part,int id,double x,double y,double z,double w,double h,double d) {
            boxes.add(new OrientedBox(part,id,world(new Vec3(x,y,z)),new Vec3(w,h,d).scale(1/32.),q));
        }
        void fixed(int id,double x,double y,double z,double w,double h,double d) {
            box(BODY,BASE+id,x,y,z,w,h,d);
        }
        void door(int id,float angle) {
            int s=id<=2 ? -1 : 1;
            if (front(id)) {
                var panel=yaw(new Vec3(s*20.48,32,-84.6),angle);
                panel.box(HATCH,DOOR+id,s*19.7,34.85,-73.69,3.2,25.3,22.48);
                panel.box(HATCH,DOOR+id,s*23.6,41,-79.63,6,12,3.66);
            } else {
                yaw(new Vec3(s*22.79,36.8,-26.28),angle)
                        .box(HATCH,DOOR+id,s*22.3,37.1,-18.85,4.3,18.2,16.55);
            }
        }
    }

    static AABB build(List<OrientedBox> boxes, Vec3 pos, Quaternionf orientation,float yaw,float lift,
                      float radar,float recoil,float driver,float left,float right,float passenger,
                      Pantsir truck,float partial) {
        var hull=new Frame(pos,Vec3.ZERO,orientation,boxes);
        hull.fixed(0,0,16,0,24,12,163);
        hull.fixed(1,0,18,-85,42,8,8);
        hull.fixed(2,0,23,-69,41,6,34);
        hull.fixed(3,0,37,-85.5,41,23,3);
        hull.fixed(4,0,37,-56.7,41,23,11.4);
        hull.fixed(5,0,49.6,-69,41,3.2,36);
        hull.fixed(6,0,32,-42,37,23,16);
        hull.fixed(7,0,26,-14,45.6,4,35);
        hull.fixed(8,0,49,-14,45.6,5.8,35);
        hull.fixed(9,0,37,-29.3,45.6,18,4.4);
        hull.fixed(10,0,37,-3.7,45.6,18,13.8);
        hull.fixed(11,0,34.7,44.6,47.8,19.2,82.8);
        hull.fixed(12,0,20,82,44,10,8);
        // Tanks, straps and the fixed wheel covers stay on the chassis even
        // when the axles droop. Leave the tyre openings and the central gap free.
        for (int s:new int[]{-1,1}) {
            int id=s<0 ? 13 : 20;
            hull.fixed(id,s*16.05,16,12,9.38,11.1,26);
            for (int z:new int[]{2,22}) hull.fixed(id,s*16.175,16,z,10.13,11.82,1.28);
            hull.fixed(id+1,s*14,22.85,11,12,2,30);
            for (double z:new double[]{-62.5,-22.5,52.25})
                hull.fixed(id+2,s*17.455,24.75,z,9.35,1.1,z>0 ? 41.5 : 17);
            for (double z:new double[]{-74,-34,-11,28.5,76}) {
                boolean leading=z==-74 || z==-34 || z==28.5;
                hull.joint(new Vec3(s*17.5,19.65,z),new Quaternionf().rotationX(leading ? 0.574f : -0.574f))
                        .box(BODY,BASE+id+3,s*17.5,19.65,z,9.3,11.9,1.25);
            }
        }
        for (int i=1;i<=3;i++) {
            var p=seatPoint(i);
            hull.box(BODY,SEAT+i,p.x,p.y-1,p.z,9,3.8,9);
            hull.box(BODY,SEAT+i,p.x,p.y+4,p.z+(i==1 ? 4 : -4),9,10.8,2);
        }
        hull.door(1,driver);
        hull.door(2,left);
        hull.door(3,right);
        hull.door(4,passenger);
        for (int a=1;a<=4;a++) {
            var beam=truck==null ? Pantsir.AxlePose.REST : truck.axlePose(a,partial);
            double y=PantsirProfile.RADIUS*16, z=PantsirProfile.Z[a-1]*16;
            var center=new Vec3(0,y,z);
            var axle=new Frame(hull.world(center.add(0,beam.rise(),0)),center,
                    new Quaternionf(orientation).rotateZ(beam.roll()),boxes);
            for (int side=0;side<2;side++) {
                double x=(side==0 ? -16 : 16)*PantsirProfile.HALF_TRACK;
                float steer=truck==null ? 0 : truck.steering(side,a,partial);
                var wheel=axle.yaw(new Vec3(x,y,z),steer);
                // Overlapping chords approximate the tyre without the empty corners of a square.
                int id=BASE+30+4*side+a;
                wheel.box(TRACK,id,x,y,z,7.92,22.58,11);
                wheel.box(TRACK,id,x,y,z,7.92,16,19);
                wheel.box(TRACK,id,x,y,z,7.92,10,22.58);
            }
        }
        var tower=hull.yaw(TOWER,yaw);
        tower.box(TURRET,1050,0,54.65,37.5,32,20.7,47);
        tower.box(TURRET,1051,0,56.8,12.3,23,19.6,16.6);
        tower.box(TURRET,1052,0,55.5,62.5,24,13,19);
        var scanner=tower.yaw(SCAN,radar);
        scanner.box(CAMERA,1053,0,76.4,61.35,34,18.8,11.5);
        scanner.box(CAMERA,1054,0,65,62.2,9,7,7);
        var guns=tower.tilt(GUN,lift);
        var racks=tower.tilt(RACK_PIVOT,rackAngle(lift));
        for (int i=0;i<4;i++)
            guns.box(BARREL,1060+i,muzzle(i).x,61.78,10.32+recoil*0.46875,1.86,2.1,63.54);
        for (int i=0;i<12;i++) {
            var p=cap(i);
            racks.box(BARREL,1070+i,p.x,p.y,34.49,4.15,4.15,62.64);
        }
        AABB total=boxes.getFirst().bounds;
        for (int i=1;i<boxes.size();i++) total=total.minmax(boxes.get(i).bounds);
        return total;
    }
}
