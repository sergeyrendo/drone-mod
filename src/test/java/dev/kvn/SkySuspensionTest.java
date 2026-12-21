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

    public static void main(String[] args) {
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
        for (double tilt:new double[]{0,0.20}) {
            b=new SkyChassis();
            b.place(0,3+p.sag+Math.sin(tilt)*SkyProfile.GAUGE,0,0,0,tilt);
            int i=0;
            while (!b.grounded && i++<100) {
                double v=b.velocity.y;
                run(b,flat,1,1,1);
                if (b.grounded) {
                    System.out.printf("First hit %.2f s %.3f m/s bank %.1f%n",(i-1)*.01,-v,Math.toDegrees(tilt));
                    require(i==80 && Math.abs(v+7.67)<0.1,"Free fall");
                    require(tilt==0 || b.load[4]==0 && b.load[13]>0,"First load on lower side");
                } else require(b.velocity.x==0 && b.velocity.z==0 && b.momentum.length()==0,"No air control");
            }
            require(b.grounded,"Drop made contact");
            run(b,flat,450,0,0);
            require(b.origin.y<0.001 && b.up.y>0.999 && b.velocity.length()<0.001,"Damped landing");
        }
        b=new SkyChassis();
        b.place(0,0,0,0,0,0);
        run(b,flat,50,1,0);
        require(b.groundSpeed>0 && b.groundSpeed<1.6,"Heavy acceleration");
        run(b,flat,1200,1,0);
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
        System.out.println("SkyRanger suspension checks passed");
    }
}
