package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.kvn.KvnMod;
import dev.kvn.Pantsir;
import dev.kvn.client.SkyRangerModel.Part;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class PantsirModel extends EntityRenderer<Pantsir> {
    private static final ResourceLocation MESH=ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"models/pantsir_s1.mesh.gz");
    private static final ResourceLocation TEXTURE=ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"textures/entity/pantsir_s1.png");
    private static final Map<String,Part> parts=new HashMap<>();
    private static final ResourceLocation WHITE=ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png");

    private PantsirModel(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius=0;
    }

    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(KvnMod.PANTSIR_ENTITY.get(),PantsirModel::new);
    }

    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            try (var input=new DataInputStream(new GZIPInputStream(resources.open(MESH)))) {
                SkyRangerModel.readParts(input,parts);
                for (String name:new String[]{"57e6","case"}) {
                    var asset=ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"models/pantsir_"+name+".mesh.gz");
                    try (var ammo=new DataInputStream(new GZIPInputStream(resources.open(asset)))) {
                        var mesh=new HashMap<String,Part>();
                        SkyRangerModel.readParts(ammo,mesh);
                        parts.put(name,java.util.Objects.requireNonNull(mesh.get(name),name));
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @Override public ResourceLocation getTextureLocation(Pantsir truck) { return TEXTURE; }

    static void ammo(String name,PoseStack pose,VertexConsumer out,int light) {
        var part=parts.get(name);
        if (part!=null) part.draw(pose,out,light);
    }

    public static IClientItemExtensions item() {
        return SkyRangerModel.modelItem(1/185f,42,(pose,buffers,light)->draw(null,0,pose,buffers,light));
    }

    @Override public void render(Pantsir truck,float yaw,float partial,PoseStack pose,MultiBufferSource buffers,int light) {
        pose.pushPose();
        pose.mulPose(truck.orientation(partial));
        pose.scale(1/16f,1/16f,1/16f);
        draw(truck,partial,pose,buffers,light);
        pose.popPose();
        super.render(truck,yaw,partial,pose,buffers,light);
    }

    // Children are stored in absolute model coordinates. Restore the parent's
    // origin after each draw while retaining its rotation for all descendants.
    private static void joint(String name,Quaternionf rotation,PoseStack pose,VertexConsumer out,int light) {
        Part part=parts.get(name);
        var p=part.pivot();
        pose.translate(p.x,p.y,p.z);
        if (rotation!=null) pose.mulPose(rotation);
        part.draw(pose,out,light);
        pose.translate(-p.x,-p.y,-p.z);
    }

    private static void single(String name,Quaternionf rotation,PoseStack pose,VertexConsumer out,int light) {
        pose.pushPose();
        joint(name,rotation,pose,out,light);
        pose.popPose();
    }

    // The rim rotates about the tilted steering column.
    private static Quaternionf steering(float angle) {
        return new Quaternionf().rotationAxis(-angle*Mth.DEG_TO_RAD,0,0.802f,0.597f);
    }

    private static float smooth(float value) {
        float t=Mth.clamp(value,0,1);
        return t*t*(3-2*t);
    }

    private static float gate(int gear) {
        return gear<0 ? 22 : gear==0 ? 0 : 13.5f-9*((gear-1)/2);
    }

    private static float slot(int gear) {
        return gear<0 ? 18 : gear==0 ? 0 : gear%2==1 ? -17 : 17;
    }

    private static float reach(float progress) {
        return smooth(4*Math.min(progress,1-progress));
    }

    // Both the model and the wrist use the same instantaneous lever transforms.
    // Leave the old slot, cross the neutral gate, then enter the requested slot.
    record Controls(Quaternionf selector,Quaternionf brake,float shifting,float pulling) {
        float reach() { return Mth.lerp(pulling,shifting,1); }

        Vec3 hand(Vec3 wheel) {
            if (reach()==0) return wheel;
            var knob=selector.transform(new Vector3f(-0.54f,3.55f,0.56f)).add(parts.get("selector").pivot());
            var handle=brake.transform(new Vector3f(0,1.31f,-2.38f)).add(parts.get("parking").pivot());
            // Clear the rim and the selector when reaching across the console.
            var palm=wheel.lerp(new Vec3(knob).add(-0.1,0.47,0.08),shifting)
                    .lerp(new Vec3(handle).add(-0.32,0.48,0.1),pulling);
            double arc=shifting*(1-shifting)*(1-pulling)+1.8*pulling*(1-pulling);
            return palm.add(0,4.9*arc,2.6*arc);
        }
    }

    static Controls controls(Pantsir truck,float partial) {
        int before=truck==null ? 0 : truck.previousGear(), after=truck==null ? 0 : truck.selectorGear();
        float shift=truck==null ? 1 : truck.shiftProgress(partial);
        float park=truck==null ? 1 : truck.brakeProgress(partial);
        float pitch=slot(before)*(1-smooth((shift-0.25f)*6))+slot(after)*smooth((shift-0.75f)*6+1);
        float roll=Mth.lerp(smooth((shift-0.5f)*6+0.5f),gate(before),gate(after));
        float pulled=smooth((park-0.25f)*2);
        if (truck==null || !truck.leverRaised()) pulled=1-pulled;
        var selector=Axis.ZP.rotationDegrees(roll).rotateX(pitch*Mth.DEG_TO_RAD);
        return new Controls(selector,Axis.XP.rotationDegrees(34*pulled),reach(shift),reach(park));
    }

    static Vec3 hand(Pantsir truck,int side,float partial,Controls controls) {
        var radius=new Vector3f(side*3.74f,0.18f,0.14f);
        // Slide the palms along the rim near full lock instead of pulling the
        // far shoulder out of the seat. The wheel itself keeps its full travel.
        float turn=truck.steeringWheel(partial);
        float gripAngle=(float)(52*Math.tanh(turn/52.));
        var grip=new Vec3(steering(gripAngle).transform(radius).add(parts.get("wheel").pivot()))
                .add(0,.16,.48);
        return side>0 ? controls.hand(grip) : grip;
    }

    private static float pedal(Pantsir truck,boolean gas,float partial) {
        return truck==null ? 0 : -0.5f*truck.cabin().pedal(gas,partial);
    }

    static Vec3 foot(Pantsir truck,boolean gas,float partial) {
        var pad=new Vector3f(0,-0.44f,3.46f).rotateX(pedal(truck,gas,partial)*Mth.DEG_TO_RAD);
        return new Vec3(pad.add(parts.get(gas ? "gas" : "brake").pivot()));
    }

    private static void draw(Pantsir truck,float partial,PoseStack pose,MultiBufferSource buffers,int light) {
        if (parts.isEmpty()) return;
        var out=buffers.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
        parts.get("hull").draw(pose,out,light);
        for (int i=1;i<=4;i++) {
            float angle=truck==null ? 0 : truck.doorAngle(i,partial);
            single("door"+i,Axis.YP.rotationDegrees(angle),pose,out,light);
            axle(truck,i,partial,pose,out,light);
        }
        single("cabin",null,pose,out,light);
        single("wheel",steering(truck==null ? 0 : truck.steeringWheel(partial)),pose,out,light);
        var controls=controls(truck,partial);
        single("selector",controls.selector,pose,out,light);
        pose.pushPose();
        joint("parking",controls.brake,pose,out,light);
        pose.translate(0,-0.068f*controls.pulling,0.123f*controls.pulling);
        joint("button",null,pose,out,light);
        pose.popPose();
        parts.get("gas").rotate(pose,out,light,pedal(truck,true,partial));
        parts.get("brake").rotate(pose,out,light,pedal(truck,false,partial));
        // The rear cabin has no windows. Its two keyboard meshes alone have
        // thousands of quads, so only draw them when the interior is visible.
        if (truck!=null && (SkyRangerClient.inside(truck) || truck.doorAngle(2,partial)!=0 || truck.doorAngle(3,partial)!=0))
            single("operators",null,pose,out,light);
        pose.pushPose();
        joint("turret",Axis.YP.rotationDegrees(truck==null ? 0 : truck.traverse(partial)),pose,out,light);
        single("radar",Axis.YP.rotationDegrees(truck==null ? 0 : truck.radarAngle(partial)),pose,out,light);
        for (int side=0;side<2;side++) {
            mount(truck,side,partial,pose,out,light);
            pose.pushPose();
            for (int i=0;i<3;i++) {
                var bend=truck==null ? null : truck.antennaBend(side,partial,0.3f+0.15f*i);
                joint("whip"+side+i,bend,pose,out,light);
            }
            pose.popPose();
        }
        if (truck!=null && truck.heat()>0.10f) {
            var glow=buffers.getBuffer(RenderType.entityTranslucentEmissive(WHITE));
            for (int side=0;side<2;side++) barrel(truck,side,partial,pose,glow,light,truck.heat());
        }
        pose.popPose();
        if (truck!=null && truck.isVehicle()) SkyCrew.render(truck,partial,pose,buffers,light,controls);
        var glass=buffers.getBuffer(RenderType.entityTranslucent(TEXTURE));
        parts.get("glass_hull").draw(pose,glass,light);
        for (int i=1;i<=4;i+=3) {
            float angle=truck==null ? 0 : truck.doorAngle(i,partial);
            single("glass_door"+i,Axis.YP.rotationDegrees(angle),pose,glass,light);
        }
    }

    private static void axle(Pantsir truck,int axle,float partial,PoseStack pose,VertexConsumer out,int light) {
        pose.pushPose();
        // An item uses the mesh's bind pose without loading the vehicle suspension.
        Quaternionf tilt=null;
        if (truck!=null) {
            var beam=truck.axlePose(axle,partial);
            pose.translate(0,beam.rise(),0);
            tilt=Axis.ZP.rotation(beam.roll());
        }
        joint("axle"+axle,tilt,pose,out,light);
        for (int side=0;side<2;side++) {
            var rotation=truck==null ? null : Axis.YP.rotationDegrees(truck.steering(side,axle,partial))
                    .rotateX(truck.wheelSpin(side,axle,partial));
            single("wheel"+axle+side,rotation,pose,out,light);
        }
        pose.popPose();
    }

    private static void barrel(Pantsir truck,int side,float partial,PoseStack pose,VertexConsumer out,int light,float heat) {
        float elevation=truck==null ? 0 : truck.elevation(partial);
        Part gun=parts.get("gun"+side);
        var p=gun.pivot();
        pose.pushPose();
        pose.translate(p.x,p.y,p.z);
        pose.mulPose(Axis.XP.rotationDegrees(elevation));
        if (truck!=null) pose.translate(0,0,truck.recoil(partial)*0.46875f);
        if (heat==0) gun.draw(pose,out,light);
        else {
            // Reuse the actual four barrel surfaces. Heat spreads back from the
            // muzzle, leaving the breeches and the adjacent tubes untouched.
            var v=gun.vertices();
            for (int k=0;k<v.length;k+=20) {
                if (v[k+2]>-11) continue;
                for (int j=k;j<k+20;j+=5) {
                    float hot=Mth.clamp((heat-0.1f)*1.12f*Mth.clamp((-v[j+2]-10)/37,0,1),0,1);
                    out.addVertex(pose.last(),v[j],v[j+1],v[j+2])
                            .setColor(255,(int)(20+125*hot*hot),12,(int)(211*hot))
                            .setUv(0.5f,0.5f).setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                            .setLight(net.minecraft.client.renderer.LightTexture.FULL_BRIGHT).setNormal(0,1,0);
                }
            }
        }
        pose.popPose();
    }

    private static void mount(Pantsir truck,int side,float partial,PoseStack pose,VertexConsumer out,int light) {
        barrel(truck,side,partial,pose,out,light,0);
        float elevation=truck==null ? 0 : truck.elevation(partial);
        pose.pushPose();
        joint("rack"+side,Axis.XP.rotationDegrees(truck==null ? 0 : Pantsir.rackAngle(elevation)),pose,out,light);
        for (int tube=side*6;tube<side*6+6;tube++) {
            float t=truck==null || !truck.spent(tube) ? 0 : Math.max(0,truck.capAge(tube,partial));
            if (t>=12) continue;
            pose.pushPose();
            float sign=side==0 ? -1 : 1;
            pose.translate(sign*2.8f*t,t*(2.4f-0.38f*t),-5.5f*t);
            var spin=t==0 ? null : new Quaternionf().rotationX(0.83f*t).rotateY(sign*0.58f*t);
            joint("cap"+tube,spin,pose,out,light);
            pose.popPose();
        }
        pose.popPose();
    }
}
