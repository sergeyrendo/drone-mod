package dev.kvn.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;

import java.util.List;

import static dev.kvn.client.ShadowMask.SIZE;

/** Project the actual posed aircraft onto the top faces of the terrain. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
final class AircraftShadow {
    // Bounded texture pool. The projection scratch space is shared on the render thread.
    private static final AircraftShadow[] pool = new AircraftShadow[24];
    private static final ShadowMask mask = new ShadowMask();
    private static int frame;
    @SubscribeEvent public static void frame(RenderFrameEvent.Pre event) { frame++; }

    private static final class Piece {
        final Matrix4f transform = new Matrix4f();
        List<BakedQuad> quads;
        BakedModel model;
    }

    private final Matrix4f inverse = new Matrix4f(), local = new Matrix4f();
    private final Piece[] pieces = new Piece[16];
    private final DynamicTexture texture = new DynamicTexture(SIZE,SIZE,true) {
        @Override public void setFilter(boolean blur,boolean mipmap) { super.setFilter(true,false); }
    };
    private final RenderType layer;
    private int id, used, count, previousCount, softness;
    private float slope, width, depth, opacity;
    private boolean dirty;
    private Vec3 origin;
    private double floor, pivot;

    private AircraftShadow(int index) {
        var name=ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"shadow/aircraft_"+index);
        Minecraft.getInstance().getTextureManager().register(name,texture);
        layer=RenderType.entityShadow(name);
    }

    static AircraftShadow begin(Entity e, float partial, PoseStack pose, double pivot, float radius) {
        if (e.isInvisible() || !Minecraft.getInstance().options.entityShadows().get()) return null;
        var level=e.level();
        if (!level.dimensionType().hasSkyLight()) return null;
        Vec3 at=e.getPosition(partial);
        double distance=at.distanceTo(Display.renderCamera().getPosition());
        if (distance>=56) return null;
        float angle=level.getSunAngle(partial);
        float sun=Mth.cos(angle);
        if (sun<=.06f) return null;
        var start=at.add(0,pivot,0);
        int sky=level.getBrightness(LightLayer.SKY,BlockPos.containing(start));
        if (sky<10) return null;
        float k=Mth.sin(angle)/Math.max(.55f,sun);
        var hit=level.clip(new ClipContext(start,start.add(18*k,-18,0),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,e));
        if (hit.getType()==HitResult.Type.MISS) return null;
        double height=start.y-hit.getLocation().y;
        float alpha=.52f*Math.min(1,(sun-.06f)*3)*(1-.72f*level.getRainLevel(partial))
                * ((sky-9)/6f) * (float)Math.min(1,(56-distance)/16) * (float)(1-height/18);
        if (alpha<.015f) return null;
        int index=-1;
        for (int i=0;i<pool.length;i++) {
            var slot=pool[i];
            if (slot!=null && slot.id==e.getId()) { index=i; break; }
            if (index<0 && (slot==null || slot.used!=frame)) index=i;
        }
        if (index<0) return null;
        if (pool[index]==null) pool[index]=new AircraftShadow(index);
        var out=pool[index];
        int blur=1+Math.min(6,(int)(height*.52));
        out.dirty=out.id!=e.getId() || Math.abs(out.slope-k)>.0005f || blur!=out.softness;
        out.used=frame;
        out.id=e.getId();
        out.count=0;
        out.opacity=alpha;
        out.origin=at;
        out.pivot=pivot;
        out.floor=hit.getLocation().y;
        out.softness=blur;
        if (out.dirty) out.slope=k;
        out.depth=2*radius;
        out.width=out.depth*(float)Math.sqrt(1+out.slope*out.slope);
        out.inverse.translation(0,(float)-pivot,0).mul(out.local.set(pose.last().pose()).invert());
        return out;
    }

    void model(PoseStack pose, ModelResourceLocation id) {
        add(pose,Minecraft.getInstance().getModelManager().getModel(id),null);
    }

    void item(PoseStack pose, ItemStack stack, Entity e) {
        if (!stack.isEmpty()) add(pose,Minecraft.getInstance().getItemRenderer().getModel(stack,e.level(),null,0),null);
    }

    // Baked item models are centred by ItemRenderer. Split rotors already
    // include that offset in the pose used to submit the original vertices.
    void add(PoseStack pose, BakedModel model, List<BakedQuad> quads) {
        if (count==pieces.length) return;
        if (pieces[count]==null) pieces[count]=new Piece();
        var part=pieces[count++];
        local.set(inverse).mul(pose.last().pose());
        if (quads==null) local.translate(-.5f,-.5f,-.5f);
        if (model!=part.model || quads!=null && quads!=part.quads) {
            part.model=model;
            part.quads=quads!=null ? quads : model.getQuads(null,null,RandomSource.create(42));
            dirty=true;
        }
        if (!part.transform.equals(local,.0002f)) {
            part.transform.set(local);
            dirty=true;
        }
    }

    private void upload() {
        mask.clear();
        for (int i=0;i<count;i++) {
            var part=pieces[i];
            mask.project(part.quads,part.transform,slope,SIZE/width,SIZE/depth);
        }
        int[] pixels=mask.soften(softness);
        var image=texture.getPixels();
        for (int y=0;y<SIZE;y++) for (int x=0;x<SIZE;x++)
            image.setPixelRGBA(x,y,pixels[y*SIZE+x]<<24);
        texture.upload();
        previousCount=count;
    }

    void draw(Entity e, PoseStack pose, MultiBufferSource buffers) {
        if (count==0) return;
        if (dirty || count!=previousCount) upload();
        var level=e.level();
        var vertex=buffers.getBuffer(layer);
        var matrix=pose.last().pose();
        var pos=new BlockPos.MutableBlockPos();
        double top=origin.y+pivot, back=origin.z-depth*.5;
        int minZ=Mth.floor(back), maxZ=Mth.floor(back+depth);
        // Use the interpolated world position every frame, also when the
        // silhouette was reused. Clip each receiver at its own surface height.
        for (int y=Mth.floor(floor)-2; y<=Math.min(Mth.floor(top),Mth.floor(floor)+1);y++) {
            double centre=origin.x+slope*(top-y-.5);
            int minX=Mth.floor(centre-width*.5-Math.abs(slope)*.5);
            int maxX=Mth.floor(centre+width*.5+Math.abs(slope)*.5);
            for (int z=minZ;z<=maxZ;z++) for (int x=minX;x<=maxX;x++) {
                pos.set(x,y,z);
                var state=level.getBlockState(pos);
                if (state.isAir()) continue;
                var shape=state.getCollisionShape(level,pos);
                if (shape.isEmpty()) continue;
                if (shape==net.minecraft.world.phys.shapes.Shapes.block())
                    face(vertex,matrix,x,y+1,z,x+1,z+1);
                else for (var box:shape.toAabbs())
                    face(vertex,matrix,x+box.minX,y+box.maxY,z+box.minZ,x+box.maxX,z+box.maxZ);
            }
        }
    }

    private void face(VertexConsumer out,Matrix4f m,double x0,double y,double z0,double x1,double z1) {
        double h=origin.y+pivot-y;
        if (h<-.001) return;
        double left=origin.x+slope*h-width*.5, back=origin.z-depth*.5;
        x0=Math.max(x0,left); x1=Math.min(x1,left+width);
        z0=Math.max(z0,back); z1=Math.min(z1,back+depth);
        if (x0>=x1 || z0>=z1) return;
        float u0=(float)((x0-left)/width), u1=(float)((x1-left)/width);
        float v0=(float)((z0-back)/depth), v1=(float)((z1-back)/depth);
        float a=(float)(x0-origin.x), b=(float)(x1-origin.x), dy=(float)(y-origin.y)+.0005f;
        float c=(float)(z0-origin.z), d=(float)(z1-origin.z);
        vertex(out,m,a,dy,c,u0,v0); vertex(out,m,a,dy,d,u0,v1);
        vertex(out,m,b,dy,d,u1,v1); vertex(out,m,b,dy,c,u1,v0);
    }

    private void vertex(VertexConsumer out,Matrix4f m,float x,float y,float z,float u,float v) {
        out.addVertex(m,x,y,z).setColor(0,0,0,Math.round(opacity*255)).setUv(u,v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,1,0);
    }
}
