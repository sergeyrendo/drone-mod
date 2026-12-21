package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.kvn.KvnMod;
import dev.kvn.SkyArmor;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Vector3f;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class SkyRangerModel extends EntityRenderer<SkyRanger> {
    private static final ResourceLocation MESH = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"models/skyranger_35.mesh.gz");
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"textures/entity/skyranger_35.png");
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final String[] COVERS = {"mantlet_flap","flap_leaf_1","flap_leaf_2","flap_leaf_3","flap_leaf_4"};
    private static final String[] LIDS = {"hatch_driver","hatch_gunner","hatch_commander"};
    private static final Map<String,Part> parts = new HashMap<>();
    private static final ResourceLocation CASE_MESH = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"models/sky_case.mesh.gz");
    static final ResourceLocation CASE_TEXTURE = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"textures/entity/sky_case.png");
    private static Part casing,smallCase;
    private static float[] path;

    private SkyRangerModel(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 1.95f;
    }

    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(KvnMod.SKYRANGER_ENTITY.get(), SkyRangerModel::new);
    }

    @SubscribeEvent public static void controls(RegisterKeyMappingsEvent event) {
        event.register(SkyRangerClient.RELOAD);
        event.register(SkyRangerClient.RADAR);
        event.register(SkyRangerClient.LOCK);
        event.register(SkyRangerClient.CONSOLE);
        event.register(SkyRangerClient.CABIN);
        event.register(SkyRangerClient.BELT);
    }

    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            try (var input = new DataInputStream(new GZIPInputStream(resources.open(MESH)));
                 var shell = new DataInputStream(new GZIPInputStream(resources.open(CASE_MESH)))) {
                casing = readPart(shell,new Vector3f());
                smallCase = readPart(shell,new Vector3f());
                parts.clear();
                path = readFloats(input, 2);
                int count = input.readInt();
                for (int i=0; i<count; i++) {
                    String name = new String(input.readNBytes(input.readInt()), StandardCharsets.US_ASCII);
                    var pivot = new Vector3f(input.readFloat(),input.readFloat(),input.readFloat());
                    parts.put(name,readPart(input,pivot));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private static Part readPart(DataInputStream input,Vector3f pivot) throws IOException {
        float[] vertices = readFloats(input, 20);
        return new Part(pivot, vertices, NativeClient.normals(vertices));
    }

    static void drawCase(PoseStack pose,VertexConsumer out,int light,boolean close) {
        if (casing!=null) (close ? casing : smallCase).draw(pose,out,light);
    }

    private static float[] readFloats(DataInputStream input, int columns) throws IOException {
        float[] data = new float[Math.multiplyExact(input.readInt(), columns)];
        for (int i = 0; i < data.length; i++) data[i] = input.readFloat();
        return data;
    }

    private record Part(Vector3f pivot, float[] vertices, float[] normals) {
        void draw(PoseStack pose, VertexConsumer out, int light) {
            draw(pose,out,light,0);
        }

        void draw(PoseStack pose, VertexConsumer out, int light,float heat) {
            var transform = pose.last();
            var normal = new Vector3f();
            var p = new Vector3f();
            for (int i=0,j=0; i<vertices.length; i+=20,j+=3) {
                normal.set(normals[j],normals[j+1],normals[j+2]).mul(transform.normal()).normalize();
                for (int k=i; k<i+20; k+=5) {
                    p.set(vertices[k],vertices[k+1],vertices[k+2]).mulPosition(transform.pose());
                    int color=0xffffffff;
                    if (heat>0) {
                        // Start at the exposed tube, keeping the mantlet and the
                        // brake cooler. Additive light preserves the painted details.
                        float z=-vertices[k+2];
                        float tube=Mth.clamp((z-12)/24,0,1)*Mth.clamp((72-z)/10,0,1);
                        float glow=heat*(0.18f+0.82f*tube);
                        color=0xff000000 | (int)(235*glow)<<16 | (int)(46*glow*glow)<<8 | (int)(8*glow);
                    }
                    out.addVertex(p.x,p.y,p.z,color,vertices[k+3],vertices[k+4],
                            OverlayTexture.NO_OVERLAY,light,normal.x,normal.y,normal.z);
                }
            }
        }

        void at(PoseStack pose, VertexConsumer out, int light, float y, float z, float radians) {
            pose.pushPose();
            pose.translate(pivot.x,y,z);
            if (radians != 0) pose.mulPose(Axis.XP.rotation(radians));
            draw(pose,out,light);
            pose.popPose();
        }

        void rotate(PoseStack pose, VertexConsumer out, int light, float degrees) {
            at(pose,out,light,pivot.y,pivot.z,degrees*Mth.DEG_TO_RAD);
        }
    }

    @Override public ResourceLocation getTextureLocation(SkyRanger sky) { return TEXTURE; }

    @Override public void render(SkyRanger sky, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        pose.pushPose();
        pose.mulPose(sky.orientation(partial));
        pose.scale(1/16f,1/16f,1/16f);
        draw(sky,partial,pose,buffers,light);
        if (sky.isVehicle()) SkyCrew.render(sky,partial,pose,buffers,light);
        pose.popPose();
        super.render(sky,yaw,partial,pose,buffers,light);
    }

    private static final String[][] STICKS={{"driver_l","driver_r"},{"gunner_l","gunner_r"},{"commander_l","commander_r"}};

    static net.minecraft.world.phys.Vec3 gripPivot(int role,int side) {
        return new net.minecraft.world.phys.Vec3(parts.get(STICKS[role-1][side]).pivot);
    }

    private static void sticks(SkyRanger sky,float partial,PoseStack pose,VertexConsumer out,int light,int role) {
        boolean driver=role==SkyRanger.DRIVER;
        for (int i=0;i<2;i++) {
            var grip=parts.get(STICKS[role-1][i]);
            pose.pushPose();
            pose.translate(grip.pivot.x,grip.pivot.y,grip.pivot.z);
            pose.mulPose((i==1 ? Axis.ZP : Axis.XP).rotationDegrees(sky.cabin().stick(driver,i==1,partial)));
            grip.draw(pose,out,light);
            pose.popPose();
        }
    }

    private static void draw(SkyRanger sky, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        if (parts.isEmpty()) return;
        var out = buffers.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
        parts.get("hull").draw(pose,out,light);
        parts.get("hitch").draw(pose,out,light);
        float load=sky==null ? 0 : sky.engineLoad();
        float swing=sky==null ? 0 : (float)Math.sin((sky.tickCount+partial)*0.55)*load*7;
        parts.get("shackle_l").rotate(pose,out,light,swing);
        parts.get("shackle_r").rotate(pose,out,light,swing*0.9f);
        float driver = sky == null ? 0 : sky.hatchTime(1,partial);
        float gunner = sky == null ? 0 : sky.hatchTime(2,partial);
        float commander = sky == null ? 0 : sky.hatchTime(3,partial);
        boolean inside=sky!=null && SkyRangerClient.inside(sky);
        int role=inside ? sky.seat(Minecraft.getInstance().player) : 0;
        if (driver > 0 || role==SkyRanger.DRIVER) {
            parts.get("driver_cabin").draw(pose,out,light);
            var cabin=sky.cabin();
            parts.get("pedal_throttle").rotate(pose,out,light,cabin.pedal(true,partial));
            parts.get("pedal_brake").rotate(pose,out,light,cabin.pedal(false,partial));
            var yoke=parts.get("yoke");
            pose.pushPose();
            pose.translate(yoke.pivot.x,yoke.pivot.y,yoke.pivot.z);
            pose.mulPose(Axis.ZP.rotationDegrees(cabin.yoke(partial)));
            yoke.draw(pose,out,light);
            pose.translate(-yoke.pivot.x,-yoke.pivot.y,-yoke.pivot.z);
            sticks(sky,partial,pose,out,light,SkyRanger.DRIVER);
            pose.popPose();
        }
        hatch(1,driver,pose,out,light);
        pose.pushPose();
        var tower = parts.get("turret");
        Vector3f pivot = tower.pivot;
        pose.translate(pivot.x,pivot.y,pivot.z);
        if (sky != null) pose.mulPose(Axis.YP.rotationDegrees(sky.traverse(partial)));
        tower.draw(pose,out,light);
        pose.translate(-pivot.x,-pivot.y,-pivot.z);
        var scanner = parts.get("scanner");
        pose.pushPose();
        pose.translate(scanner.pivot.x,scanner.pivot.y,scanner.pivot.z);
        if (sky != null) pose.mulPose(Axis.YP.rotationDegrees(sky.radarAngle(partial)));
        scanner.draw(pose,out,light);
        pose.popPose();
        for (int i=0;i<2;i++) {
            Part rod = parts.get("whip_"+i), tip = parts.get("tip_"+i);
            pose.pushPose();
            pose.translate(rod.pivot.x,rod.pivot.y,rod.pivot.z);
            if (sky != null) pose.mulPose(sky.antennaBend(i,partial,0.6f));
            rod.draw(pose,out,light);
            pose.translate(0,tip.pivot.y-rod.pivot.y,0);
            if (sky != null) pose.mulPose(sky.antennaBend(i,partial,0.8f));
            tip.draw(pose,out,light);
            pose.popPose();
        }
        if (gunner > 0 || commander > 0 || role>=SkyRanger.GUNNER) {
            parts.get("tower_cabin").draw(pose,out,light);
            sticks(sky,partial,pose,out,light,SkyRanger.GUNNER);
            sticks(sky,partial,pose,out,light,SkyRanger.COMMANDER);
        }
        hatch(2,gunner,pose,out,light);
        hatch(3,commander,pose,out,light);
        float angle = sky == null ? 0 : sky.elevation(partial)-4;
        for (int i=0; i<COVERS.length; i++) {
            parts.get(COVERS[i]).rotate(pose,out,light,SkyArmor.coverAngle(angle,i));
        }
        pose.popPose();
        for (int side=0; side<2; side++) belt(sky,side,partial,pose,out,light);

        // Finish the opaque batch before switching to the incandescent pass.
        var barrel=parts.get("barrel");
        pose.pushPose();
        pose.translate(pivot.x,pivot.y,pivot.z);
        if (sky!=null) pose.mulPose(Axis.YP.rotationDegrees(sky.traverse(partial)));
        var back=SkyArmor.recoilOffset(angle+4,sky==null ? 0 : sky.recoil(partial));
        pose.translate(barrel.pivot.x-pivot.x+back.x,barrel.pivot.y-pivot.y+back.y,barrel.pivot.z-pivot.z+back.z);
        pose.mulPose(Axis.XP.rotationDegrees(angle));
        barrel.draw(pose,out,light);
        if (sky!=null && sky.heat()>0.2f) {
            float heat=(sky.heat()-0.2f)/0.8f;
            barrel.draw(pose,buffers.getBuffer(RenderType.eyes(WHITE)),
                    net.minecraft.client.renderer.LightTexture.FULL_BRIGHT,heat*heat*(3-2*heat));
        }
        pose.popPose();
    }

    private static void hatch(int role, float time, PoseStack pose, VertexConsumer out, int light) {
        var lid = parts.get(LIDS[role-1]);
        var key = SkyArmor.hatch(role,time);
        pose.pushPose();
        pose.translate(lid.pivot.x,lid.pivot.y,lid.pivot.z+key.slide());
        if (role == SkyRanger.DRIVER) parts.get("driver_carriage").draw(pose,out,light);
        pose.mulPose((role == SkyRanger.DRIVER ? Axis.YP : Axis.XP).rotationDegrees(key.degrees()));
        lid.draw(pose,out,light);
        pose.popPose();
    }

    private static void belt(SkyRanger sky, int side, float partial, PoseStack pose, VertexConsumer out, int light) {
        String suffix = side == 0 ? "_l_0" : "_r_0";
        double travel = sky == null ? 0 : sky.trackDistance(side,partial)*16;
        float[] frame = new float[3 + NativeClient.SHOES * 3];
        NativeClient.belt(path, sky == null ? 0 : sky.previousWheels(side), sky == null ? 0 : sky.currentWheels(side),
                partial, travel, frame);
        for (int i=0; i<=8; i++) {
            boolean road = i>0 && i<8;
            Part wheel = parts.get("wheel"+suffix+i), axle = parts.get("axle"+suffix+i);
            float y = wheel.pivot.y + (road && sky != null ? sky.wheelHeight(side,i,partial) : 0);
            wheel.at(pose,out,light,y,wheel.pivot.z,frame[road ? 0 : 1]);
            axle.at(pose,out,light,y,axle.pivot.z,0);
            if (i < 4) {
                Part roller = parts.get("roller"+suffix+i);
                roller.at(pose,out,light,roller.pivot.y,roller.pivot.z,frame[2]);
            }
        }

        Part shoe = parts.get("shoe"+suffix+"0");
        for (int i = 3; i < frame.length; i += 3) {
            shoe.at(pose, out, light, frame[i], frame[i + 1], frame[i + 2]);
        }
    }

    public static IClientItemExtensions item() {
        return new IClientItemExtensions() {
            private BlockEntityWithoutLevelRenderer renderer;

            @Override public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    var mc = Minecraft.getInstance();
                    renderer = new BlockEntityWithoutLevelRenderer(mc.getBlockEntityRenderDispatcher(),mc.getEntityModels()) {
                        @Override public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose,
                                                           MultiBufferSource buffers, int light, int overlay) {
                            pose.pushPose();
                            pose.translate(0.5,0.5,0.5);
                            pose.scale(1/150f,1/150f,1/150f);
                            pose.translate(0,-32,0);
                            draw(null,0,pose,buffers,light);
                            pose.popPose();
                        }
                    };
                }
                return renderer;
            }
        };
    }
}
