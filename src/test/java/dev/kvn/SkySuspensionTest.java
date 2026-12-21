package dev.kvn;

import java.util.Arrays;

/** Standalone simulation, no Minecraft or Forge bootstrap required. */
public final class SkySuspensionTest {
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        var drive = new SkyDrive();
        for (int i=0; i<20; i++) drive.step(1,1,0,true);
        require(drive.speed>0 && drive.speed<0.15,"Heavy acceleration");
        require(drive.turn>0 && drive.turn<=1.55,"Reduced steering speed");
        double speed = drive.speed;
        drive.step(-1,0,0,true);
        require(drive.speed>0 && drive.speed<speed && drive.turn>0,"Brake before reversing");
        for(int i=0;i<35;i++) drive.step(-1,0,0,true);
        require(drive.speed<0 && drive.turn==0,"Reverse under power");
        double reverse = drive.speed;
        drive.step(1,1,0,false);
        require(drive.speed==reverse && drive.turn==0,"No traction in mid-air");
        var boat = new SkyDrive();
        boat.speed=62.0/72;
        boat.step(1,0,0,false,1);
        require(boat.speed>0.6 && boat.speed<62.0/72,"Water entry retains momentum");
        for (int i=0;i<175;i++) boat.step(1,0,0,false,1);
        require(Math.abs(boat.speed-0.20)<0.001,"Cruising in deep water");
        for (int i=0;i<100;i++) boat.step(0,1,0,false,1);
        require(boat.speed==0 && boat.turn>0.8,"Pivot on the water");
        for (int i=0;i<100;i++) boat.step(-1,0,0,false,1);
        require(boat.speed < -0.11 && boat.turn==0,"Reverse in deep water");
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
        double b = SkySuspension.travel(0, turn, 1);
        require(a == -b && a < 0, "Pivot turn must counter-rotate the belts");
        require(SkySuspension.travel(0.3, turn, 0) < SkySuspension.travel(0.3, turn, 1),
                "Inside belt must be slower");
        require(SkySuspension.travel(-0.3, 0, 0) == -0.3, "Reverse");

        SkySuspension s = new SkySuspension();
        double y = 0;
        for (int i=0; i<60; i++) y = s.step(y,0,0);
        require(s.grounded && y == 0 && s.pitch == 0 && s.roll == 0, "Level ground");
        s.floor[1] = 0.5;
        for (int i=0; i<8; i++) y = s.step(y,0,0);
        require(s.pitch > 0 && s.roll > 0, "Front right obstacle must raise that corner");
        require(s.compression[1] > s.compression[10], "Independent suspension");
        Arrays.fill(s.floor,0);
        for (int i=0; i<90; i++) y = s.step(y,0,0);
        require(Math.abs(y)+Math.abs(s.pitch)+Math.abs(s.roll)<0.001, "Damped return to rest");

        for (int i=0; i<90; i++) {
            for (int j=0; j<18; j++) s.floor[j] = 0.2*SkySuspension.forward(j%9);
            y = s.step(y,0,0);
        }
        require(Math.abs(Math.sin(s.pitch)-0.2)<0.01 && Math.abs(s.roll)<0.001, "Longitudinal slope");
        Arrays.fill(s.floor,Double.NEGATIVE_INFINITY);
        double start = y;
        for (int i=0; i<6; i++) y = s.step(y,0,0);
        require(!s.grounded && y < start-1, "Airborne motion");
        Arrays.fill(s.floor,-3);
        for (int i=0; i<100; i++) {
            y = s.step(y,0,0);
            for (double compression : s.compression) require(Math.abs(compression)<=SkySuspension.TRAVEL, "Stroke");
        }
        require(s.grounded && Math.abs(y+3)<0.001, "Landing");
        for (double height : new double[]{0.5,1}) {
            for (int dir : new int[]{-1,1}) {
                s = new SkySuspension();
                y = 0;
                for (int tick=0;tick<230;tick++) {
                    double z = dir*(Math.min(tick,130)*0.1-6.5);
                    for (int j=0;j<18;j++) {
                        double gap = SkySuspension.gap(0,z+SkySuspension.forward(j%9),0.5,0.5,0,dir);
                        s.floor[j] = Math.max(0,SkySuspension.edgeHeight(height,gap));
                    }
                    double before = y;
                    y = s.step(y,0,0);
                    require(Math.abs(y-before)<0.20,"No step teleport");
                    for (int j=1;j<7;j++) {
                        require(Math.abs(s.compression[j]-s.compression[j+1])<=SkySuspension.BELT_DROP+1e-6,
                                "Adjacent shoes bridge the step");
                    }
                }
                require(Math.abs(y)+Math.abs(s.pitch)<0.001, "Chassis settles after a step");
                for (double h : s.compression) require(Math.abs(h)<1e-3,"Belt returns to rest");
            }
        }
        require(SkySuspension.gap(1,0,.5,.5,0,1)==Double.POSITIVE_INFINITY,"Skip block beside belt");
        double diagonal = Math.sqrt(.5);
        require(Math.abs(SkySuspension.gap(1,1,.5,.5,diagonal,diagonal)-diagonal)<1e-5,"Diagonal corner");
        System.out.println("SkyRanger suspension checks passed");
    }
}
