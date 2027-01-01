package dev.kvn;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Short-lived chunk requests shared by all rounds of one SkyRanger. */
final class SkyRoute {
    private static final TicketType<Integer> PATH = TicketType.create("kvn_sky_path",Integer::compare,48);
    private static final TicketType<Integer> CONTACT = TicketType.create("kvn_sky_contact",Integer::compare,20);
    private static final TicketType<Integer> MISSILE = TicketType.create("kvn_pantsir_flight",Integer::compare,12);

    /** Terrain loaded in front of a distant contact, so that it can hide behind a building there. */
    private static final double COVER = 256;

    static void follow(ServerLevel level,PantsirMissile missile,Vec3 next) {
        // A terrain-only ticket is insufficient for a ticking entity.
        var chunk=new ChunkPos(BlockPos.containing(next));
        if (missile.tickCount%4==0 || !chunk.equals(missile.chunkPosition()))
            level.getChunkSource().addRegionTicket(MISSILE,chunk,2,missile.getId());
    }
    private final Long2LongOpenHashMap refresh = new Long2LongOpenHashMap();
    private long tick = Long.MIN_VALUE;
    private int budget, renewals;

    void lock(ServerLevel level,SkyRanger sky,Vec3 center,Vec3 motion,SkyBallistics.Solution solution) {
        // Entity ticking only at the selected contact, never across the search area.
        if (sky.tickCount%5==0) {
            var chunks = level.getChunkSource();
            chunks.addRegionTicket(CONTACT,new ChunkPos(BlockPos.containing(center)),2,sky.getId());
        }
        var pivot=sky.camera(SkyRanger.GUNNER,1);
        if (solution.inRange()) {
            Vec3 impact=center.add(motion.scale(solution.ticks()));
            request(level,sky,pivot,impact);
            // Start the next strip before a crossing aircraft moves the lead
            // point over a chunk edge. Avoid loading the area between both rays.
            if (motion.horizontalDistanceSqr()>0.01) {
                Vec3 ahead=impact.add(motion.scale(6));
                request(level,sky,pivot,SkyBallistics.limit(pivot,pivot,ahead));
            }
        }
        // Up to the gun range the whole beam is kept loaded. Beyond it only both ends
        // are: a crossing target would otherwise make the server generate every chunk
        // of a sector several kilometres wide.
        var radar=sky.radarOrigin(1);
        var beam=center.subtract(radar);
        double distance=beam.length();
        if (distance<=SkyRadar.RANGE) request(level,sky,radar,center);
        else {
            request(level,sky,radar,radar.add(beam.scale((SkyRadar.RANGE-COVER)/distance)));
            request(level,sky,center,center.subtract(beam.scale(COVER/distance)));
        }
    }

    // Terrain requests need FULL only. Crossing the chunk grid instead of sampling
    // at fixed intervals includes narrow diagonal crossings at chunk corners.
    void request(ServerLevel level,SkyRanger sky,Vec3 from,Vec3 to) {
        if (tick!=level.getGameTime()) {
            tick=level.getGameTime();
            budget=8;
            renewals=16;
            if ((tick&31)==0 || refresh.size()>512) refresh.values().removeIf((long time)->time+24<=tick);
        }
        if (budget==0) return;
        long now=tick;
        BlockGetter.traverseBlocks(column(from),column(to),level,(world,pos)->{
            int x=pos.getX(),z=pos.getZ();
            long key=ChunkPos.asLong(x,z);
            long renew=refresh.getOrDefault(key,Long.MIN_VALUE);
            if (renew>now) return null;
            var chunk=new ChunkPos(x,z);
            if (!world.getWorldBorder().isWithinBounds(chunk)) return Boolean.FALSE;
            // Refreshing a live ticket must not starve new terrain requests.
            boolean live=renew+24>now;
            if (live && renewals==0) return null;
            if (live) renewals--; else budget--;
            world.getChunkSource().addRegionTicket(PATH,chunk,0,sky.getId());
            refresh.put(key,now+24);
            return budget==0 ? Boolean.FALSE : null;
        },world->Boolean.TRUE);
    }

    private static Vec3 column(Vec3 p) { return new Vec3(p.x/16,0,p.z/16); }

    static boolean ready(Level level,Vec3 from,Vec3 to) {
        var chunks=level.getChunkSource();
        int x=SectionPos.blockToSectionCoord(from.x), z=SectionPos.blockToSectionCoord(from.z);
        if (x==SectionPos.blockToSectionCoord(to.x) && z==SectionPos.blockToSectionCoord(to.z))
            return chunks.getChunkNow(x,z)!=null;
        return BlockGetter.traverseBlocks(column(from),column(to),chunks,(source,pos)->
                source.getChunkNow(pos.getX(),pos.getZ())==null ? Boolean.FALSE : null,source->Boolean.TRUE);
    }
}
