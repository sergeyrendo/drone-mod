package dev.kvn;

import java.util.Arrays;

/** Standalone simulation, no Minecraft or Forge bootstrap required. */
public final class SkySuspensionTest {
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void run(SkyChassis b,double[] floor,int steps,int throttle,int steer) {
        for (int j=0;j<steps;j++) b.advance(floor,null,throttle,steer,0,0,0,0);
    }

    // Render samples are read-only interpolations between complete server ticks.
    private static double[] replay(int fps,double speed,boolean oneSide,boolean diagonal) {
        var b=new SkyChassis();
        b.place(0,0,-6,0,0,0);
        b.velocity.set(0,0,speed);
        Arrays.fill(b.belt,speed);
        b.axes();
        var surface=new double[18];
        var last=new org.joml.Quaterniond();
        var frame=new org.joml.Quaterniond();
        double roll=0,pitch=0;
        int lost=0,settled=0,contact=-1,frames=0;
        boolean riding=true;
        for (int tick=0;tick<420;tick++) {
            last.set(b.rotation);
            for (int sub=0;sub<SkyProfile.STEPS;sub++) {
                int t=tick*SkyProfile.STEPS+sub;
                for (int i=0;i<18;i++) {
                    double x=i<9 ? SkyProfile.GAUGE : -SkyProfile.GAUGE;
                    double z=b.origin.z+b.forward.z*SkySuspension.forward(i%9)+b.right.z*x;
                    double gap=Math.max(0,Math.abs(z+(diagonal?x:0))-0.5);
                    surface[i]=oneSide && i>=9 ? 0 : Math.max(0,SkySuspension.edgeHeight(.5,gap));
                    if (surface[i]>0 && contact<0) contact=t;
                }
                run(b,surface,1,t<100?1:0,0);
                if (!b.grounded && riding) lost++;
                riding=b.grounded;
                roll=Math.max(roll,Math.abs(b.angles.z));
                pitch=Math.max(pitch,Math.abs(b.angles.x));
                if (b.velocity.length()+b.omega.length()>.03) settled=t+1;
            }
            while (frames*20<(tick+1)*fps) {
                double alpha=frames*20./fps-tick;
                frame.set(last).slerp(b.rotation,alpha);
                require(frame.isFinite() && Math.abs(frame.lengthSquared()-1)<1e-5,"Render pose");
                frames++;
            }
        }
        require(contact>=0 && settled<2100 && b.up.y>.99,"Unstable pass");
        System.out.printf(java.util.Locale.ROOT,
                "Run fps=%d initial=%.1f side=%b diag=%b touch=%.2f roll=%.2f pitch=%.2f detach=%d stop=%.2f end=%.3f%n",
                fps,speed,oneSide,diagonal,contact*.01,Math.toDegrees(roll),Math.toDegrees(pitch),lost,settled*.01,b.origin.z);
        return new double[]{b.origin.x,b.origin.y,b.origin.z,roll,pitch,lost,settled,contact};
    }

    private static double cliff(double initial,boolean diagonal) {
        var b=new SkyChassis();
        b.place(0,0,-4,0,0,0);
        b.velocity.z=initial;
        b.axes();
        Arrays.fill(b.belt,initial);
        double[] ground=new double[18];
        int front=-1;
        for (int step=0;step<350;step++) {
            for (int i=0;i<18;i++) {
                double x=i<9?SkyProfile.GAUGE:-SkyProfile.GAUGE;
                double z=b.origin.z+b.forward.z*SkySuspension.forward(i%9)+x*b.right.z;
                ground[i]=z+(diagonal?x:0)>0?Double.NEGATIVE_INFINITY:0;
            }
            run(b,ground,1,1,0);
            if (front<0 && b.load[1]==0 && b.load[7]>0) front=step;
            if (!b.grounded) {
                double pitch=b.angles.x;
                System.out.printf(java.util.Locale.ROOT,"Cliff v=%.1f diagonal=%b front=%.2f detach=%.2f pitch=%.2f roll=%.2f%n",
                        initial,diagonal,front*.01,step*.01,Math.toDegrees(pitch),Math.toDegrees(b.angles.z));
                require(front>=0 && front<step && pitch<0,"Supports release nose first");
                var angular=new org.joml.Vector3d(b.momentum);
                var com=new org.joml.Vector3d(b.center).fma(0.5,b.velocity).add(0,-SkyProfile.G/8,0);
                Arrays.fill(ground,Double.NEGATIVE_INFINITY);
                run(b,ground,50,-1,1);
                require(b.momentum.equals(angular) && com.distance(b.center)<1e-8,"Ballistic COM");
                return pitch;
            }
        }
        throw new AssertionError("Cliff exit");
    }

    private static void collision() {
        var a=new SkyChassis();
        var b=new SkyChassis();
        a.place(0,0,0,0,0,0);
        b.place(0,0,7.7,0,0,0);
        a.velocity.z=8;
        a.collide(b,new org.joml.Vector3d(.7,1,3.85),new org.joml.Vector3d(0,0,-1));
        require(Math.abs(a.velocity.z+b.velocity.z-8)<1e-8 && b.velocity.z>0,"Equal impulses");
        require(a.momentum.y*b.momentum.y<0,"Off-centre impulse");
    }

    // Hold the steering for three seconds, then let the belts straighten.
    private record Corner(double peak,double after,double slide,double yaw) {}

    private static Corner corner(double speed,int direction,double grip) {
        var b=new SkyChassis();
        b.place(0,0,0,0,0,0);
        b.velocity.z=speed;
        Arrays.fill(b.belt,speed);
        b.axes();
        var flat=new double[18];
        var mu=new double[18];
        Arrays.fill(mu,grip);
        int throttle=speed<0 ? -1 : speed==0 ? 0 : 1;
        double peak=0,after=0,slide=0,yaw=0,bank=0;
        for (int step=0;step<500;step++) {
            b.advance(flat,mu,throttle,step<300 ? direction : 0,0,0,0,0);
            double lateral=Math.abs(b.velocity.x*b.forward.z-b.velocity.z*b.forward.x)
                    /Math.hypot(b.forward.x,b.forward.z);
            peak=Math.max(peak,lateral);
            bank=Math.max(bank,Math.abs(b.angles.z));
            if (step<300) yaw+=direction*b.turn*SkyProfile.DT;
            else slide+=lateral*SkyProfile.DT;
            if (step==349) after=lateral;
        }
        System.out.printf(java.util.Locale.ROOT,
                "Steer %.2f dir=%d mu=%.2f yaw=%.2f peak=%.3f after=%.3f slide=%.3f bank=%.2f final=%.2f%n",
                speed,direction,grip,Math.toDegrees(yaw),peak,after,slide,Math.toDegrees(bank),b.groundSpeed);
        require(bank<.12 && b.grounded,"Unstable turn");
        if (speed==0) require(Math.abs(b.groundSpeed)<.05 && yaw>1,"Pivot must not creep");
        if (speed==SkyChassis.P.top && grip==SkyChassis.P.grip)
            require(b.groundSpeed>speed-.2,"Anti-slide must not brake the vehicle");
        return new Corner(peak,after,slide,yaw);
    }

    private static void steering() {
        var p=SkyChassis.P;
        for (double v:new double[]{p.top,8,-p.reverse,0}) {
            Corner left=corner(v,-1,p.grip), right=corner(v,1,p.grip);
            for (var turn:new Corner[]{left,right}) {
                require(turn.peak<.40 && turn.after<.12 && turn.slide<.16,"Excessive lateral drift "+turn);
                require(turn.yaw>.5,"Unresponsive steering "+turn);
            }
            require(Math.abs(left.yaw-right.yaw)<.01,"Asymmetric steering");
        }
        var loose=corner(p.top,1,p.loose);
        var ice=corner(p.top,1,p.ice);
        require(loose.peak<.65 && loose.slide<.3,"Loose surface skid");
        require(ice.yaw>0 && ice.yaw<loose.yaw && ice.peak<1,"Uncontrolled ice turn");
    }

    private static void parkingBrake() {
        var p=SkyChassis.P;
        var b=new SkyChassis();
        b.place(0,0,0,0,0,0);
        b.velocity.z=p.top;
        b.axes();
        Arrays.fill(b.belt,p.top);
        b.parked=true;
        var floor=new double[18];
        int t=0;
        while (b.groundSpeed>.1 && t++<450) run(b,floor,1,1,1);
        System.out.printf(java.util.Locale.ROOT,"Parking stop t=%.2f distance=%.2f%n",t*.01,b.center.z);
        require(t>150 && t<350 && b.belt[0]==0 && b.belt[1]==0,"Both tracks lock under braking");
        run(b,floor,200,1,-1);
        require(Math.abs(b.groundSpeed)<.01 && Math.abs(b.turn)<.01,"Engine driving against brake");
        b.parked=false;
        run(b,floor,100,1,0);
        require(b.groundSpeed>1,"Cannot release brake");
        b.parked=true;
        Arrays.fill(floor,Double.NEGATIVE_INFINITY);
        double speed=b.velocity.z;
        run(b,floor,50,-1,-1);
        require(b.velocity.z==speed,"Parking brake interfered with free fall");
    }

    public static void main(String[] args) {
        steering();
        parkingBrake();
        var drive = new SkyDrive();
        float angle = 179;
        for (int i=0;i<50;i++) {
            float next = drive.traverse(angle,-132);
            double change = Math.IEEEremainder(next-angle,360);
            require(change>=-0.001 && change<=1.801,"Short arc and traverse speed");
            angle = next;
        }
        require(Math.abs(angle+132)<0.001,"Turret settles on target");
        float yaw = 170;
        for (int tick=1;tick<100;tick++) {
            float desired = (float)Math.IEEEremainder(170+tick*0.65,360);
            drive.follow(true,desired,0);
            yaw = drive.traverse(yaw,desired);
            if (tick>45) require(Math.abs(Math.IEEEremainder(yaw-desired,360))<0.02,"Tracking lag");
        }
        drive.parkTurret();
        double turn = Math.toRadians(3);
        double a = SkySuspension.travel(0, turn, 0);
        double opposite = SkySuspension.travel(0, turn, 1);
        require(a == -opposite && a < 0, "Pivot turn must counter-rotate the belts");
        require(SkySuspension.travel(0.3, turn, 0) < SkySuspension.travel(0.3, turn, 1),
                "Inside belt must be slower");
        require(SkySuspension.travel(-0.3, 0, 0) == -0.3, "Reverse");

        var p=SkyChassis.P;
        require(p.mass==38000 && p.power==610000 && p.c[3]>p.c[4] && p.c[6]>p.c[5],"V5.3 assembly");
        var flat=new double[18];
        var b=new SkyChassis();
        b.place(0,0,0,0,0,0);
        run(b,flat,300,0,0);
        require(b.grounded && b.origin.length()<1e-8 && Math.abs(b.total-p.mass*9.81)<0.001,"Static reactions");
        System.out.printf("COM %s load %.2f N%n",b.center,b.total);
        double[] hole=flat.clone();
        hole[4]=Double.NEGATIVE_INFINITY;
        run(b,hole,1,0,0);
        require(b.load[4]==0 && b.stroke[4]>-0.04,"Bridge an unloaded station");
        double[] empty=new double[18];
        Arrays.fill(empty,Double.NEGATIVE_INFINITY);
        for (double tilt:new double[]{0,0.20,-0.20}) {
            b=new SkyChassis();
            b.place(0,3+p.sag+Math.sin(Math.abs(tilt))*SkyProfile.GAUGE,0,0,0,tilt);
            int i=0;
            while (!b.grounded && i++<100) {
                double v=b.velocity.y;
                run(b,flat,1,0,0);
                if (b.grounded) {
                    System.out.printf("First hit %.2f s %.3f m/s bank %.1f%n",(i-1)*.01,-v,Math.toDegrees(tilt));
                    require(i==80 && Math.abs(v+7.67)<0.1,"Free fall");
                    int lower=tilt>0 ? 13 : 4;
                    require(tilt==0 || b.load[17-lower]==0 && b.load[lower]>0,"First load on lower side");
                } else require(b.velocity.x==0 && b.velocity.z==0 && b.momentum.length()==0,"No air control");
            }
            require(b.grounded,"Drop made contact");
            run(b,flat,450,0,0);
            System.out.println("Landing pose "+b.origin+" up="+b.up+" velocity="+b.velocity);
            require(Math.abs(b.origin.y)<0.001 && b.up.y>0.999 && b.velocity.length()<0.001,"Damped landing");
        }
        b=new SkyChassis();
        b.place(0,0,0,0,0,0);
        run(b,flat,50,1,0);
        require(b.groundSpeed>0 && b.groundSpeed<1.6,"Heavy acceleration");
        run(b,flat,1800,1,0);
        require(Math.abs(b.groundSpeed-p.top)<0.01,"Top speed "+b.groundSpeed);
        run(b,flat,100,-1,0);
        require(b.groundSpeed>0 && b.groundSpeed<p.top-3 && b.angles.x<0,"Braking");
        run(b,flat,550,-1,0);
        require(b.groundSpeed< -1,"Reverse");
        b=new SkyChassis();
        b.place(0,0,0,0,0,0);
        run(b,flat,200,0,1);
        require(b.turn>0.1 && b.belt[0]<0 && b.belt[1]>0,"Pivot");
        var angular=new org.joml.Vector3d(b.momentum);
        run(b,empty,100,-1,-1);
        require(b.momentum.equals(angular),"Airborne angular momentum");
        for (double height : new double[]{0.5,1}) for (int dir : new int[]{-1,1}) {
            b=new SkyChassis();
            b.place(0,0,0,0,0,0);
            var floor=flat.clone();
            for (int tick=0;tick<1150;tick++) {
                double z=dir*(Math.min(tick,650)*0.02-6.5);
                for (int j=0;j<18;j++) {
                    double gap=SkySuspension.gap(0,z+SkySuspension.forward(j%9),0.5,0.5,0,dir);
                    floor[j]=Math.max(0,SkySuspension.edgeHeight(height,gap));
                }
                double before=b.origin.y;
                run(b,floor,1,0,0);
                require(Math.abs(b.origin.y-before)<0.10,"No step teleport");
                for (int j=1;j<7;j++) require(Math.abs(b.stroke[j]-b.stroke[j+1])<=0.215001,"Belt tension");
            }
            require(Math.abs(b.origin.y)+Math.abs(b.angles.x)<0.001,"Settled after step");
        }
        require(SkySuspension.gap(1,0,.5,.5,0,1)==Double.POSITIVE_INFINITY,"Skip block beside belt");
        double diagonal = Math.sqrt(.5);
        require(Math.abs(SkySuspension.gap(1,1,.5,.5,diagonal,diagonal)-diagonal)<1e-5,"Diagonal corner");
        for (double v:new double[]{2,10}) {
            replay(60,v,false,false);
            double[] reference=replay(30,v,true,false);
            require(reference[3]>0.02,"No side roll");
            for (int fps:new int[]{60,144})
                require(Arrays.equals(reference,replay(fps,v,true,false)),"Server state depends on frame rate");
            replay(60,v,false,true);
        }
        double slow=cliff(2,false),fast=cliff(10,false);
        require(slow<fast,"Slow edge must rotate further");
        cliff(6,true);
        collision();
        var ice=new double[18];
        Arrays.fill(ice,p.ice);
        b=new SkyChassis();
        b.place(0,0,0,0,0,0);
        b.velocity.z=10;
        b.axes();
        Arrays.fill(b.belt,10);
        for (int i=0;i<95;i++) b.advance(flat,ice,-1,0,0,0,0,0);
        require(b.belt[0]==0 && b.belt[1]==0 && b.groundSpeed>8.8,"Brake lock and sliding on ice");
        b=new SkyChassis();
        b.place(0,0,0,0,0,0);
        for (int i=0;i<18;i++) flat[i]=(i<9?.15:-.15)*SkyProfile.GAUGE;
        run(b,flat,400,0,0);
        // The high COM shifts the load downhill, compressing that side a little further.
        double bank=.15/(1-p.com.y*p.sag/(SkyProfile.GAUGE*SkyProfile.GAUGE));
        System.out.printf("Cross slope bank=%.4f v=%.5f%n",b.right.y,b.velocity.length());
        require(Math.abs(b.right.y-bank)<.005 && b.velocity.length()<.01,"Cross slope "+b.right.y+" "+b.velocity);
        System.out.println("SkyRanger suspension checks passed");
    }
}
