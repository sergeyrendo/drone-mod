package dev.kvn;

import org.joml.Matrix3d;
import org.joml.Vector3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;

/** Server-side tuning. Inertia includes the parallel-axis terms of each assembly. */
final class SkyProfile {
    static final double G=9.81, DT=0.01;
    static final int STEPS=5;
    static final double GAUGE=21.8/16, PITCH=12.4/16;
    private final Properties data=new Properties();
    final Vector3d com=new Vector3d();
    final Matrix3d inverse=new Matrix3d();
    final double mass, power, top, reverse, sag, bump, rebound, stop, restitution, grip, loose, ice, friction;
    final double[] k=new double[9], c=new double[9];

    SkyProfile() {
        try (var resource=SkyProfile.class.getResourceAsStream("/kvn/skyranger35.properties")) {
            data.load(resource);
            var override=Path.of("config","kvn-skyranger35.properties");
            if (Files.isRegularFile(override)) try (var stream=Files.newInputStream(override)) {
                data.load(stream);
            }
        } catch (IOException ex) { throw new IllegalStateException("SkyRanger profile",ex); }
        var parts=new String[]{"frame","engine","runningGear","cabin","turret","equipment"};
        double sum=0;
        for (var name:parts) {
            var a=part(name);
            sum+=a[0];
            com.add(0,a[0]*a[1],a[0]*a[2]);
        }
        mass=sum;
        com.div(mass);
        double xx=0,yy=0,zz=0,yz=0;
        for (var name:parts) {
            var a=part(name);
            double m=a[0],y=a[1]-com.y,z=a[2]-com.z,w=a[3],h=a[4],l=a[5];
            xx+=m*((h*h+l*l)/12+y*y+z*z);
            yy+=m*((w*w+l*l)/12+z*z);
            zz+=m*((w*w+h*h)/12+y*y);
            yz-=m*y*z;
        }
        inverse.set(xx,0,0,0,yy,yz,0,yz,zz).invert();
        power=value("powerKW")*1000;
        top=value("speedKmh")/3.6;
        reverse=value("reverseKmh")/3.6;
        sag=value("sag");
        bump=value("bumpTravel");
        rebound=value("reboundRatio");
        stop=value("bumpRate");
        restitution=value("restitution");
        grip=value("grip");
        loose=value("looseGrip");
        ice=value("iceGrip");
        friction=value("hullFriction");
        if (sag>0.33 || bump>0.33 || restitution>1 || Math.abs(com.z)>=4*PITCH/3)
            throw new IllegalArgumentException("Invalid SkyRanger stroke, restitution or mass distribution");
        // Seven equal base loads plus a linear trim. Sum of squares of -3..3 is 28.
        for (int i=1;i<=7;i++) {
            double sprung=mass*0.5*(1./7+com.z*(i-4)/(28*PITCH));
            k[i]=sprung*G/sag;
            c[i]=2*value(i==4||i==5 ? "middleDamping" : "damping")*Math.sqrt(k[i]*sprung);
        }
    }

    private double value(String key) {
        double v=Double.parseDouble(data.getProperty(key));
        if (!(v>0 && Double.isFinite(v))) throw new IllegalArgumentException(key);
        return v;
    }

    private double[] part(String key) {
        var a=Arrays.stream(data.getProperty(key).trim().split("\\s+")).mapToDouble(Double::parseDouble).toArray();
        if (a.length!=6 || !Arrays.stream(a).allMatch(Double::isFinite) || a[0]<=0 || a[3]<=0 || a[4]<=0 || a[5]<=0)
            throw new IllegalArgumentException(key);
        return a;
    }
}
