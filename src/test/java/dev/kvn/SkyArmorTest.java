package dev.kvn;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import static dev.kvn.OrientedBox.Part.*;

public final class SkyArmorTest {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        var flat = new SkyArmor(Vec3.ZERO,new Quaternionf(),0,0,(side,z) -> 0);
        var open = new SkyArmor(Vec3.ZERO,new Quaternionf(),0,0,(side,z) -> 0,31,24,24,0);
        var sweep = new SkyArmor(Vec3.ZERO,new Quaternionf(),0,0,(side,z) -> 0,0,0,0,90);
        var radar = flat.boxes().stream().filter(b->b.part==CAMERA).findFirst().orElseThrow();
        var rotated = sweep.boxes().stream().filter(b->b.part==CAMERA).findFirst().orElseThrow();
        check(rotated.bounds.getZsize()>radar.bounds.getZsize()*1.45 && rotated.bounds.getXsize()<1.0,
                "Radar hitbox follows scanner");
        check(sweep.boxes().size()==flat.boxes().size(),"No extra antenna hitboxes");
        var whip = new SkyWhip();
        whip.step(Vec3.ZERO,new Quaternionf(),0);
        var root = new Vec3(0,0,0.08);
        whip.step(root,new Quaternionf(),0);
        check(whip.bend(1,1).x<0,"Whip trails the mount");
        for (int tick=0;tick<120;tick++) whip.step(root,new Quaternionf(),0);
        check(Math.abs(whip.bend(1,1).x)<0.0001,"Whip returns to rest");
        var echo = new SkyRadar.Contact(123,new Vec3(2,4,-38),new Vec3(-0.5,0,1),true,SkyRadar.Type.FPV);
        var report = new SkyRadar.Sweep(456,java.util.List.of(echo));
        var buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            report.write(buffer);
            check(report.equals(SkyRadar.Sweep.read(buffer)),"Radar packet round trip");
            for (var kind : SkyBurst.Kind.values()) {
                var hit = new SkyBurst((456L<<32)|123,kind,echo.point(),echo.motion());
                hit.write(buffer);
                var copy = SkyBurst.read(buffer);
                check(copy.equals(hit) && copy.vehicleId()==456 && !buffer.isReadable(),"Shot packet "+kind);
            }
        } finally {
            buffer.release();
        }
        for (int role=1;role<=3;role++) {
            double x = role==1 ? 8.55 : role==2 ? -11.72 : 11.72;
            double z = role==1 ? -20.4 : 20.33;
            Vec3 eye = new Vec3(x,role==1 ? 64 : 82,z).scale(1/16.0);
            Vec3 end = eye.add(0,-4,0);
            var closed = flat.access(eye,end,3);
            check(closed.lid()==role && closed.seat()==0,"Closed hatch "+role);
            check(open.access(eye,end,3).seat()==role,"Seat under open hatch "+role);
            check(open.access(eye,end,1)==null,"Out of reach");
            var lid = open.boxes().stream().filter(b -> b.index==closedIndex(closed.lid())).findFirst().orElseThrow();
            var view = role==1 ? lid.center.add(0,1,0) : lid.center.add(0,0,-1);
            check(open.access(view,lid.center,3).lid()==role,"Open lid remains clickable "+role);
        }
        check(open.access(new Vec3(3,1,0),Vec3.ZERO,3).seat()==0,"Side armour cannot board");
        var target = new SkyArmor.Target(flat);
        var visitor = new AABB(0.75,2.48,-3.25,1.35,4.28,-2.65);
        check(flat.bounds().intersects(visitor) && !target.intersects(visitor),"Pass alongside barrel inside broad bounds");
        check(target.intersects(visitor.move(-1,0,0)),"Barrel remains solid");
        check(!target.move(10,3,8).intersects(visitor.move(10,3,8)),"Translated gap still clear");
        check(target.move(10,3,8).intersects(visitor.move(9,3,8)),"Translated barrel remains solid");
        var post = new AABB(0.35,2.5,-4.1,0.47,3.4,-3.9);
        var passed = new SkyArmor(new Vec3(0.85,0,0),new Quaternionf(),0,0,(s,z)->0);
        check(!flat.overlaps(post) && !passed.overlaps(post) && passed.enters(post,flat),
                "Barrel cannot skip a thin post between ticks");
        check(!passed.enters(post.move(0,0.9,0),flat),"Clear above the muzzle");
        var aboveTower = new AABB(-0.4,3.65,0.16,0.2,5.45,0.76);
        check(flat.bounds().intersects(aboveTower) && !target.intersects(aboveTower),"Can fly above turret, below radar top");
        var vertical = new SkyArmor(Vec3.ZERO,new Quaternionf(),45,SkyRanger.MAX_ELEVATION,(side,z)->0);
        var raisedTarget = new SkyArmor.Target(vertical);
        check(vertical.bounds().maxY>7 && !raisedTarget.intersects(new AABB(1,4.9,1,1.6,6.7,1.6)),
                "Steep elevation does not extend a wall above hull");
        var cabin = new SkyCabin();
        cabin.tick(SkyCabin.input(1,1,0), 11,12,13);
        check(cabin.seated(1,0)==0 && cabin.yoke(0)==0 && cabin.yoke(1)<0, "Smooth entry and steering");
        for (int i=0; i<20; i++) {
            cabin.tick(SkyCabin.input(1,1,0.3),11,12,13);
            cabin.turret(1.8f,0);
        }
        check(cabin.seated(1,1)==1 && cabin.yoke(1)<-18, "Driver settles in seat");
        check(cabin.pedal(true,1)==-19 && cabin.pedal(false,1)==0, "Right foot on throttle");
        check(cabin.stick(false,true,1)>17 && cabin.stick(false,false,1)==0,"Only right grip follows traverse");
        for (int i=0; i<24; i++) {
            cabin.tick(SkyCabin.input(0,-1,0.3),11,12,13);
            cabin.turret(0,1.6f);
        }
        check(cabin.pedal(true,1)==0 && cabin.pedal(false,1)==-15, "Left foot on brake");
        check(Math.abs(cabin.stick(false,true,1))<0.01 && cabin.stick(false,false,1)<-17, "Left grip follows elevation");
        check(Math.abs(cabin.yoke(1))<0.01, "Steering recentres");
        for (int i=0;i<14;i++) cabin.belts(2);
        check(Math.abs(cabin.belt(1,1)-0.5)<0.001 && cabin.belt(2,1)==0,"Independent seat belts");
        cabin.belts(0);
        check(cabin.belt(1,0)>cabin.belt(1,1) && cabin.belt(1,1)>0.44f,"Reverse belt mid-pull");
        cabin.tick((byte)0,14,12,13);
        cabin.belts(0);
        check(cabin.belt(1,0)==0,"Reset on passenger change");
        var motor = new SkyDrive();
        float angle=0;
        for (int i=0;i<100;i++) angle=motor.elevate(angle,95);
        check(angle==SkyRanger.MAX_ELEVATION,"Upper motor stop");
        for (int i=0;i<115;i++) angle=motor.elevate(angle,-20);
        check(angle==SkyRanger.MIN_ELEVATION,"Lower motor stop");
        check(flat.boxes().size() <= 19,"Compact hitbox count");
        var corner = new Vec3(0.70,4.46,2.75);
        check(radar.bounds.contains(corner) && !flat.overlaps(new AABB(corner,corner).inflate(0.015)),
                "Tree beside sloped radar housing");
        check(flat.overlaps(new AABB(radar.center,radar.center).inflate(0.03)),"Radar housing is solid");
        check(flat.boxes().stream().filter(b->b instanceof SkyContour).count()==11
                && flat.boxes().stream().filter(b->b instanceof SkyHull && b.part==BODY).count()==1,
                "Mesh hull and eleven rigid attachments");
        check(flat.boxes().stream().anyMatch(b->b.index==55 && b.center.z>3.9),"Rear hitch");
        for (int side:new int[]{-1,1}) {
            check(flat.boxes().stream().filter(b->b instanceof SkyTrack && b.center.x*side>1.3).count()==1,
                    "One continuous track on each side");
        }
        check(!flat.overlaps(new AABB(-0.15,0.04,-0.15,0.15,0.31,0.15)),"Space under belly");
        check(flat.boxes().stream().filter(b->b.part==BARREL).allMatch(b->b instanceof SkyContour),
                "Barrel sections follow model taper");
        check(!radar.contains(corner) && radar.pick(corner,corner.add(0,0.2,0))==null,
                "Ray passes through cutaway");
        check(radar.contact(new AABB(corner,corner).inflate(0.015),Vec3.ZERO,new Vec3(0,-0.1,0))==1,
                "Player clears scanner corner");
        var nearTrunk = new AABB(1.8,1.1,0,2.8,2.1,1);
        var forward = new SkyArmor(new Vec3(0,0.0,0.1),new Quaternionf(),0,0,(side,z)->0);
        var away = new SkyArmor(new Vec3(-0.01,0.0,0),new Quaternionf(),0,0,(side,z)->0);
        var deeper = new SkyArmor(new Vec3(0.01,0.0,0),new Quaternionf(),0,0,(side,z)->0);
        check(flat.overlaps(nearTrunk) && !away.enters(nearTrunk,flat) && !forward.enters(nearTrunk,flat),
                "Can back out or slide along trunk");
        check(deeper.enters(nearTrunk,flat),"Cannot drive through trunk");
        for (Vec3 motion : java.util.List.of(Vec3.ZERO,new Vec3(.85,.08,0),new Vec3(-.48,-.16,.32))) {
            Vec3 carrier = new Vec3(-0.18,0,0.27), contact = new Vec3(18,4,97);
            var solution = SkyBallistics.solve(Vec3.ZERO,carrier,contact,motion);
            var aim = solution.aim().normalize();
            var hit = SkyBallistics.position(aim.scale(SkyBallistics.MUZZLE),
                    aim.scale(SkyBallistics.SPEED).add(carrier),solution.ticks());
            check(solution.inRange() && hit.distanceTo(contact.add(motion.scale(solution.ticks())))<0.001,
                    "Moving contact and moving chassis");
        }
        for (var targetPoint : java.util.List.of(new Vec3(0,0,1024),new Vec3(0,1024,0),new Vec3(-960,128,0))) {
            var solution=SkyBallistics.solve(Vec3.ZERO,Vec3.ZERO,targetPoint,Vec3.ZERO);
            var dir=solution.aim().normalize();
            var hitPoint=SkyBallistics.position(dir.scale(SkyBallistics.MUZZLE),dir.scale(SkyBallistics.SPEED),solution.ticks());
            check(solution.inRange() && hitPoint.distanceTo(targetPoint)<0.001,"Full range "+targetPoint);
        }
        check(!SkyBallistics.solve(Vec3.ZERO,Vec3.ZERO,new Vec3(0,0,1025),Vec3.ZERO).inRange(),"Range limit");
        check(Math.abs(SkyBallistics.limit(Vec3.ZERO,new Vec3(0,0,1021),new Vec3(2,1,1031)).length()-1024)<1e-6,
                "Final segment stops at the range boundary");
        var edge=new Vec3(0,0,1024);
        var clipped=SkyBallistics.limit(Vec3.ZERO,new Vec3(0,0,1014),edge);
        check(clipped!=edge && clipped.equals(edge),"Exact range tick triggers the airburst");
        var gap = new Vec3(1.65,3,0);
        check(flat.bounds().contains(gap) && !target.contains(gap),"Empty space above the wing");
        check(target.inflate(0.3).expandTowards(1,0,0).clip(gap.add(0,0,-6),gap.add(0,0,6)).isEmpty(),
                "Expanding the search area should not block a shot");
        check(flat.pick(new Vec3(3,0.25,0),new Vec3(-3,0.25,0)).box().index == 13,"Near track");
        check(flat.boxes().stream().noneMatch(b -> b.part == CONTACT),"Contact volumes are not armour");
        var mover = new AABB(2,0.6,-0.2,2.6,2,0.2);
        double stop = target.shape().collide(Direction.Axis.X,mover,-1);
        check(stop < 0 && stop > -0.55,"Side armour stops a player");
        // Bind pose faces -Z. The same sweep at the rear meets the turret.
        check(target.shape().collide(Direction.Axis.X,mover.move(0,2,-3),-1) == -1,"Free front corner");
        check(target.shape().collide(Direction.Axis.X,mover.move(0,2,3),-1) > -1,"Rear turret armour");

        var pivot = new Vec3(0,45.1,18.32).scale(1/16.0);
        var base = new Vec3(101,47,-303);
        var hull = new Quaternionf().rotationYXZ(0.78f,0.19f,-0.18f);
        var raised = new SkyArmor(base,hull,90,60,(side,z) -> side == 0 ? 3 : 0);
        var local = pivot.add(-19.6/16 - 4.15*0.5,4.15*Math.sin(Math.PI/3),0);
        var muzzle = base.add(OrientedBox.rotate(hull,local));
        var across = OrientedBox.rotate(hull,new Vec3(0,0,1));
        var hit = raised.pick(muzzle.add(across),muzzle.subtract(across));
        check(hit != null && hit.box().index == 49,"Elevated muzzle on a banked hull");
        check(raised.bounds().contains(hit.point()),"Broad phase contains muzzle");
        var track = raised.boxes().stream().filter(b -> b.index == 13).findFirst().orElseThrow();
        var rest = flat.boxes().stream().filter(b -> b.index == 13).findFirst().orElseThrow();
        check(track.center.distanceTo(base.add(OrientedBox.rotate(hull,rest.center))) < 1e-5,
                "Upper track mounts stay in hull space");
        var flexed = new SkyArmor(Vec3.ZERO,new Quaternionf(),0,0,(side,z)->side==0 && Math.abs(z)<1 ? 3 : 0);
        var shoe = new AABB(1.27,0.02,-0.04,1.44,0.11,0.04);
        check(flat.overlaps(shoe) && !flexed.overlaps(shoe) && flexed.overlaps(shoe.move(0,0,0.77)),
                "Only the raised wheel opens a gap below the belt");
        check(!flat.overlaps(new AABB(1.18,0.1,-3.52,1.32,0.31,-3.41)), "Taper under front sprocket");
        check(SkyArmor.stroke(0)==0 && SkyArmor.stroke(0.55f)>3 && SkyArmor.stroke(2)==0,"Recoil cycle");
        var recoil = new SkyArmor(Vec3.ZERO,new Quaternionf(),0,60,(side,z)->0,0,0,0,0,SkyArmor.stroke(0.55f));
        var still = new SkyArmor(Vec3.ZERO,new Quaternionf(),0,60,(side,z)->0);
        var end0 = still.boxes().stream().filter(b->b.index==49).findFirst().orElseThrow();
        var end1 = recoil.boxes().stream().filter(b->b.index==49).findFirst().orElseThrow();
        check(end1.center.subtract(end0.center).distanceTo(new Vec3(0,-Math.sqrt(3)*0.1,0.1))<1e-5,
                "Muzzle retracts along elevated bore");

        // Two parallel boxes whose world AABBs intersect, with an air gap along the short axis.
        var q = new Quaternionf().rotationY(0.7f);
        var half = new Vec3(0.1,0.1,1.5);
        var a = new OrientedBox(BODY,0,Vec3.ZERO,half,q);
        var b = new OrientedBox(BODY,1,OrientedBox.rotate(q,new Vec3(0.6,0,0)),half,q);
        check(a.bounds.intersects(b.bounds) && a.contact(b,Vec3.ZERO)==1,"Separating axis");
        check(Math.abs(a.contact(b,OrientedBox.rotate(q,new Vec3(1,0,0)))-0.4)<1e-5,"Swept OBB contact");
        System.out.println("SkyRanger OBB checks passed");
    }

    static int closedIndex(int role) { return role==1 ? 24 : role==2 ? 39 : 35; }
}
