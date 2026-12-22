package dev.kvn;

import org.joml.Matrix3d;
import org.joml.Vector3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;

final class PantsirProfile {
    static final double G=9.81, DT=0.01;
    // QMP wheel pivots, expressed in metres in the mesh frame.
    static final double HALF_TRACK=17.6/16, RADIUS=11.3/16, HALF_WIDTH=0.495/2;
    static final double[] Z={-62.5/16,-22.5/16,40./16,64.5/16};
    static final double REAR=(Z[2]+Z[3])*0.5;

    private final Properties data=new Properties();
    final double mass, power, traction, top, reverse, steering;
    final double sag, bump, rebound, stop, stabilizer, equalizer;
    final double restitution, grip, loose, ice, friction;
    final double[] spring=new double[4], damper=new double[4];
    final Vector3d com=new Vector3d();
    final Matrix3d inverse=new Matrix3d();

    PantsirProfile() {
        try (var stream=PantsirProfile.class.getResourceAsStream("/kvn/pantsir_s1.properties")) {
            data.load(stream);
            var override=Path.of("config","kvn-pantsir_s1.properties");
            if (Files.isRegularFile(override)) try (var custom=Files.newInputStream(override)) {
                data.load(custom);
            }
        } catch (IOException e) { throw new IllegalStateException("Pantsir profile",e); }
        String[] names={"frame","engine","runningGear","cabin","turret","equipment"};
        double[][] parts=new double[names.length][];
        double total=0;
        for (int i=0;i<names.length;i++) {
            var p=Arrays.stream(data.getProperty(names[i]).trim().split("\\s+"))
                    .mapToDouble(Double::parseDouble).toArray();
            if (p.length!=6 || !Arrays.stream(p).allMatch(Double::isFinite)
                    || p[0]<=0 || p[3]<=0 || p[4]<=0 || p[5]<=0)
                throw new IllegalArgumentException(names[i]);
            parts[i]=p;
            total+=p[0];
            com.add(0,p[0]*p[1],p[0]*p[2]);
        }
        mass=total;
        com.div(mass);
        // Parallel-axis theorem. A common vertical trim of all assemblies
        // changes the height over the road without changing internal inertia.
        double xx=0,yy=0,zz=0,yz=0;
        for (var p:parts) {
            double m=p[0],y=p[1]-com.y,z=p[2]-com.z,w=p[3],h=p[4],l=p[5];
            xx+=m*((h*h+l*l)/12+y*y+z*z);
            yy+=m*((w*w+l*l)/12+z*z);
            zz+=m*((w*w+h*h)/12+y*y);
            yz-=m*y*z;
        }
        inverse.set(xx,0,0,0,yy,yz,0,yz,zz).invert();
        com.y=value("comHeight");
        power=1000*value("powerKW");
        traction=value("torqueNm")*value("lowGearRatio")/RADIUS;
        top=value("speedKmh")/3.6;
        reverse=value("reverseKmh")/3.6;
        steering=Math.tan(Math.toRadians(value("steeringDegrees")))/(REAR-Z[0]);
        sag=value("sag");
        bump=value("bumpTravel");
        rebound=value("reboundRatio");
        stop=value("bumpRate");
        stabilizer=value("antiRoll");
        equalizer=value("equalizer");
        restitution=value("restitution");
        grip=value("grip");
        loose=value("looseGrip");
        ice=value("iceGrip");
        friction=value("hullFriction");
        if (sag>0.25 || bump>0.30 || restitution>1 || equalizer>0.5 || !(steering>0 && steering<0.3))
            throw new IllegalArgumentException("Invalid Pantsir suspension, restitution or steering");
        // Balance axle loads about the measured longitudinal COM.
        double mean=Arrays.stream(Z).average().orElseThrow();
        double sum=Arrays.stream(Z).map(z->(z-mean)*(z-mean)).sum();
        for (int i=0;i<4;i++) {
            double load=mass*0.5*(0.25+(com.z-mean)*(Z[i]-mean)/sum);
            if (load<=0) throw new IllegalArgumentException("Pantsir COM outside support");
            spring[i]=load*G/sag;
            damper[i]=2*value("damping")*Math.sqrt(spring[i]*load);
        }
    }

    private double value(String name) {
        double v=Double.parseDouble(data.getProperty(name));
        if (!(v>0 && Double.isFinite(v))) throw new IllegalArgumentException(name);
        return v;
    }
}
