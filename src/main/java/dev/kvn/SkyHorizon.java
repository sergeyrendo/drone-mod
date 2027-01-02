package dev.kvn;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Surface heights of chunks that aren't loaded, so that a hill or a town between the radar and
 * a distant aircraft hides it. A visited chunk gives the heights from its save, buildings included,
 * any other the relief its generator would make. No chunk is loaded or created for this. */
@EventBusSubscriber(modid = KvnMod.ID)
final class SkyHorizon {
    private static final int CAPACITY=32768, WAITING=1024;
    private static final Map<ServerLevel,SkyHorizon> LEVELS=new IdentityHashMap<>();

    /** First free Y of every column. A chunk that only exists in the generator has one height. */
    private record Surface(short[] heights,int top) {
        static Surface of(short... heights) {
            int top=Short.MIN_VALUE;
            for (short h:heights) top=Math.max(top,h);
            return new Surface(heights,top);
        }
        static Surface of(ChunkAccess chunk) {
            var heights=new short[256];
            for (int i=0;i<256;i++) heights[i]=(short)(chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,i&15,i>>4)+1);
            return of(heights);
        }
        int at(int x,int z) { return heights.length==1 ? top : heights[x+z*16]; }
    }

    private final ServerLevel level;
    private final Path regions;
    private final Long2ObjectLinkedOpenHashMap<Surface> known=new Long2ObjectLinkedOpenHashMap<>();
    private final LongOpenHashSet waiting=new LongOpenHashSet();

    private SkyHorizon(ServerLevel level) {
        this.level=level;
        regions=DimensionType.getStorageFolder(level.dimension(),level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region");
    }

    /** Null on the client and under a bedrock roof, where a height map says nothing about the view. */
    static SkyHorizon of(Level level) {
        return level instanceof ServerLevel server && !server.dimensionType().hasCeiling()
                ? LEVELS.computeIfAbsent(server,SkyHorizon::new) : null;
    }

    /** The part of the ray over one chunk. The heights of a new chunk arrive within a few ticks. */
    SkyRadar.Sight across(int chunkX,int chunkZ,Vec3 from,Vec3 to) {
        long key=ChunkPos.asLong(chunkX,chunkZ);
        // At the edge of a loaded area a chunk stays in memory, newer than its save.
        var near=level.getChunkSource().getChunkForLighting(chunkX,chunkZ);
        var surface=near instanceof ImposterProtoChunk full ? Surface.of(full.getWrapped()) : known.getAndMoveToLast(key);
        if (surface==null) {
            request(key);
            return SkyRadar.Sight.UNKNOWN;
        }
        int x=chunkX*16, z=chunkZ*16;
        var d=to.subtract(from);
        double enter=Math.max(0,Math.max(slab(from.x,d.x,x,false),slab(from.z,d.z,z,false)));
        double exit=Math.min(1,Math.min(slab(from.x,d.x,x,true),slab(from.z,d.z,z,true)));
        if (enter>exit || from.y+d.y*(d.y<0 ? exit : enter)>=surface.top) return SkyRadar.Sight.CLEAR;
        int steps=Math.max(1,Mth.ceil(d.horizontalDistance()*(exit-enter)));
        for (int i=0;i<=steps;i++) {
            double t=Mth.lerp(i/(double)steps,enter,exit);
            int column=surface.at(Mth.clamp(Mth.floor(from.x+d.x*t)-x,0,15),Mth.clamp(Mth.floor(from.z+d.z*t)-z,0,15));
            if (from.y+d.y*t<column) return SkyRadar.Sight.BLOCKED;
        }
        return SkyRadar.Sight.CLEAR;
    }

    private static double slab(double start,double delta,int min,boolean exit) {
        if (Math.abs(delta)<1e-9) return exit ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        double a=(min-start)/delta, b=(min+16-start)/delta;
        return exit ? Math.max(a,b) : Math.min(a,b);
    }

    private void request(long key) {
        if (waiting.size()>=WAITING || !waiting.add(key)) return;
        var pos=new ChunkPos(key);
        CompletableFuture.supplyAsync(()->Files.exists(regions.resolve("r."+pos.getRegionX()+"."+pos.getRegionZ()+".mca")),
                Util.backgroundExecutor()).thenCompose(visited->{
            // Looking into a region nobody has visited would leave an empty file in the save.
            if (!visited) return CompletableFuture.completedFuture(null);
            var fields=new CollectFields(new FieldSelector("Heightmaps",LongArrayTag.TYPE,
                    Heightmap.Types.MOTION_BLOCKING.getSerializationKey()));
            return level.getChunkSource().chunkScanner().scanChunk(pos,fields)
                    .handle((done,error)->error==null ? saved(fields.getResult()) : null);
        }).thenApplyAsync(saved->saved==null ? Surface.of((short)generated(pos)) : saved,Util.backgroundExecutor())
                .whenCompleteAsync((surface,error)->{
            waiting.remove(key);
            // A generator that cannot answer must not be asked again every tick.
            if (!known.containsKey(key)) remember(key,error==null ? surface : Surface.of((short)level.getMinBuildHeight()));
        },level.getServer());
    }

    private void remember(long key,Surface surface) {
        known.putAndMoveToLast(key,surface);
        while (known.size()>CAPACITY) known.removeFirst();
    }

    private Surface saved(Tag root) {
        if (!(root instanceof CompoundTag chunk)) return null;
        long[] packed=chunk.getCompound("Heightmaps").getLongArray(Heightmap.Types.MOTION_BLOCKING.getSerializationKey());
        int bits=Mth.ceillog2(level.getHeight()+1);
        // Absent until the chunk has passed its terrain stages, or in the format of an old version.
        if (packed.length!=(256+64/bits-1)/(64/bits)) return null;
        var data=new SimpleBitStorage(bits,256,packed);
        var heights=new short[256];
        for (int i=0;i<256;i++) heights[i]=(short)(data.get(i)+level.getMinBuildHeight());
        return Surface.of(heights);
    }

    private int generated(ChunkPos pos) {
        var source=level.getChunkSource();
        int x=pos.getMinBlockX()+8, z=pos.getMinBlockZ()+8;
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator noise))
            return source.getGenerator().getBaseHeight(x,z,Heightmap.Types.WORLD_SURFACE_WG,level,source.randomState());
        // The same surface as getBaseHeight, several times faster: that one also fills in every
        // block with its water, which a target crossing the sky far away has no time for.
        var settings=noise.generatorSettings().value();
        var shape=settings.noiseSettings().clampToHeightAccessor(level);
        var density=source.randomState().router().finalDensity();
        int cell=shape.getCellHeight(), sea=Math.max(settings.seaLevel(),shape.minY());
        double above=-1;
        for (int y=shape.minY()+shape.height();y>=sea;y-=cell) {
            double here=density.compute(new DensityFunction.SinglePointContext(x,y,z));
            if (here>0) return y+Mth.ceil(cell*here/(here-above));
            above=Math.min(here,-1e-9);
        }
        return sea;
    }

    // While loaded, the chunk itself is checked. Afterwards it may hold new buildings,
    // and its save may not be on the disk yet.
    @SubscribeEvent public static void unload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel server)) return;
        var horizon=of(server);
        if (horizon==null) return;
        horizon.remember(event.getChunk().getPos().toLong(),Surface.of(event.getChunk()));
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel server) LEVELS.remove(server);
    }
}
