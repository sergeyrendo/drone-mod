package dev.kvn.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import ru.player.firesystem.api.client.FireClientHooks;
import ru.player.firesystem.block.CharredBlocks;
import ru.player.firesystem.client.particle.PixelFireRenderType;
import ru.player.firesystem.fire.ScorchData;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/** Surface soot only. Charred wood uses the terrain's own textured, fogged geometry. */
public final class FireScorch {
    private static final int RANGE = 32, LIMIT = 384;
    private static final Direction[] SIDES = Direction.values();
    private static final ArrayList<Mark> marks = new ArrayList<>(LIMIT);
    private static WeakReference<ClientLevel> world = new WeakReference<>(null);
    private static Vec3 center = Vec3.ZERO;
    private static long revision, built;
    private record Mark(BlockPos pos, BlockState state, AABB bounds, int faces, int sprite) {}

    private FireScorch() {}

    public static void render(RenderLevelStageEvent event) {
        Minecraft mc = Minecraft.getInstance();
        // Sodium can share a renderer between the pilot and the video feed.
        // Never project player-space decals into goggles, LCD or thermal views.
        if (Display.capturing() || event.getCamera()!=mc.gameRenderer.getMainCamera()
                || event.getLevelRenderer()!=mc.levelRenderer || FireClientHooks.get().thermalCapture()
                || !PixelFireRenderType.ready()) return;
        ClientLevel level = mc.level;
        if (level == null || ScorchData.clientView(level).isEmpty()) {
            marks.clear();
            return;
        }
        Vec3 eye = event.getCamera().getPosition();
        long tick = level.getGameTime();
        if (level != world.get() || revision != ScorchData.revision() || center.distanceToSqr(eye) >= 4
                || tick < built || tick - built >= 10) {
            collect(level, eye, tick);
        }

        double end = Math.min(RANGE, Math.min(mc.options.getEffectiveRenderDistance() * 12,
                RenderSystem.getShaderFogEnd() * 0.85));
        BufferBuilder buffer = null;
        for (int i = 0; i < marks.size(); i++) {
            Mark mark = marks.get(i);
            BlockPos p = mark.pos;
            float strength = 0.52f * FireDetail.fade(p.distToCenterSqr(eye), end);
            if (strength < 0.005f || !event.getFrustum().isVisible(mark.bounds)
                    || !level.hasChunkAt(p) || !event.getLevelRenderer().isSectionCompiled(p)
                    || level.getBlockState(p) != mark.state || ScorchData.level(level,p)<=0) continue;
            float x = (float)(p.getX() + 0.5 - eye.x);
            float y = (float)(p.getY() + 0.5 - eye.y);
            float z = (float)(p.getZ() + 0.5 - eye.z);
            for (Direction side : SIDES) {
                if ((mark.faces & (1 << side.ordinal())) == 0) continue;
                int nx = side.getStepX(), ny = side.getStepY(), nz = side.getStepZ();
                if (x * nx + y * ny + z * nz >= -0.5f) continue;
                if (buffer == null) buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                var sprite = PixelFireRenderType.sprite(mark.sprite);
                // Perpendicular unit vectors with U x V pointing out of the face.
                int ux = nz + ny, uz = -nx, vy = 1 - Math.abs(ny), vz = -Math.abs(ny);
                for (int j = 0; j < 4; j++) {
                    float u = j == 0 || j == 3 ? -0.5f : 0.5f;
                    float v = j < 2 ? -0.5f : 0.5f;
                    buffer.addVertex(x + nx * 0.501f + ux * u, y + ny * 0.501f + vy * v, z + nz * 0.501f + uz * u + vz * v)
                            .setUv(u < 0 ? sprite.getU0() : sprite.getU1(), v < 0 ? sprite.getV1() : sprite.getV0())
                            .setColor(strength, strength, strength, strength);
                }
            }
        }
        if (buffer == null) return;
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        // The atlas masks are opaque greyscale. Interpolate between unmodified terrain
        // and the multiplied mask instead of blackening the entire block at full opacity.
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.DST_COLOR, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE);
        try {
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_PARTICLES);
            BufferUploader.drawWithShader(buffer.buildOrThrow());
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.depthMask(true);
        }
    }

    private static void collect(ClientLevel level, Vec3 eye, long tick) {
        marks.clear();
        if (world.get() != level) world = new WeakReference<>(level);
        center = eye;
        built = tick;
        revision = ScorchData.revision();
        var chunks = ScorchData.clientView(level);
        var origin = BlockPos.containing(eye);
        var neighbor = new BlockPos.MutableBlockPos();
        // Nearest chunk first. Bound work even after a very large structure burns.
        int scanned = 0;
        for (int ring = 0; ring <= 3; ring++) {
            for (int dx = -ring; dx <= ring; dx++) for (int dz = -ring; dz <= ring; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                int cx = (origin.getX() >> 4) + dx, cz = (origin.getZ() >> 4) + dz;
                var chunk = chunks.get(ChunkPos.asLong(cx, cz));
                if (chunk == null || !level.hasChunk(cx, cz)) continue;
                var entries = chunk.long2ByteEntrySet().fastIterator();
                while (entries.hasNext()) {
                    if (++scanned > 2048 || marks.size() >= LIMIT) return;
                    var entry = entries.next();
                    BlockPos p = BlockPos.of(entry.getLongKey());
                    if (p.distToCenterSqr(eye) > (RANGE + 2) * (RANGE + 2)) continue;
                    BlockState state = level.getBlockState(p);
                    if (state.getRenderShape()!=RenderShape.MODEL || !state.isSolidRender(level,p)
                            || !state.isCollisionShapeFullBlock(level,p) || state.getBlock() instanceof CharredBlocks.Log
                            || state.getBlock() instanceof CharredBlocks.Planks) continue;
                    int faces = 0;
                    for (Direction side : SIDES) {
                        neighbor.setWithOffset(p, side);
                        if (!level.getBlockState(neighbor).isSolidRender(level, neighbor)) faces |= 1 << side.ordinal();
                    }
                    // Fire System's pixel_flame atlas has four soot levels and two grain variants.
                    int sprite = 205 + (p.hashCode() & 1) * 4 + Math.clamp(entry.getByteValue() - 1, 0, 3);
                    if (faces != 0) marks.add(new Mark(p, state, new AABB(p), faces, sprite));
                }
            }
        }
    }
}
