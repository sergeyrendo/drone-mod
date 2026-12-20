package dev.kvn.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** North-up underlay sampled strictly from chunks already on the client. */
final class SkyTerrain implements AutoCloseable {
    private static final int SIZE = 192;
    private final DynamicTexture texture = new DynamicTexture(SIZE,SIZE,false);
    private final ResourceLocation key = Minecraft.getInstance().getTextureManager().register("kvn_sky_map",texture);
    private Vec3 center = Vec3.ZERO;
    private int scale;
    private long next;

    void draw(GuiGraphics gui,int x,int y,int size,Vec3 origin,int range) {
        var level=Minecraft.getInstance().level;
        if (level==null) return;
        if (scale!=range || level.getGameTime()>=next || origin.distanceToSqr(center)>4) {
            next=level.getGameTime()+20;
            center=origin;
            scale=range;
            var pos=new BlockPos.MutableBlockPos();
            int[] north=new int[SIZE];
            var pixels=texture.getPixels();
            for (int j=0;j<SIZE;j++) {
                int west=0;
                int z=Mth.floor(origin.z+((2*j+1.0)/SIZE-1)*range);
                for (int i=0;i<SIZE;i++) {
                    int wx=Mth.floor(origin.x+((2*i+1.0)/SIZE-1)*range);
                    int color=0xff211912;
                    if (level.hasChunkAt(pos.set(wx,level.getMinBuildHeight(),z))) {
                        int h=level.getHeight(Heightmap.Types.WORLD_SURFACE,wx,z)-1;
                        var state=level.getBlockState(pos.set(wx,h,z));
                        int rgb=state.getMapColor(level,pos).col;
                        int slope=i*j==0?0:Mth.clamp(2*h-west-north[i],-4,4);
                        double light=0.34+0.045*slope+(((wx*31^z*117)&7)-3)*0.006;
                        int red=10+(int)((rgb>>16&255)*light);
                        int green=12+(int)((rgb>>8&255)*light*0.86);
                        int blue=13+(int)((rgb&255)*light*0.77);
                        color=0xff000000|blue<<16|green<<8|red;
                        north[i]=west=h;
                    }
                    pixels.setPixelRGBA(i,j,color);
                }
            }
            texture.upload();
        }
        gui.blit(key,x,y,0,0,size,size,size,size);
        gui.fill(x,y,x+size,y+size,0x34061218);
    }

    @Override public void close() {
        Minecraft.getInstance().getTextureManager().release(key);
    }
}
