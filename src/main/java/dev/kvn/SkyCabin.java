package dev.kvn;

import net.minecraft.util.Mth;

/** Interpolated pose shared by the controls, crew and seat camera. */
public final class SkyCabin {
    private final int[] riders={-1,-1,-1};
    private final int[] age=new int[3];
    private final float[] belt=new float[3], oldBelt=new float[3];
    private float horizontal,vertical,oldHorizontal,oldVertical;
    private float wheelRate,wheel,gas,brake,oldWheel,oldGas,oldBrake;

    static byte input(int steer,int throttle,double speed) {
        int pedal=throttle==0 ? 0 : speed*throttle<0 ? 8 : 4;
        return (byte)((steer<0 ? 1 : steer>0 ? 2 : 0)|pedal);
    }

    void tick(byte input,int driver,int gunner,int commander) {
        seat(0,driver);
        seat(1,gunner);
        seat(2,commander);
        oldWheel=wheel;
        oldGas=gas;
        oldBrake=brake;
        float target=(input&1)!=0 ? 1 : (input&2)!=0 ? -1 : 0;
        wheelRate=wheelRate*0.43f+(target-wheel)*0.19f;
        wheel=Mth.clamp(wheel+wheelRate,-1,1);
        gas=Mth.approach(gas,(input&4)!=0 ? 1 : 0,0.14f);
        brake=Mth.approach(brake,(input&8)!=0 ? 1 : 0,0.20f);
    }

    void belts(int mask) {
        for (int i=0;i<3;i++) {
            float target=riders[i]>=0 && (mask&(2<<i))!=0 ? 1 : 0;
            // Never inherit the previous occupant's hand pose on a seat change.
            if (age[i]==1) belt[i]=target;
            oldBelt[i]=belt[i];
            belt[i]=Mth.approach(belt[i],target,target==1 ? 1f/28 : 1f/20);
        }
    }

    public float belt(int role,float partial) {
        return Mth.lerp(partial,oldBelt[role-1],belt[role-1]);
    }

    void turret(float yawDelta,float liftDelta) {
        oldHorizontal=horizontal;
        oldVertical=vertical;
        horizontal=Mth.lerp(0.39f,horizontal,Mth.clamp(yawDelta/1.8f,-1,1));
        vertical=Mth.lerp(0.39f,vertical,Mth.clamp(liftDelta/1.6f,-1,1));
    }

    public float stick(boolean driver,boolean right,float partial) {
        float travel=right ? Mth.lerp(partial,oldHorizontal,horizontal)
                : -Mth.lerp(partial,oldVertical,vertical);
        return travel*(driver ? 15 : 18);
    }

    private void seat(int index,int id) {
        age[index]=riders[index]==id ? Math.min(11,age[index]+1) : 1;
        riders[index]=id;
    }

    private static float ease(float x) { return x*x*(3-2*x); }

    public float seated(int role,float partial) {
        if (role<1 || role>3 || riders[role-1]<0) return 1;
        return ease(Math.min(1,(age[role-1]-1+partial)*0.1f));
    }

    public float yoke(float partial) {
        float v=Mth.lerp(partial,oldWheel,wheel);
        return 19*v*(1.5f-0.5f*v*v);
    }

    public float pedal(boolean right,float partial) {
        // Full press angles in the model's driver_pedals animation.
        return right ? -19*ease(Mth.lerp(partial,oldGas,gas)) : -15*ease(Mth.lerp(partial,oldBrake,brake));
    }
}
