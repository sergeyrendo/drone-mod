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
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

@Mod.EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SkyRangerModel extends EntityRenderer<SkyRanger> {
    private static final ResourceLocation MESH = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"models/skyranger_35.mesh.gz");
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"textures/entity/skyranger_35.png");
    private static final String[] COVERS = {"mantlet_flap","flap_leaf_1","flap_leaf_2","flap_leaf_3","flap_leaf_4"};
    private static final String[] LIDS = {"hatch_driver","hatch_gunner","hatch_commander"};
    private static final double SHOE_PITCH = 2.906905;
    private static final Map<String,Part> parts = new HashMap<>();
    private static final ResourceLocation CASE_MESH = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"models/sky_case.mesh.gz");
    static final ResourceLocation CASE_TEXTURE = ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"textures/entity/sky_case.png");
    private static Part casing,smallCase;
    private static float[][] path;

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
    }

    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            try (var input = new DataInputStream(new GZIPInputStream(resources.open(MESH)));
                 var shell = new DataInputStream(new GZIPInputStream(resources.open(CASE_MESH)))) {
                casing = readPart(shell,new Vector3f());
                smallCase = readPart(shell,new Vector3f());
                parts.clear();
                path = table(input,2);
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
        float[] vertices = new float[input.readInt()*20];
        for (int j=0; j<vertices.length; j++) vertices[j] = input.readFloat();
        return new Part(pivot,vertices,normals(vertices));
    }

    static void drawCase(PoseStack pose,VertexConsumer out,int light,boolean close) {
        if (casing!=null) (close ? casing : smallCase).draw(pose,out,light);
    }

    private static float[][] table(DataInputStream in, int columns) throws IOException {
        float[][] data = new float[in.readInt()][columns];
        for (float[] row : data) for (int i=0; i<columns; i++) row[i] = in.readFloat();
        return data;
    }

    private static float[] normals(float[] vertices) {
        float[] result = new float[vertices.length/20*3];
        var a = new Vector3f();
        var b = new Vector3f();
        for (int i=0,j=0; i<vertices.length; i+=20,j+=3) {
            a.set(vertices[i+5]-vertices[i],vertices[i+6]-vertices[i+1],vertices[i+7]-vertices[i+2]);
            b.set(vertices[i+10]-vertices[i],vertices[i+11]-vertices[i+1],vertices[i+12]-vertices[i+2]);
            a.cross(b).normalize();
            if (!a.isFinite()) a.set(0,1,0);
            result[j] = a.x;
            result[j+1] = a.y;
            result[j+2] = a.z;
        }
        return result;
    }

    private record Part(Vector3f pivot, float[] vertices, float[] normals) {
        void draw(PoseStack pose, VertexConsumer out, int light) {
            var transform = pose.last();
            var normal = new Vector3f();
            var p = new Vector3f();
            for (int i=0,j=0; i<vertices.length; i+=20,j+=3) {
                normal.set(normals[j],normals[j+1],normals[j+2]).mul(transform.normal()).normalize();
                for (int k=i; k<i+20; k+=5) {
                    p.set(vertices[k],vertices[k+1],vertices[k+2]).mulPosition(transform.pose());
                    out.vertex(p.x,p.y,p.z,1,1,1,1,vertices[k+3],vertices[k+4],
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
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getVehicle() == sky && mc.options.getCameraType().isFirstPerson()
                && sky.seat(mc.player) == SkyRanger.GUNNER) return;
        pose.pushPose();
        pose.mulPose(sky.orientation(partial));
        pose.scale(1/16f,1/16f,1/16f);
        draw(sky,partial,pose,buffers,light);
        pose.popPose();
        super.render(sky,yaw,partial,pose,buffers,light);
    }

    private static void draw(SkyRanger sky, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        if (parts.isEmpty()) return;
        var out = buffers.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
        parts.get("hull").draw(pose,out,light);
        float driver = sky == null ? 0 : sky.hatchTime(1,partial);
        float gunner = sky == null ? 0 : sky.hatchTime(2,partial);
        float commander = sky == null ? 0 : sky.hatchTime(3,partial);
        if (driver > 0) parts.get("driver_cabin").draw(pose,out,light);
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
        if (gunner > 0 || commander > 0) parts.get("tower_cabin").draw(pose,out,light);
        hatch(2,gunner,pose,out,light);
        hatch(3,commander,pose,out,light);
        float angle = sky == null ? 0 : sky.elevation(partial)-4;
        parts.get("barrel").rotate(pose,out,light,angle);
        for (int i=0; i<COVERS.length; i++) {
            parts.get(COVERS[i]).rotate(pose,out,light,SkyArmor.coverAngle(angle,i));
        }
        pose.popPose();
        for (int side=0; side<2; side++) belt(sky,side,partial,pose,out,light);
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
        // The source animation has 7 road-wheel, 6 drive-wheel and 15
        // return-roller revolutions per 84 shoes of travel.
        double cycle = -travel * (2*Math.PI / (84*SHOE_PITCH));
        for (int i=0; i<=8; i++) {
            boolean road = i>0 && i<8;
            Part wheel = parts.get("wheel"+suffix+i), axle = parts.get("axle"+suffix+i);
            float y = wheel.pivot.y + (road && sky != null ? sky.wheelHeight(side,i,partial) : 0);
            wheel.at(pose,out,light,y,wheel.pivot.z,(float)(cycle * (road ? 7 : 6)));
            axle.at(pose,out,light,y,axle.pivot.z,0);
            if (i < 4) {
                Part roller = parts.get("roller"+suffix+i);
                roller.at(pose,out,light,roller.pivot.y,roller.pivot.z,(float)(cycle*15));
            }
        }

        // Re-measure the deformed loop. Equal arc distances keep adjacent
        // shoes together around the end wheels and across uneven ground.
        int n = path.length;
        float[] y = new float[n], arc = new float[n+1];
        for (int i=0; i<n; i++) {
            float z = path[i][1];
            y[i] = path[i][0] + (sky != null && path[i][0]<10 ? sky.beltLift(side,z,partial) : 0);
        }
        for (int i=0; i<n; i++) {
            int next = (i+1)%n;
            arc[i+1] = arc[i] + (float)Math.hypot(y[next]-y[i],path[next][1]-path[i][1]);
        }
        Part shoe = parts.get("shoe"+suffix+"0");
        float spacing = arc[n]/84;
        int section = 0;
        // Compression may change the loop length. Keep phase independent
        // of it, even after travelling thousands of blocks.
        double links = travel/SHOE_PITCH;
        double phase = (links - Math.floor(links))*spacing;
        for (int i=0; i<84; i++) {
            float d = (float)(phase + spacing*i);
            while (section<n-1 && arc[section+1]<d) section++;
            int prev = (section+n-1)%n, next = (section+1)%n, after = (section+2)%n;
            float f = (d-arc[section])/(arc[section+1]-arc[section]);
            float dz = Mth.lerp(f,path[next][1]-path[prev][1],path[after][1]-path[section][1]);
            float dy = Mth.lerp(f,y[next]-y[prev],y[after]-y[section]);
            shoe.at(pose,out,light,Mth.lerp(f,y[section],y[next]),Mth.lerp(f,path[section][1],path[next][1]),
                    (float)Math.atan2(-dy,dz));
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
