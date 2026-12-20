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
    private static final int SIZE = NativeClient.MAP_WIDTH;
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
            // Previous heights, current heights, then RGB samples (replaced with shaded ABGR).
            int[] scanline = new int[SIZE * 3];
            var pixels=texture.getPixels();
            for (int j=0;j<SIZE;j++) {
                int z=Mth.floor(origin.z+((2*j+1.0)/SIZE-1)*range);
                for (int i=0;i<SIZE;i++) {
                    int wx=Mth.floor(origin.x+((2*i+1.0)/SIZE-1)*range);
                    if (level.getChunkSource().hasChunk(wx >> 4, z >> 4)) {
                        int h = level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, z) - 1;
                        var state = level.getBlockState(pos.set(wx, h, z));
                        scanline[SIZE + i] = h;
                        scanline[2 * SIZE + i] = state.getMapColor(level, pos).col & 0xFFFFFF;
                    } else {
                        scanline[2 * SIZE + i] = -1;
                    }
                }
                NativeClient.shade(scanline, j, z, origin.x, range);
                for (int i = 0; i < SIZE; i++) pixels.setPixelRGBA(i, j, scanline[2 * SIZE + i]);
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
