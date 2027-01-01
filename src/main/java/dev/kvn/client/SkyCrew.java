package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.kvn.Pantsir;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.EnumSet;

/** Seated crew in the vehicle's model space. Joint coordinates are in model pixels. */
final class SkyCrew {
    private record Skin(ModelPart.Cube base,ModelPart.Cube outer,PlayerModelPart layer) {
        Skin(int u,int v,int u2,int v2,int w,int h,int depth,PlayerModelPart layer) {
            this(cube(u,v,w,h,depth,0),cube(u2,v2,w,h,depth,layer==PlayerModelPart.HAT ? 0.5f : 0.24f),layer);
        }
        private static ModelPart.Cube cube(int u,int v,int w,int h,int d,float pad) {
            return new ModelPart.Cube(u,v,-w/2f,0,-d/2f,w,h,d,pad,pad,pad,
                    false,64,64,EnumSet.allOf(Direction.class));
        }
    }
    private record Limb(int u,int v,int outerU,int outerV,PlayerModelPart layer) {}
    private static final Skin HEAD=new Skin(0,0,32,0,8,8,8,PlayerModelPart.HAT);
    private static final Skin BODY=new Skin(16,16,16,32,8,12,4,PlayerModelPart.JACKET);
    private static final Limb[] ARMS={
            new Limb(32,48,48,48,PlayerModelPart.LEFT_SLEEVE),
            new Limb(40,16,40,32,PlayerModelPart.RIGHT_SLEEVE)};
    private static final Limb[] LEGS={
            new Limb(16,48,0,48,PlayerModelPart.LEFT_PANTS_LEG),
            new Limb(0,16,0,32,PlayerModelPart.RIGHT_PANTS_LEG)};
    private final PoseStack pose;
    private final AbstractClientPlayer player;
    private final VertexConsumer out;
    private final MultiBufferSource buffers;
    private final int light;

    private SkyCrew(AbstractClientPlayer player,PoseStack pose,MultiBufferSource buffers,int light) {
        this.pose=pose;
        this.buffers=buffers;
        this.player=player;
        this.out=buffers.getBuffer(RenderType.entityCutoutNoCull(player.getSkin().texture()));
        this.light=light;
    }

    static void render(SkyRanger sky,float partial,PoseStack pose,MultiBufferSource buffers,int light) {
        render(sky,partial,pose,buffers,light,null);
    }

    static void render(SkyRanger sky,float partial,PoseStack pose,MultiBufferSource buffers,int light,
                       PantsirModel.Controls controls) {
        for (var rider:sky.getPassengers()) {
            if (!(rider instanceof AbstractClientPlayer player) || rider.isInvisible() || rider.isSpectator()) continue;
            int role=sky.seat(player);
            if (role<1) continue;
            if (!SkyRangerClient.inside(sky)) {
                if (sky instanceof Pantsir truck) {
                    if (role!=SkyRanger.DRIVER && truck.doorAngle(2,partial)==0 && truck.doorAngle(3,partial)==0)
                        continue;
                } else if (sky.hatchTime(role,partial)==0) continue;
            }
            pose.pushPose();
            if (role!=SkyRanger.DRIVER && sky instanceof Pantsir) {
                // The two console seats face the rear, fixed to the chassis.
                Vec3 seat=Pantsir.seatPoint(role);
                pose.translate(seat.x,0,seat.z);
                pose.mulPose(Axis.YP.rotationDegrees(180));
                pose.translate(-seat.x,0,-seat.z);
            } else if (role!=SkyRanger.DRIVER) {
                pose.translate(0,0,18.32);
                pose.mulPose(Axis.YP.rotationDegrees(sky.traverse(partial)));
                pose.translate(0,0,-18.32);
            }
            new SkyCrew(player,pose,buffers,light).sit(sky,role,partial,controls);
            pose.popPose();
        }
    }

    private void sit(SkyRanger sky,int role,float partial,PantsirModel.Controls controls) {
        var cabin=sky.cabin();
        boolean driver=role==SkyRanger.DRIVER;
        var seat=sky instanceof Pantsir ? Pantsir.seatPoint(role)
                : driver ? new Vec3(8.55,15,-21.05) : new Vec3(role==SkyRanger.GUNNER ? -11.72 : 11.72,29.65,20.45);
        double t=cabin.seated(role,partial), rise=(1-t)*(sky instanceof Pantsir ? 0.75 : 3.8);
        double x=seat.x, hip=seat.y+rise, z=seat.z-(1-t)*0.8;
        boolean inside=Minecraft.getInstance().player==player && SkyRangerClient.inside(sky);
        double phase=cabin.belt(role,partial);
        double grip=ramp(phase,0,0.27)-ramp(phase,0.81,1);
        double draw=ramp(phase,0.27,0.76);
        double reach=driver && controls!=null ? controls.reach()*t*(1-grip) : 0;
        double pull=driver && controls!=null ? controls.pulling()*t*(1-grip) : 0;
        // Sit on the front half of the cushion. The seat and the camera stay
        // fixed while the torso leans to operate the controls.
        boolean truckDriver=driver && sky instanceof Pantsir;
        double pelvis=driver ? (truckDriver ? 1.5 : 1.12)*t : 0;
        double forward=0.36*reach+0.58*pull;
        double drop=0.23*reach+1.52*pull;
        double shoulder=hip+(inside ? 6.46 : 6.77)-drop;
        double lean=(driver ? cabin.yoke(partial)*0.014 : 0)+0.86*reach+3.04*pull;
        double chest=truckDriver ? 1.43*t : driver ? 0.46*t : 0;
        // The in-cab eye is fixed above the seat. Keep the collar behind
        // the eye so it does not cover the lap when looking at the pedals.
        var neck=new Vec3(x+lean,hip+(inside ? 7.1 : 8.06)-drop,z+(inside ? .96 : -chest)-forward);
        var waist=new Vec3(x,hip,z-pelvis);
        var torso=new Quaternionf().rotationTo(0,-1,0,(float)(waist.x-neck.x),
                (float)(waist.y-neck.y),(float)(waist.z-neck.z));
        pose.pushPose();
        pose.translate(neck.x,neck.y,neck.z);
        pose.mulPose(torso);
        pose.scale(-11.04f,-16*(float)(neck.distanceTo(waist)+.12)/12,11.04f);
        draw(BODY);
        pose.popPose();
        if (!inside) {
            float heading=sky.seatHeading(role,partial);
            float yaw=Mth.wrapDegrees(player.getViewYRot(partial)-heading);
            pose.pushPose();
            pose.translate(neck.x,neck.y,neck.z);
            pose.mulPose(Axis.YP.rotationDegrees(-Mth.clamp(yaw,-66,66)));
            pose.mulPose(Axis.XP.rotationDegrees(-Mth.clamp(player.getViewXRot(partial),-28,32)));
            pose.translate(0,5.54,0);
            pose.scale(-11.2f,-11.2f,11.2f);
            draw(HEAD);
            pose.popPose();
        }
        // The receiver and both strap anchors belong to the seat. Only the
        // shoulder section follows the torso when the driver reaches sideways.
        var belt=belt(seat,neck,torso,truckDriver ? 2.78 : driver ? 2.35 : 2.12,draw);
        boolean slim=player.getSkin().model()==PlayerSkin.Model.SLIM;
        for (int i=0;i<2;i++) {
            int side=i==0 ? -1 : 1;
            var start=new Vec3(x+side*(slim ? 3.66 : 3.93)+lean,shoulder,z-chest-(inside ? .08 : .49)-forward);
            var leg=new Vec3(x+side*1.42,hip,z-pelvis);
            if (sky instanceof Pantsir truck) {
                var target=driver ? PantsirModel.hand(truck,side,partial,controls)
                        : new Vec3(x+side*2.7,35.55,z-8.35);
                var hand=new Vec3(x+side*3,hip+3,z-2).lerp(target,t);
                double turn=i==1 ? reach : 0;
                var wrist=hand.add(-0.8*turn,0.3+0.22*turn,1.12-0.62*turn);
                arm(i,slim,start,wrist,hand,belt.tongue,i==1 ? grip : 0,draw);
                var foot=driver ? PantsirModel.foot(truck,i==1,partial)
                        : new Vec3(x+side*1.98,28.4,z-7.2);
                foot=foot.add(0,rise*0.86,(1-t)*2.1);
                leg(i,leg,foot);
                continue;
            }
            // Keep the palm flat against the near face of each grip. The
            // forearm bends at the wrist instead of cutting through its cap.
            var pivot=SkyRangerModel.gripPivot(role,i);
            float stick=cabin.stick(driver,i==1,partial);
            var rotation=(i==1 ? Axis.ZP : Axis.XP).rotationDegrees(stick);
            if (driver) {
                var wheel=Axis.ZP.rotationDegrees(cabin.yoke(partial));
                var hub=new Vec3(8.55,16.43,-26.82);
                pivot=hub.add(new Vec3(wheel.transform(pivot.subtract(hub).toVector3f())));
                rotation=wheel.mul(rotation);
            }
            var handle=pivot.add(new Vec3(rotation.transform(new org.joml.Vector3f(0,driver ? 0.51f : 1.01f,
                    driver ? 0.86f : 0.915f))));
            var hand=new Vec3(x+side*3,hip+3,z-2).lerp(handle,t);
            var wrist=hand.add(new Vec3(rotation.transform(new org.joml.Vector3f(0,0,1.04f))));
            arm(i,slim,start,wrist,hand,belt.tongue,i==1 ? grip : 0,draw);

            // Right foot on the accelerator, left foot on the brake.
            double angle=Math.toRadians(cabin.pedal(i==1,partial));
            Vec3 foot=driver ? new Vec3(x+side*2.03,
                    9.98+2.92*Math.cos(angle)+0.69*Math.sin(angle),
                    -29.72+2.92*Math.sin(angle)-0.69*Math.cos(angle))
                    : new Vec3(x+side*1.98,24.52,13.8);
            foot=foot.add(0,rise*0.86,(1-t)*2.1);
            leg(i,leg,foot);
        }
        webbing(belt,draw);
    }

    private static double ramp(double t,double start,double end) {
        double k=Math.clamp((t-start)/(end-start),0,1);
        return k*k*(3-2*k);
    }

    private static final ModelPart.Cube STRAP=Skin.cube(0,0,1,1,1,0);
    private static final RenderType CLOTH=RenderType.entityCutoutNoCull(
            net.minecraft.resources.ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png"));

    record Belt(Vec3 guide,Vec3 shoulder,Vec3 collar,Vec3 chest,Vec3 base,Vec3 lap,Vec3 tongue,Vec3 socket) {}

    static Belt belt(Vec3 seat,Vec3 neck,Quaternionf torso,double front,double draw) {
        Vec3 socket=seat.add(3.15,1.48,-front);
        Vec3 guide=seat.add(-3.44,7.33,1.48);
        Vec3 base=seat.add(-3.46,.12,1.04-front);
        // Follow the jacket's top and front planes with the same rotation
        // used to draw it, including the sideways lean towards the console.
        Vec3 shoulder=guide.add(.12,-.27,-.72).lerp(neck.add(new Vec3(
                torso.transform(new org.joml.Vector3f(-2.05f,.34f,.06f)))),draw);
        Vec3 collar=guide.add(.16,-.45,-1.04).lerp(neck.add(new Vec3(
                torso.transform(new org.joml.Vector3f(-1.82f,.34f,-1.66f)))),draw);
        Vec3 chest=guide.add(.19,-.64,-1.26).lerp(neck.add(new Vec3(
                torso.transform(new org.joml.Vector3f(-1.42f,-.41f,-1.79f)))),draw);
        Vec3 lap=base.add(.09,.76,-.10).lerp(seat.add(-3.06,1.64,-front-.26),draw);
        // Bring the tongue above the slot, then insert it vertically.
        Vec3 stowed=seat.add(-3.17,5.68,-.48);
        double travel=ramp(draw,0,.91);
        Vec3 tongue=stowed.lerp(socket.add(-.23,.32,-.08),travel)
                .add(0,.60*ramp(draw,.5,.89)*(1-ramp(draw,.91,1)),-1.78*Math.sin(travel*Math.PI));
        return new Belt(guide,shoulder,collar,chest,base,lap,tongue,socket);
    }

    private void webbing(Belt b,double draw) {
        var out=buffers.getBuffer(CLOTH);
        Vec3 tongue=b.tongue;
        Vec3 left=b.lap.lerp(tongue,.22).add(0,.16*draw,-.32*draw);
        Vec3 waist=b.lap.lerp(tongue,.5).add(0,.19*draw,-.39*draw);
        Vec3 right=b.lap.lerp(tongue,.78).add(0,.15*draw,-.32*draw);
        Vec3 low=b.chest.lerp(tongue,.65).add(0,.12*draw,-.20*draw);
        ribbon(out,.73,new Vec3(0,.35,-1),true,b.guide,b.shoulder,b.collar,b.chest,low,tongue);
        ribbon(out,.68,new Vec3(0,draw,-1+draw),false,b.base,b.lap,left,waist,right,tongue);

        // A short stalk, a recessed slot and the red release on its outboard side.
        Vec3 p=b.socket;
        band(out,p.add(.34,-2.02,.54),p.add(.05,-.62,.05),.47f,.42f,0xff222328);
        band(out,p.add(.09,-.83,.08),p,.98f,.77f,0xff212329);
        band(out,p.add(-.23,-.02,-.08),p.add(-.23,.04,-.08),.38f,.49f,0xff090b0d);
        band(out,p.add(.18,0,0),p.add(.18,.13,0),.42f,.53f,0xffde3723);
        band(out,tongue.add(0,-.45,0),tongue,.27f,.35f,0xffa3a5a0);
        band(out,tongue.add(-.15,-.12,0),tongue.add(-.15,.12,0),.69f,.62f,0xff44474a);
    }

    // Reuse the same cross section on both sides of each bend. The lap
    // webbing lies flat on the hips while the other strap wraps the shoulder.
    private void ribbon(VertexConsumer out,double width,Vec3 face,boolean shoulder,Vec3... path) {
        Vec3[] previous=null;
        Vec3 side=null;
        for (int i=0;i<path.length;i++) {
            Vec3 p=path[i];
            Vec3 tangent=path[Math.min(i+1,path.length-1)].subtract(path[Math.max(i-1,0)]).normalize();
            Vec3 surface=shoulder && i<=2 ? new Vec3(0,1,0) : face;
            Vec3 cross=tangent.cross(surface);
            if (cross.lengthSqr()<1e-6) cross=side==null ? new Vec3(1,0,0) : side;
            if (side!=null && cross.dot(side)<0) cross=cross.reverse();
            side=cross.normalize();
            Vec3 edge=side.scale(width*.5), pad=side.cross(tangent).scale(.06);
            Vec3 left=p.subtract(edge), right=p.add(edge);
            Vec3[] next={left.add(pad),right.add(pad),right.subtract(pad),left.subtract(pad)};
            if (previous!=null) {
                for (int j=0;j<4;j++) {
                    int k=(j+1)&3;
                    var normal=previous[k].subtract(previous[j]).cross(next[j].subtract(previous[j])).normalize();
                    int color=(j&1)==0 ? 0xff303238 : 0xff1c1e22;
                    clothVertex(out,previous[j],normal,color);
                    clothVertex(out,previous[k],normal,color);
                    clothVertex(out,next[k],normal,color);
                    clothVertex(out,next[j],normal,color);
                }
            }
            previous=next;
        }
    }

    private void clothVertex(VertexConsumer out,Vec3 p,Vec3 n,int color) {
        var matrix=pose.last();
        out.addVertex(matrix,(float)p.x,(float)p.y,(float)p.z).setColor(color)
                .setUv(.5f,.5f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                .setNormal(matrix,(float)n.x,(float)n.y,(float)n.z);
    }

    private void band(VertexConsumer buffer,Vec3 from,Vec3 to,float width,float depth,int color) {
        var d=to.subtract(from);
        pose.pushPose();
        pose.translate(from.x,from.y,from.z);
        pose.mulPose(Axis.ZP.rotation((float)Math.atan2(-d.x,d.y)));
        pose.mulPose(Axis.XP.rotation((float)Math.atan2(d.z,Math.hypot(d.x,d.y))));
        pose.scale(16*width,16*(float)d.length(),16*depth);
        STRAP.compile(pose.last(),buffer,light,OverlayTexture.NO_OVERLAY,color);
        pose.popPose();
    }

    record Chain(Vec3 start,Vec3 bend,Vec3 wrist,Vec3 end) {}

    // Solve two rigid links and a separate fixed-length palm or boot. Limit
    // the reach before solving so a distant pedal cannot elongate the shin.
    static Chain solve(Vec3 start,Vec3 target,Vec3 tipDirection,Vec3 bend,double link,double tip,boolean arm) {
        Vec3 extension=tipDirection.normalize().scale(tip);
        Vec3 delta=target.subtract(extension).subtract(start);
        double distance=delta.length();
        Vec3 axis=distance<1e-6 ? new Vec3(0,0,-1) : delta.scale(1/distance);
        double limit=2*link-0.09;
        // A shoulder can roll forward a little when reaching for a lever.
        if (arm && distance>limit) {
            double shift=Math.min(0.58,distance-limit);
            start=start.add(axis.scale(shift));
            distance-=shift;
        }
        double reach=Math.clamp(distance,0.25,limit);
        Vec3 normal=bend.subtract(axis.scale(bend.dot(axis)));
        if (normal.lengthSqr()<1e-8) normal=axis.cross(Math.abs(axis.x)<.9 ? new Vec3(1,0,0) : new Vec3(0,1,0));
        Vec3 wrist=start.add(axis.scale(reach));
        Vec3 joint=start.lerp(wrist,.5).add(normal.normalize().scale(Math.sqrt(link*link-reach*reach*.25)));
        return new Chain(start,joint,wrist,wrist.add(extension));
    }

    private void arm(int i,boolean slim,Vec3 start,Vec3 wrist,Vec3 hand,Vec3 tongue,double hold,double draw) {
        if (hold>0) {
            Vec3 palm=tongue.add(.06,.21,-.28-.9*(1-hold));
            hand=hand.lerp(palm,hold);
            wrist=wrist.lerp(palm.add(.88,.16+.4*draw,-.67),hold);
        }
        var bend=new Vec3((i==0 ? -0.42 : 0.42)+hold*0.7,-1,0.4-1.3*hold);
        var chain=solve(start,hand,hand.subtract(wrist),bend,3.55,1.32,true);
        limb(ARMS[i],slim ? 3 : 4,chain,hold);
    }

    private void leg(int i,Vec3 hip,Vec3 pedal) {
        var chain=solve(hip,pedal,new Vec3(0,-.24,-1),new Vec3(0,1,-.75),3.98,1.48,false);
        limb(LEGS[i],4,chain,0);
    }

    /** Shared cross sections join the skin around each joint. */
    private void limb(Limb skin,int width,Chain chain,double hold) {
        Vec3 start=chain.start, bend=chain.bend, wrist=chain.wrist, end=chain.end;
        Vec3 upper=bend.subtract(start).normalize();
        Vec3 lower=wrist.subtract(bend).normalize();
        Vec3 palm=end.subtract(wrist).normalize();
        // Looking down the forearm, the seat's lateral axis becomes singular
        // when reaching across the chest. Carry the elbow frame to the palm.
        Vec3 elbow=upper.add(lower).normalize(), cuff=lower.add(palm).normalize();
        Vec3 side=new Vec3(-1,0,0);
        Vec3 roll=side;
        if (hold>0) {
            Vec3 across=side.subtract(elbow.scale(side.dot(elbow))).normalize();
            roll=side.lerp(across,hold);
        }
        boolean sleeve=player.isModelPartShown(skin.layer);
        for (int layer=0;layer<=(sleeve ? 1 : 0);layer++) {
            int u=layer==0 ? skin.u : skin.outerU;
            int v=layer==0 ? skin.v : skin.outerV;
            double extra=layer*0.125;
            double scale=0.33; // Preserve the three-pixel width of slim sleeves.
            Vec3[] a=section(start.subtract(upper.scale(extra)),upper,width,scale,extra,side);
            Vec3[] b=section(bend,elbow,width,scale,extra,side);
            Vec3[] d=section(end.add(palm.scale(extra)),palm,width,scale,extra,roll);
            quad(a[0],a[1],a[2],a[3],u+4,v,u+4+width,v+4);
            strip(a,b,u,v+4,v+10,width);
            Vec3[] c=section(wrist,cuff,width,scale,extra,roll);
            strip(b,c,u,v+10,v+14,width);
            strip(c,d,u,v+14,v+16,width);
            quad(d[1],d[0],d[3],d[2],u+4+width,v+4,u+4+width*2,v);
        }
    }

    private static Vec3[] section(Vec3 p,Vec3 direction,int width,double scale,double pad,Vec3 side) {
        // Project the seat's lateral axis onto the limb. This fixes wrist roll
        // even when the forearm switches between a horizontal and a low grip.
        Vec3 across=side.subtract(direction.scale(direction.dot(side))).normalize();
        Vec3 y=across.cross(direction).scale(4*scale+pad);
        Vec3 x=across.scale(width*scale+pad);
        Vec3 left=p.subtract(x),right=p.add(x);
        return new Vec3[]{left.add(y),left.subtract(y),right.subtract(y),right.add(y)};
    }

    private void strip(Vec3[] a,Vec3[] b,int u,int top,int bottom,int width) {
        for (int i=0;i<4;i++) {
            int next=(i+1)&3, span=(i&1)==0 ? 4 : width;
            quad(a[i],b[i],b[next],a[next],u,top,u+span,bottom);
            u+=span;
        }
    }

    private void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int u,int v,int right,int bottom) {
        Vec3 n=b.subtract(a).cross(d.subtract(a)).normalize();
        vertex(a,n,u,v);
        vertex(b,n,u,bottom);
        vertex(c,n,right,bottom);
        vertex(d,n,right,v);
    }

    private void vertex(Vec3 p,Vec3 n,int u,int v) {
        var transform=pose.last();
        out.addVertex(transform,(float)p.x,(float)p.y,(float)p.z).setColor(-1)
                .setUv(u/64f,v/64f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                .setNormal(transform,(float)n.x,(float)n.y,(float)n.z);
    }

    private void draw(Skin skin) {
        skin.base.compile(pose.last(),out,light,OverlayTexture.NO_OVERLAY,-1);
        if (player.isModelPartShown(skin.layer)) skin.outer.compile(pose.last(),out,light,OverlayTexture.NO_OVERLAY,-1);
    }
}
