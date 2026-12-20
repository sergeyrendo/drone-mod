package dev.kvn.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.math.Axis;
import dev.kvn.KvnMod;
import dev.kvn.Drone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import xaero.common.XaeroMinimapSession;
import xaero.common.minimap.region.MinimapChunk;
import xaero.common.minimap.region.MinimapTile;

/** North-up, one pixel per block. Xaero tiles take precedence over streamed terrain. */
final class XaeroDisplay {
    private static final ResourceLocation MAP = ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "mavic/minimap");
    private static final int WIDTH = 96, HEIGHT = 50;
    private static DynamicTexture texture;
    private static int lastEntity = -1;
    private static long nextUpdate;

    static void reset() {
        lastEntity = -1;
        if (texture != null) {
            Minecraft.getInstance().getTextureManager().release(MAP);
            texture = null;
        }
    }

    static void draw(GuiGraphics g, Drone craft) {
        var session = XaeroMinimapSession.getCurrentSession();
        if (session == null || session.getModMain().getSettings().minimapDisabled()) return;
        var processor = session.getMinimapProcessor();
        if (processor == null || processor.getNoMinimapMessageReceived()) return;
        var writer = processor.getMinimapWriter();
        if (writer == null || writer.getLoadedBlocks() == null) return;
        var mc = Minecraft.getInstance();
        if (texture == null) {
            texture = new DynamicTexture(WIDTH, HEIGHT, true);
            mc.getTextureManager().register(MAP, texture);
        }
        long now = craft.level().getGameTime();
        if (lastEntity != craft.getId() || now >= nextUpdate) {
            lastEntity = craft.getId();
            nextUpdate = now + 3;
            var image = texture.getPixels();
            int left = craft.getBlockX() - WIDTH/2, top = craft.getBlockZ() - HEIGHT/2;
            image.fillRect(0, 0, WIDTH, HEIGHT, 0xff2e2119);
            if (craft.distanceToSqr(mc.player) > 64 * 64) terrain(image, craft, left, top);
            update(image, writer.getLoadedBlocks(), left, top);
            texture.upload();
        }

        g.pose().pushPose();
        g.pose().translate(26,398,0);
        g.pose().scale(2,2,1);
        g.fill(-1,-1,WIDTH+1,HEIGHT+1,0x78101921);
        g.blit(MAP, 0, 0, 0f, 0f, WIDTH, HEIGHT, WIDTH, HEIGHT);
        g.fill(0, 0, 11, 12, 0xca10181e);
        g.drawString(mc.font, "N", 3, 2, 0xffffffff, false);
        int x = Mth.clamp(WIDTH/2 + mc.player.getBlockX() - craft.getBlockX(), 6, WIDTH-6);
        int y = Mth.clamp(HEIGHT/2 + mc.player.getBlockZ() - craft.getBlockZ(), 6, HEIGHT-6);
        g.fill(x-6, y-6, x+6, y+6, 0xff1a1b22);
        g.fill(x-5, y-5, x+5, y+5, 0xffffbe3e);
        g.drawString(mc.font, "H", x-3, y-4, 0xff141820, false);
        g.pose().translate(WIDTH/2, HEIGHT/2, 0);
        g.pose().mulPose(Axis.ZP.rotationDegrees(craft.getYRot()));
        for (int i=0; i<6; i++) g.fill(i-6, 2*i-5, 6-i, 2*i-3, 0xff062031);
        for (int i=0; i<4; i++) g.fill(i-4, 2*i-4, 4-i, 2*i-2, 0xff37caff);
        g.pose().popPose();
    }

    // Xaero's loaded tile window follows the pilot. Fill gaps from chunks already
    // received for the camera, without requesting additional terrain or writing map data.
    private static void terrain(NativeImage image, Drone craft, int left, int top) {
        var level = craft.level();
        var pos = new BlockPos.MutableBlockPos();
        for (int cx = left >> 4; cx <= (left + WIDTH - 1) >> 4; cx++) {
            for (int cz = top >> 4; cz <= (top + HEIGHT - 1) >> 4; cz++) {
                var chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                for (int x = Math.max(left, cx * 16); x < Math.min(left + WIDTH, cx * 16 + 16); x++) {
                    for (int z = Math.max(top, cz * 16); z < Math.min(top + HEIGHT, cz * 16 + 16); z++) {
                        int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
                        pos.set(x, y, z);
                        var color = chunk.getBlockState(pos).getMapColor(level, pos);
                        if (color != MapColor.NONE) image.setPixelRGBA(x-left, z-top, color.calculateRGBColor(MapColor.Brightness.NORMAL));
                    }
                }
            }
        }
    }

    private static void update(NativeImage image, MinimapChunk[][] loaded, int left, int top) {
        // Xaero stores its daylight colours in the first lighting layer.
        final int light = 0;
        for (MinimapChunk[] row : loaded) {
            if (row == null) continue;
            for (MinimapChunk chunk : row) {
                if (chunk == null) continue;
                for (int i=0; i<MinimapChunk.SIZE_TILES; i++) for (int j=0; j<MinimapChunk.SIZE_TILES; j++) {
                    MinimapTile tile = chunk.getTile(i, j);
                    if (tile == null || !tile.hasTerrain()) continue;
                    int dx = tile.getX()*16 - left, dz = tile.getZ()*16 - top;
                    if (dx >= WIDTH || dz >= HEIGHT || dx <= -16 || dz <= -16) continue;
                    for (int x=Math.max(0,-dx); x<Math.min(16, WIDTH-dx); x++) {
                        for (int z=Math.max(0,-dz); z<Math.min(16, HEIGHT-dz); z++) {
                            int abgr = 0xff000000 | tile.getBlue(light,x,z)<<16 | tile.getGreen(light,x,z)<<8 | tile.getRed(light,x,z);
                            image.setPixelRGBA(dx+x, dz+z, abgr);
                        }
                    }
                }
            }
        }
    }
}
