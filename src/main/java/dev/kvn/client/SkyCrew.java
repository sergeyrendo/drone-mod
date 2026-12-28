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
        double forward=0.42*reach+1.08*pull;
        double drop=0.19*reach+0.96*pull;
        double shoulder=hip+(inside ? 6.41 : 6.95)-drop;
        double lean=(driver ? cabin.yoke(partial)*0.014 : 0)+0.76*reach+2.94*pull;
        var neck=new Vec3(x+lean,hip+(inside ? 7.1 : 8.24)-drop,z+(inside ? 0.8 : -0.28)-forward);
        segment(BODY,neck,new Vec3(x,hip,z),0.67f,12);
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
        if (!(sky instanceof Pantsir) && sky.belted(role)) {
            pointAlong(neck.add(-2,-0.45,-1.55),new Vec3(x+2,hip+0.45,z-1.65),0.18f,12);
            BODY.base.compile(pose.last(),out,light,OverlayTexture.NO_OVERLAY,0xff302f30);
            pose.popPose();
        }
        Vec3 anchor=neck.add(-2.42,0.08,-1.62);
        Vec3 lap=new Vec3(x-2.69,hip+1.86,z-1.48-1.1*draw);
        Vec3 latch=new Vec3(x+2.35,hip+2.05,z-2.96);
        double arc=Math.sin(draw*Math.PI);
        Vec3 tongue=anchor.add(-0.2,-1.05,-0.18).lerp(latch,draw).add(0,arc*0.4,-arc*1.22);
        boolean slim=player.getSkin().model()==PlayerSkin.Model.SLIM;
        for (int i=0;i<2;i++) {
            int side=i==0 ? -1 : 1;
            if (sky instanceof Pantsir truck) {
                var target=driver ? PantsirModel.hand(truck,side,partial,controls)
                        : new Vec3(x+side*2.7,35.55,z-8.35);
                var hand=new Vec3(x+side*3,hip+3,z-2).lerp(target,t);
                double turn=i==1 ? reach : 0;
                var wrist=hand.add(-0.8*turn,0.3+0.22*turn,1.12-0.62*turn);
                var start=new Vec3(x+side*3.56+lean,shoulder,z-0.4-forward);
                double hold=i==1 ? grip : 0;
                if (hold>0) {
                    // Reach for the tongue, keep the palm on it until it seats,
                    // then clear the lap strap on the way back to the wheel.
                    var palm=tongue.add(0.08,0.15,-0.43-0.9*(1-hold));
                    hand=hand.lerp(palm,hold);
                    wrist=wrist.lerp(palm.add(0.88,0.11+0.37*draw,-0.67),hold);
                }
                var elbow=joint(start,wrist,new Vec3(side*0.35+hold*0.7,-1,0.4-1.3*hold),4.75);
                limb(ARMS[i],slim ? 3 : 4,start,elbow,wrist,hand,hold);
                var foot=driver ? PantsirModel.foot(truck,i==1,partial)
                        : new Vec3(x+side*1.98,28.4,z-7.2);
                foot=foot.add(0,rise*0.86,(1-t)*2.1);
                var leg=new Vec3(x+side*1.38,hip,z);
                limb(LEGS[i],4,leg,joint(leg,foot,new Vec3(0,1,-0.75),5.5),null,foot);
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
            var start=new Vec3(x+side*3.56+lean,shoulder,z-0.2);
            var elbow=start.lerp(wrist,0.56).add(side*0.34,-1.15,0.28);
            limb(ARMS[i],slim ? 3 : 4,start,elbow,wrist,hand);

            // Right foot on the accelerator, left foot on the brake.
            double angle=Math.toRadians(cabin.pedal(i==1,partial));
            Vec3 foot=driver ? new Vec3(x+side*2.03,
                    9.98+2.92*Math.cos(angle)+0.69*Math.sin(angle),
                    -29.72+2.92*Math.sin(angle)-0.69*Math.cos(angle))
                    : new Vec3(x+side*1.98,24.52,13.8);
            foot=foot.add(0,rise*0.86,(1-t)*2.1);
            var hipJoint=new Vec3(x+side*1.38,hip,z);
            var knee=joint(hipJoint,foot,new Vec3(0,1,-0.75),4.79);
            limb(LEGS[i],4,hipJoint,knee,null,foot);
        }
        if (sky instanceof Pantsir) webbing(anchor,lap,tongue,latch);
    }

    private static double ramp(double t,double start,double end) {
        double k=Math.clamp((t-start)/(end-start),0,1);
        return k*k*(3-2*k);
    }

    private static final ModelPart.Cube STRAP=Skin.cube(0,0,1,1,1,0);
    private static final RenderType CLOTH=RenderType.entityCutoutNoCull(
            net.minecraft.resources.ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png"));

    private void webbing(Vec3 anchor,Vec3 lap,Vec3 tongue,Vec3 latch) {
        var strap=buffers.getBuffer(CLOTH);
        band(strap,anchor,tongue,0.76f,0.18f,0xff343637);
        band(strap,lap,tongue,0.64f,0.28f,0xff252628);
        band(strap,latch.add(0,-1.28,0.2),latch,0.96f,0.74f,0xff202225);
        band(strap,latch.add(0,-0.18,0.31),latch.add(0,0.09,0.31),0.64f,0.36f,0xffde3723);
        band(strap,tongue.add(0,-0.04,0),tongue.add(0,0.34,0),0.82f,0.38f,0xffa3a5a0);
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

    // Two equal segments with a preferred bend plane. The endpoints stay on
    // the handles and pedals through the entire turn and boarding motion.
    private static Vec3 joint(Vec3 from,Vec3 to,Vec3 bend,double length) {
        var axis=to.subtract(from).normalize();
        var normal=bend.subtract(axis.scale(bend.dot(axis))).normalize();
        double offset=Math.sqrt(Math.max(0,length*length-from.distanceToSqr(to)*0.25));
        return from.lerp(to,0.5).add(normal.scale(offset));
    }

    /** Shared cross sections join the skin around the elbow, wrist and knee.
     * Only the ends have caps, with the original 12-pixel limb UV strip intact. */
    private void limb(Limb skin,int width,Vec3 start,Vec3 bend,Vec3 wrist,Vec3 end) {
        limb(skin,width,start,bend,wrist,end,0);
    }

    private void limb(Limb skin,int width,Vec3 start,Vec3 bend,Vec3 wrist,Vec3 end,double hold) {
        Vec3 upper=bend.subtract(start).normalize();
        Vec3 lower=(wrist==null ? end : wrist).subtract(bend).normalize();
        Vec3 palm=wrist==null ? lower : end.subtract(wrist).normalize();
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
            double scale=wrist==null ? 0.30 : 0.265;
            Vec3[] a=section(start.subtract(upper.scale(extra)),upper,width,scale,extra,side);
            Vec3[] b=section(bend,elbow,width,scale,extra,side);
            Vec3[] d=section(end.add(palm.scale(extra)),palm,width,scale,extra,roll);
            quad(a[0],a[1],a[2],a[3],u+4,v,u+4+width,v+4);
            strip(a,b,u,v+4,v+10,width);
            if (wrist==null) strip(b,d,u,v+10,v+16,width);
            else {
                Vec3[] c=section(wrist,cuff,width,scale,extra,roll);
                strip(b,c,u,v+10,v+14,width);
                strip(c,d,u,v+14,v+16,width);
            }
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

    private void pointAlong(Vec3 from,Vec3 to,float width,int pixels) {
        var direction=to.subtract(from);
        pose.pushPose();
        pose.translate(from.x,from.y,from.z);
        pose.mulPose(new Quaternionf().rotationTo(0,-1,0,(float)direction.x,(float)direction.y,(float)direction.z));
        pose.scale(-16*width,-16*(float)(direction.length()+0.12)/pixels,16*width);
    }

    private void segment(Skin skin,Vec3 from,Vec3 to,float width,int pixels) {
        pointAlong(from,to,width,pixels);
        draw(skin);
        pose.popPose();
    }

    private void draw(Skin skin) {
        skin.base.compile(pose.last(),out,light,OverlayTexture.NO_OVERLAY,-1);
        if (player.isModelPartShown(skin.layer)) skin.outer.compile(pose.last(),out,light,OverlayTexture.NO_OVERLAY,-1);
    }
}
