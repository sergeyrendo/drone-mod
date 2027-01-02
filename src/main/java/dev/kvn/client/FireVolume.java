package dev.kvn.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.culling.Frustum;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL30;
import ru.player.firesystem.api.client.FireClientHooks;

import java.io.IOException;
import java.util.*;

/** Build an Eulerian fuel field once per tick. Each connected component gets a
 * compact stack of XZ slices in the same texture. Only the fragment shader
 * determines the silhouette, so a camera turn never reveals cards or seams. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class FireVolume {
    private static final int SIDE=768, GRID=5;
    private static final List<FireVolume> fields=new ArrayList<>();
    private static ShaderInstance shader;
    private static DynamicTexture fuel,noise;
    private boolean visible,uploaded;
    private final List<FireFront> sources=new ArrayList<>();
    private AABB bounds, occupied;
    private float[] area;
    private int width,height,depth,columns,row,rows;

    static int transferredRows() {
        int count=0;
        for (var f:fields) if (f.uploaded) count+=f.rows;
        return count;
    }

    @SubscribeEvent public static void register(RegisterShadersEvent e) throws IOException {
        e.registerShader(new ShaderInstance(e.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"flame"),DefaultVertexFormat.POSITION_TEX),s->shader=s);
    }

    static void reset() {
        fields.clear();
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload e) {
        if (!e.getLevel().isClientSide()) return;
        reset();
        if (fuel!=null) { fuel.close(); fuel=null; }
        if (noise!=null) { noise.close(); noise=null; }
    }

    static void collect(Collection<FireFront> live,Vec3 eye) {
        reset();
        if (live.isEmpty()) return;
        var hooks=FireClientHooks.get();
        var pending=new ArrayList<FireFront>();
        boolean normal=shader!=null && !hooks.thermalFlame();
        for (var f:live) {
            f.integrated=false;
            if (normal && f.isAlive() && hooks.drawFlame(f)) pending.add(f);
        }
        // Prefer entire near fires if a very large forest fire exhausts the atlas.
        pending.sort(Comparator.comparingDouble(f->-eye.distanceToSqr(f.base)));
        int nextRow=0;
        while (!pending.isEmpty() && fields.size()<32 && SIDE-nextRow>=16) {
            var volume=new FireVolume();
            volume.sources.add(pending.removeLast());
            for (int i=0;i<volume.sources.size();i++) {
                var a=volume.sources.get(i);
                for (int j=pending.size()-1;j>=0;j--) {
                    if (a.base.distanceToSqr(pending.get(j).base)<=2.26)
                        volume.sources.add(pending.remove(j));
                }
            }
            int end=volume.layout(nextRow);
            // A connected fire can span an entire house. Keep as much of
            // the nearest connected region as fits before trying the rest.
            while (end>SIDE && volume.sources.size()>1) {
                int keep=(volume.sources.size()+1)/2;
                while (volume.sources.size()>keep) pending.add(volume.sources.removeLast());
                end=volume.layout(nextRow);
            }
            if (end>SIDE) continue;
            nextRow=end;
            fields.add(volume);
            for (var f:volume.sources) f.integrated=true;
        }
    }

    private static Vec3 start(FireFront f) {
        return f.wallX || f.wallZ ? f.base.add(0,-.30,0) : f.base;
    }

    private static Vec3 rise(FireFront f) {
        double height=Math.clamp(f.size*1.07+.14, .42,3.0);
        return f.direction.add(f.wind.scale(.48)).normalize().scale(height);
    }

    private int layout(int first) {
        row=first;
        bounds=null;
        for (var f:sources) {
            var a=start(f);
            var b=a.add(rise(f));
            double reach=Math.max(1.62,f.breadth*1.44);
            var box=new AABB(a,b).inflate(reach,.42,reach).expandTowards(0,2.0,0);
            bounds=bounds==null ? box : bounds.minmax(box);
        }
        // Anchor the lattice to the world as neighbours appear or burn out.
        double x=Math.floor(bounds.minX*GRID)/GRID, y=Math.floor(bounds.minY*GRID)/GRID;
        double z=Math.floor(bounds.minZ*GRID)/GRID;
        width=Mth.ceil((bounds.maxX-x)*GRID)+1;
        height=Mth.ceil((bounds.maxY-y)*GRID)+1;
        depth=Mth.ceil((bounds.maxZ-z)*GRID)+1;
        columns=SIDE/width;
        bounds=new AABB(x,y,z,x+(width-1.)/GRID,y+(height-1.)/GRID,z+(depth-1.)/GRID);
        rows=columns==0 ? SIDE+1 : depth*((height+columns-1)/columns);
        return row+rows;
    }

    // Contributions overlap before shading. A pair of neighbouring sources
    // sustains almost the same heat halfway between them as at either centre.
    private void fill(NativeImage image) {
        image.fillRect(0,row,SIDE,rows,0);
        int minX=width,minY=height,minZ=depth,maxX=-1,maxY=-1,maxZ=-1;
        for (var f:sources) {
            var source=start(f);
            var limits=GasSpace.limits(Minecraft.getInstance().level,source.add(f.direction.scale(.025)));
            var base=source.subtract(bounds.minX,bounds.minY,bounds.minZ);
            Vec3 axis=rise(f);
            double length=axis.length();
            if (length<.01) continue;
            var up=axis.scale(1/length);
            double radius=Math.clamp(f.breadth*.91,.72,1.72);
            double spread=Math.max(1.52,1.48*radius);
            double opacity=f.opacity(.5f);
            if (opacity<=0) continue;
            double heat=.82+.18*f.intensity;
            double radial=1/(radius*radius);
            int alphaByte=(int)(opacity*255);
            double x0=limits.minX-bounds.minX,x1=limits.maxX-bounds.minX;
            double z0=limits.minZ-bounds.minZ,z1=limits.maxZ-bounds.minZ;
            int y0=Math.max(0,Mth.floor((base.y+Math.min(axis.y,0)-1)*GRID));
            int y1=Math.min(height,Mth.ceil((base.y+Math.max(axis.y,0)+1.9)*GRID));
            for (int y=y0;y<y1;y++) {
                int ox=(y%columns)*width,oz=row+y/columns*depth;
                double dy=(double)y/GRID-base.y;
                if (source.y+dy<limits.minY || source.y+dy>limits.maxY) continue;
                double t=up.y>.45 ? Math.clamp(dy/up.y,0,length) : length*.5;
                double span=up.y>.45 ? spread : length*.5+spread;
                int left=Math.max(0,Mth.floor(Math.max(x0,base.x+up.x*t-span)*GRID));
                int right=Math.min(width,Mth.ceil(Math.min(x1,base.x+up.x*t+span)*GRID));
                int back=Math.max(0,Mth.floor(Math.max(z0,base.z+up.z*t-span)*GRID));
                int front=Math.min(depth,Mth.ceil(Math.min(z1,base.z+up.z*t+span)*GRID));
                double haze=Math.clamp((dy-.52*length)*1.25,0,1)*Math.clamp((length+1.8-dy)*.64,0,1);
                for (int z=back;z<front;z++) {
                  double pz=(double)z/GRID,dz=pz-base.z;
                  double side=Math.min(limits.maxY-source.y-dy,Math.min(pz-z0,z1-pz));
                  if (side<=0) continue;
                  double slope=dy*up.y+dz*up.z;
                  int first=width,last=-1;
                  for (int x=left;x<right;x++) {
                    double px=(double)x/GRID,dx=px-base.x;
                    double along=dx*up.x+slope;
                    if (along<-.13) continue;
                    double h=along/length;
                    double rx=(dx-up.x*along)/(f.wallX?.67:1),rz=(dz-up.z*along)/(f.wallZ?.67:1);
                    double ry=dy-up.y*along;
                    double r2=(rx*rx+ry*ry+rz*rz)*radial;
                    if (r2>2.16) continue;
                    double margin=Math.min(side,Math.min(px-x0,x1-px));
                    double edge=Math.clamp(margin*3.4,0,1);
                    double hot=h>=1.12 ? 0 : edge*heat*(1.12-h)*FireDetail.attenuation((2.28+h)*r2);
                    double soot=haze==0 ? 0 : edge*haze*FireDetail.attenuation(1.82*r2);
                    if (hot+soot<.006) continue;
                    int old=image.getPixelRGBA(ox+x,oz+z);
                    // A faint old tip should not determine lift or saturate the
                    // colour of a much hotter source that starts above it.
                    int prev=old&255,add=Math.min(255,(int)(hot*239));
                    int red=prev+add*(255-prev)/255;
                    int green=(old>>8)&255;
                    if (prev+add>0) green=(int)((prev*green+add*255*Math.clamp(h,0,1))/(prev+add));
                    else green=255;
                    int blue=Math.max((old>>16)&255,(int)(soot*115));
                    int alpha=Math.max(old>>>24,alphaByte);
                    image.setPixelRGBA(ox+x,oz+z,red|green<<8|blue<<16|alpha<<24);
                    if (red+blue>=3) {
                        first=Math.min(first,x);
                        last=x;
                    }
                  }
                  if (last>=0) {
                      minX=Math.min(minX,first); maxX=Math.max(maxX,last);
                      minY=Math.min(minY,y); maxY=Math.max(maxY,y);
                      minZ=Math.min(minZ,z); maxZ=Math.max(maxZ,z);
                  }
                }
            }
        }
        // The shader samples unwarped fuel before any turbulence. Leave a full
        // cell for trilinear support, but skip all empty padding beyond that.
        occupied=maxX<0 ? null : new AABB(
                bounds.minX+Math.max(0,minX-1)/(double)GRID,
                bounds.minY+Math.max(0,minY-1)/(double)GRID,
                bounds.minZ+Math.max(0,minZ-1)/(double)GRID,
                bounds.minX+Math.min(width-1,maxX+1)/(double)GRID,
                bounds.minY+Math.min(height-1,maxY+1)/(double)GRID,
                bounds.minZ+Math.min(depth-1,maxZ+1)/(double)GRID);
    }

    // R/G and B/A hold two independent random fields and their next Z
    // planes. A single bilinear fetch suffices for each pair of 3-D samples.
    private static void upload() {
        if (noise==null) {
            noise=new DynamicTexture(256,256,false);
            var image=noise.getPixels();
            var random=new Random(731);
            for (int z=0;z<256;z++) for (int x=0;x<256;x++)
                image.setPixelRGBA(x,z,random.nextInt()&0x00ff00ff);
            for (int z=0;z<256;z++) for (int x=0;x<256;x++) {
                int next=image.getPixelRGBA((x+37)&255,(z+17)&255)&0x00ff00ff;
                image.setPixelRGBA(x,z,image.getPixelRGBA(x,z)|next<<8);
            }
            noise.upload();
            noise.setFilter(true,false);
        }
        if (fuel==null) fuel=new DynamicTexture(SIDE,SIDE,false);
        // Regions have fixed offsets for this tick. A camera turn can uncover
        // another region between ticks without resending the other fields.
        var image=fuel.getPixels();
        int start=-1,end=0;
        fuel.bind();
        for (var field:fields) {
            if (!field.visible || field.uploaded) continue;
            if (start>=0 && field.row!=end) {
                image.upload(0,0,start,0,start,SIDE,end-start,true,false,false,false);
                start=-1;
            }
            if (start<0) start=field.row;
            field.fill(image);
            end=field.row+field.rows;
            field.uploaded=true;
        }
        if (start>=0) image.upload(0,0,start,0,start,SIDE,end-start,true,false,false,false);
    }

    // Composite just after clouds, before the smoke sheet. Both passes use
    // this camera's terrain depth, including in a second FPV pass.
    public static void draw(Camera camera,Frustum frustum,Matrix4f modelView,Matrix4f projection,float partial) {
        if (fields.isEmpty() || shader==null) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        boolean any=false,dirty=false;
        for (var field:fields) {
            AABB box=field.uploaded ? field.occupied : field.bounds;
            field.visible=box!=null && frustum.isVisible(box);
            any|=field.visible;
            dirty|=field.visible && !field.uploaded;
        }
        if (!any) return;
        Vec3 eye=camera.getPosition();
        var target=mc.getMainRenderTarget();
        var previous=RenderSystem.getShader();
        int a=RenderSystem.getShaderTexture(0), b=RenderSystem.getShaderTexture(1), c=RenderSystem.getShaderTexture(2);
        try {
            if (dirty) upload();
            var view=new Matrix4f(projection).mul(modelView);
            // Only the pixels behind a flame read the scene depth.
            float x0=1,y0=1,x1=-1,y1=-1;
            for (var f:fields) {
                f.area=f.visible && f.occupied!=null ? FireHeat.area(f.occupied.move(-eye.x,-eye.y,-eye.z),view) : null;
                if (f.area==null) continue;
                x0=Math.min(x0,f.area[0]); y0=Math.min(y0,f.area[1]);
                x1=Math.max(x1,f.area[2]); y1=Math.max(y1,f.area[3]);
            }
            if (x0>=x1 || y0>=y1) return;
            var scene=FireHeat.scratch();
            FireHeat.copy(target,GL30.GL_DEPTH_BUFFER_BIT,x0,y0,x1,y1);
            target.bindWrite(true);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(()->shader);
            RenderSystem.setShaderTexture(0,fuel.getId());
            RenderSystem.setShaderTexture(1,scene.getDepthTextureId());
            RenderSystem.setShaderTexture(2,noise.getId());
            shader.safeGetUniform("InverseView").set(new Matrix4f(view).invert());
            float time=(mc.level.getGameTime()%24000+partial)*.05f;
            shader.safeGetUniform("Flow").set((float)(eye.x%256),(float)(eye.y%256),(float)(eye.z%256),time);
            // Regions are packed nearest first. Blend in reverse order.
            for (int i=fields.size()-1;i>=0;i--) {
                var f=fields.get(i);
                if (f.area!=null) f.render(eye);
            }
        } finally {
            target.bindWrite(true);
            RenderSystem.setShaderTexture(0,a);
            RenderSystem.setShaderTexture(1,b);
            RenderSystem.setShaderTexture(2,c);
            RenderSystem.setShader(()->previous);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
        }
    }

    private void render(Vec3 eye) {
        var box=occupied.move(-eye.x,-eye.y,-eye.z);
        float x0=area[0],y0=area[1],x1=area[2],y1=area[3];
        shader.safeGetUniform("Origin").set((float)(bounds.minX-eye.x),(float)(bounds.minY-eye.y),
                (float)(bounds.minZ-eye.z),(float)GRID);
        shader.safeGetUniform("ClipMin").set((float)box.minX,(float)box.minY,(float)box.minZ);
        shader.safeGetUniform("ClipMax").set((float)box.maxX,(float)box.maxY,(float)box.maxZ);
        shader.safeGetUniform("Grid").set((float)width,(float)height,(float)depth,(float)row);
        var quad=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
        quad.addVertex(x0,y0,0).setUv(.5f+.5f*x0,.5f+.5f*y0);
        quad.addVertex(x1,y0,0).setUv(.5f+.5f*x1,.5f+.5f*y0);
        quad.addVertex(x1,y1,0).setUv(.5f+.5f*x1,.5f+.5f*y1);
        quad.addVertex(x0,y1,0).setUv(.5f+.5f*x0,.5f+.5f*y1);
        BufferUploader.drawWithShader(quad.buildOrThrow());
    }
}
