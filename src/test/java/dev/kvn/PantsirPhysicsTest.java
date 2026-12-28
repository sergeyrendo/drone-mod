package dev.kvn;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static dev.kvn.PantsirChassis.*;
import static dev.kvn.PantsirProfile.*;

public final class PantsirPhysicsTest {
    private static final Surface FLOOR=new Surface(new AABB(-100,-1,-100,100,0,100),P.grip);
    private static final List<Surface> ROAD=List.of(FLOOR);

    private static void check(boolean condition,String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static PantsirChassis place(double height,double roll) {
        var body=new PantsirChassis();
        body.place(new Vec3(0,height,0),Math.PI,0,roll);
        return body;
    }

    private static List<OrientedBox> geometry(PantsirChassis body) {
        var parts=new ArrayList<OrientedBox>();
        PantsirArmor.build(parts,body.origin,new Quaternionf(body.rotation),0,0,0,0,0,0,0,0,null,1);
        return parts;
    }

    private static void drop() {
        var body=place(3+P.sag,0);
        var contacts=new PantsirContacts();
        double first=-1,fall=0;
        for (int j=0;j<500;j++) {
            var before=geometry(body);
            double vy=body.velocity.y;
            body.advance(ROAD,0,0,DT);
            if (first<0 && body.grounded) {
                first=j*DT;
                fall=-vy;
            }
            contacts.resolve(body,ROAD,before,geometry(body));
        }
        check(Math.abs(first-0.782)<0.011 && Math.abs(fall-7.67)<0.11,"Drop from 3 m");
        check(Math.abs(body.normal-P.mass*G)<10 && body.velocity.length()<0.001,"Settles on springs");
        check(Math.abs(body.origin.x)<0.001,"No lateral kick on flat landing");
        System.out.printf(Locale.ROOT,"Pantsir %.0f kg, %.2f kN, first loaded step %.2f s at %.2f m/s%n",
                P.mass,body.normal/1000,first,fall);

        body=place(3+P.sag,0.12);
        for (int i=0;i<100 && !body.grounded;i++) body.advance(ROAD,0,0,DT);
        check(body.tyres[0].load>0 && body.tyres[1].load==0,"Tilted drop touches left first");
    }

    private static void drive() {
        var highway=List.of(new Surface(new AABB(-20,-1,-2200,20,0,20),P.grip));
        var straight=place(0,0);
        for (int i=0;i<60/DT;i++) straight.advance(highway,1,0,DT);
        double speedKmh=straight.velocity.horizontalDistance()*3.6;
        System.out.printf(Locale.ROOT,"Pantsir road speed %.3f km/h%n",speedKmh);
        check(Math.abs(speedKmh-90)<0.05,"Pantsir top speed on a level road");

        var body=place(0,0);
        var split=List.of(new Surface(new AABB(-10,-1,-40,1,0,40),P.grip),
                new Surface(new AABB(1,-1,-40,10,0,40),P.grip));
        for (int i=0;i<80;i++) body.advance(split,1,0,DT);
        check(body.velocity.z< -1.8 && body.tyres[6].load>body.tyres[0].load,"Rearward load transfer");
        check(Math.abs(body.origin.x)<1e-5 && Math.abs(body.right.y)<1e-5,"Coplanar seams");
        body.velocity=new Vec3(0,0,-8);
        for (int i=0;i<50;i++) body.advance(ROAD,-1,0,DT);
        check(body.velocity.z> -6 && body.tyres[0].load>body.tyres[6].load,"Front load under braking");
        check(angle(1,1,1)<angle(1,0,1) && angle(1,0,1)<angle(2,0,1)
                && angle(2,0,1)<0 && angle(3,0,1)==0 && angle(4,1,1)==0,"Two steering axles");

        var dry=place(0,0);
        var ice=place(0,0);
        dry.velocity=ice.velocity=new Vec3(0,0,-15);
        var frozen=List.of(new Surface(FLOOR.box(),P.ice));
        for (int i=0;i<90;i++) {
            dry.advance(ROAD,1,1,DT);
            ice.advance(frozen,1,1,DT);
        }
        check(dry.velocity.x>ice.velocity.x+2 && dry.right.y>ice.right.y,"Grip affects turn and weight transfer");
    }

    private static void parkingBrake() {
        var dry=place(0,0);
        var ice=place(0,0);
        dry.velocity=ice.velocity=new Vec3(0,0,-10);
        var frozen=List.of(new Surface(FLOOR.box(),P.ice));
        for (int i=0;i<100;i++) {
            dry.advance(ROAD,0,0,true,DT);
            ice.advance(frozen,0,0,true,DT);
        }
        check(dry.velocity.z> -7 && ice.velocity.z< -9,"Rear braking depends on tyre grip");
        for (int i=0;i<8;i++) {
            check(dry.tyres[i].load>0 && (i<4 ? dry.tyres[i].spin>6 : dry.tyres[i].spin==0),
                    "Handbrake locks loaded rear wheels only");
        }
        for (int i=0;i<400;i++) dry.advance(ROAD,0,0,true,DT);
        check(dry.velocity.length()<0.001 && Math.abs(dry.origin.x)<1e-6,"Brake stops without steering");

        var bank=List.of(FLOOR,new Surface(new AABB(-20,0,-20,20,0.125,-4.15),P.grip));
        var parked=place(0,0);
        for (int i=0;i<500;i++) parked.advance(bank,0,0,true,DT);
        check(parked.forward.y>0.005 && parked.origin.horizontalDistance()<0.001,"Hold a shallow rise");
        for (int i=0;i<300;i++) parked.advance(bank,0,0,false,DT);
        check(parked.origin.z>0.1,"Roll back when handbrake is released");

        var airborne=place(8,0);
        airborne.velocity=new Vec3(0,0,6);
        airborne.advance(List.of(),0,0,true,DT);
        check(airborne.velocity.z==6 && airborne.momentum.lengthSqr()==0,"No airborne braking");
        var frontOnly=place(0,0);
        frontOnly.velocity=new Vec3(0,0,-4);
        frontOnly.advance(List.of(new Surface(new AABB(-5,-1,-8,5,0,0),P.grip)),0,0,true,DT);
        check(frontOnly.tyres[0].load>0 && frontOnly.tyres[4].load==0 && frontOnly.velocity.z== -4,
                "Hanging rear bogie cannot brake");
        System.out.printf(Locale.ROOT,"Pantsir handbrake from 10 m/s: %.2f m on dry ground%n",-dry.origin.z);
    }

    private static void avoidance() {
        for (int sign:new int[]{-1,1}) for (double speed:new double[]{10,15,25}) {
            var b=place(0,0);
            b.velocity=new Vec3(0,0,-speed);
            double roll=0;
            for (int i=0;i<360;i++) {
                b.advance(ROAD,1,(i/90%2==0 ? sign : -sign),DT);
                roll=Math.max(roll,Math.abs(b.right.y));
                check(b.up.y>0.8,"Rollover in steering reversal at "+speed);
            }
            System.out.printf(Locale.ROOT,"Slalom %.0f m/s, peak roll %.2f deg%n",speed,Math.toDegrees(Math.asin(roll)));
        }
    }

    private static void pit(int direction,boolean straddling) {
        var b=place(0,0);
        var contacts=new PantsirContacts();
        // Start with the bumper beside the lip, with either two or four axles below grade.
        double low=direction>0 ? -5.65 : straddling ? -0.5 : -6;
        double high=direction<0 ? 5.65 : straddling ? 0.5 : 6;
        var road=List.of(FLOOR,new Surface(new AABB(-8,0,-50,8,1,low),P.grip),
                new Surface(new AABB(-8,0,high,8,1,50),P.grip));
        if (straddling) b.place(new Vec3(0,0.59,0),Math.PI,-direction*0.125,0);
        for (int i=0;i<650;i++) {
            var prior=geometry(b);
            b.advance(road,i<140 ? 0 : direction,0,DT);
            contacts.resolve(b,road,prior,geometry(b));
            check(b.up.y>0.82 && Math.abs(b.velocity.y)<5,"Unstable ledge");
            if (-direction*b.origin.z>12 && b.origin.y>0.9) return;
        }
        throw new AssertionError("Pit direction="+direction+" straddling="+straddling+" pos="+b.origin+" speed="+b.velocity+" pitch="+b.forward.y+
                " contacts="+geometry(b).stream().filter(o->road.stream().anyMatch(s->o.intersects(s.box()))).map(o->o.index).toList());
    }

    private static void roughRoad() {
        var body=place(0,0);
        var contacts=new PantsirContacts();
        var road=List.of(FLOOR,new Surface(new AABB(-5,0,-23,0,0.5,-6),P.grip));
        double roll=0;
        boolean unloaded=false;
        for (int i=0;i<400;i++) {
            var before=geometry(body);
            body.advance(road,1,0,DT);
            contacts.resolve(body,road,before,geometry(body));
            roll=Math.max(roll,Math.abs(body.right.y));
            for (var tyre:body.tyres) if (tyre.load==0) unloaded=true;
        }
        check(roll>0.16 && roll<0.55 && body.origin.z< -12 && unloaded,"Left wheels on slab");
        System.out.printf(Locale.ROOT,"One-sided slab: peak roll %.2f deg%n",Math.toDegrees(Math.asin(roll)));

        body=place(0,0);
        body.velocity=new Vec3(0,0,-7);
        var ledge=List.of(new Surface(new AABB(-10,-1,-5,10,0,5),P.grip));
        boolean frontOff=false;
        for (int i=0;i<140;i++) {
            body.advance(ledge,0,0,DT);
            if (body.tyres[0].load==0 && body.tyres[6].load>0) frontOff=true;
        }
        check(frontOff && body.forward.y< -0.2,"Front unloads and falls over ledge");

        body=place(0,0);
        body.velocity=new Vec3(0,0,-24);
        var wall=List.of(FLOOR,new Surface(new AABB(-5,0,-7.01,5,6,-7),P.grip));
        for (int i=0;i<40;i++) {
            var prior=geometry(body);
            body.advance(wall,1,0,DT);
            contacts.resolve(body,wall,prior,geometry(body));
        }
        check(body.origin.z> -1.6 && body.velocity.z> -1,"No tunnelling through thin wall");
    }

    private static void tumble() {
        var body=place(14,0);
        body.momentum=new Vec3(0,0,400000);
        var momentum=body.momentum;
        boolean inverted=false;
        for (int i=0;i<140;i++) {
            body.advance(List.of(),1,1,DT);
            if (body.up.y< -0.96) inverted=true;
            check(body.momentum.distanceTo(momentum)<1e-6 && body.velocity.horizontalDistance()<1e-6,
                    "No torque or ground propulsion in flight");
        }
        check(inverted && body.up.y>0,"Unrestricted longitudinal roll");
        body=place(9,Math.PI);
        var contacts=new PantsirContacts();
        for (int i=0;i<550;i++) {
            var before=geometry(body);
            body.advance(ROAD,0,0,DT);
            contacts.resolve(body,ROAD,before,geometry(body));
        }
        check(body.up.y< -0.75 && body.center.y>1 && body.velocity.length()<0.1,"Inverted rest on roof");

        // Same ledge, no prescribed angular velocity. A slow slide stops
        // before the centre crosses the edge. A faster one rolls through it.
        var side=List.of(new Surface(new AABB(-200,-22,-200,200,-21,200),P.grip),
                new Surface(new AABB(-100,-21,-100,1.65,0,100),P.grip));
        for (int lateral:new int[]{3,6}) {
            body=place(0,0);
            body.velocity=new Vec3(lateral,0,-5);
            double minUp=1;
            for (int tick=0;tick<150;tick++) {
                int n=body.subdivisions();
                for (int i=0;i<5*n;i++) {
                    var before=geometry(body);
                    body.advance(side,0,0,DT/n);
                    contacts.resolve(body,side,before,geometry(body));
                    minUp=Math.min(minUp,body.up.y);
                }
            }
            if (lateral==3) check(minUp>0.9 && body.origin.y> -0.05,"Slow slide stays on ledge");
            else check(minUp< -0.95 && body.up.y>0.95 && Math.abs(body.origin.y+21)<0.05,
                    "Side fall goes through an inverted pose and settles on wheels");
        }
    }

    private static void exchange() {
        var a=place(0,0);
        var b=place(0,0);
        a.velocity=new Vec3(0,0,-9);
        b.center=b.center.add(0,0,-11);
        var point=a.center.add(0.4,0,-5.5);
        PantsirPhysics.collide(a,b,point,new Vec3(0,0,1));
        check(b.velocity.z< -2 && Math.abs(a.velocity.z+b.velocity.z+9)<1e-6,"Equal and opposite impulses");
        check(a.momentum.y*b.momentum.y<0,"Off-centre collision produces yaw");
        var physics=new PantsirPhysics();
        var tag=new CompoundTag();
        long data=(127L<<56)|(48L<<42)|(105L<<28)|(30L<<7)|104L;
        tag.putLong("PantsirLeft",data);
        tag.putLong("PantsirRight",data);
        physics.load(tag);
        var copy=new CompoundTag();
        physics.save(copy);
        check(copy.getLong("PantsirRight")==data && copy.getLong("PantsirLeft")==data,"Wheel sync and NBT");
    }

    public static void main(String[] args) {
        check(P.mass==36000 && Math.abs(P.com.y-1.5)<1e-9,"Loaded mass and height");
        drop();
        drive();
        avoidance();
        for (int d:new int[]{-1,1}) for (boolean partial:new boolean[]{true,false}) pit(d,partial);
        parkingBrake();
        roughRoad();
        tumble();
        exchange();
    }
}
