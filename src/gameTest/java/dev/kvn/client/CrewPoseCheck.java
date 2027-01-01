package dev.kvn.client;

import dev.kvn.Pantsir;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Checks the same joint and lever transforms that are used to draw the cab. */
public final class CrewPoseCheck {
    public static void limbs() {
        for (boolean arm : new boolean[]{true,false}) {
            double link=arm ? 3.55 : 3.98;
            double end=arm ? 1.32 : 1.48;
            Vec3 tip=new Vec3(0,-.24,-1);
            for (int i=0;i<=240;i++) {
                double a=i*Math.PI/120;
                double radius=i/16.;
                var target=new Vec3(radius*Math.sin(a),-3,radius*Math.cos(a));
                var chain=SkyCrew.solve(Vec3.ZERO,target,tip,new Vec3(0,1,0),link,end,arm);
                check(chain.start().distanceTo(chain.bend()),link);
                check(chain.bend().distanceTo(chain.wrist()),link);
                check(chain.wrist().distanceTo(chain.end()),end);
                if (chain.start().length()>(arm ? .58001 : 0)) throw new AssertionError("Detached limb");
                if (target.subtract(tip.normalize().scale(end)).length()<2*link-.09)
                    check(chain.end().distanceTo(target),0);
            }
        }
    }

    public static void belts() {
        for (double front : new double[]{2.78,2.35,2.12}) {
            Vec3 seat=new Vec3(-11.42,32.25,-63.75);
            Vec3 neck=seat.add(0,7.1,.96);
            var stored=SkyCrew.belt(seat,neck,new Quaternionf(),front,0);
            if (stored.tongue().x>=seat.x-3 || stored.socket().x<=seat.x+3)
                throw new AssertionError("Belt anchors must clear both thighs");
            for (int i=0;i<=100;i++) {
                var belt=SkyCrew.belt(seat,neck.add(i*.039,-i*.017,0),new Quaternionf().rotateZ(-i*.005f),front,i/100.);
                check(belt.socket().distanceTo(stored.socket()),0);
                check(belt.base().distanceTo(stored.base()),0);
                if (i>=91) {
                    var offset=belt.tongue().subtract(belt.socket());
                    check(offset.x,-.23);
                    check(offset.z,-.08);
                    if (i==100) check(offset.y,.32);
                }
            }
        }
    }

    public static void levers(Pantsir truck) {
        var start=PantsirModel.controls(truck,0);
        float previous=start.brake().x;
        for (int i=1;i<=4;i++) {
            float t=i*.25f;
            var pose=PantsirModel.controls(truck,t);
            if (pose.pulling()>0 && pose.shifting()>0) throw new AssertionError("Both levers in hand");
            float x=pose.brake().x;
            if ((x-previous)*(truck.leverRaised() ? 1 : -1)<-1e-6)
                throw new AssertionError("Parking lever reversed");
            if (truck.brakeProgress(t)>=1) {
                var rest=new Quaternionf().rotationX(truck.leverRaised() ? (float)Math.toRadians(34) : 0);
                check(pose.brake().dot(rest),1);
            }
            previous=x;
        }
    }

    private static void check(double actual,double expected) {
        if (!(Math.abs(actual-expected)<1e-5)) throw new AssertionError(actual+" != "+expected);
    }
}
