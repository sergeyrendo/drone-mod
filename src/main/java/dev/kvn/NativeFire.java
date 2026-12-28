package dev.kvn;

import dev.kvn.mixin.FireCellAccess;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.player.firesystem.fire.FireConfig;
import ru.player.firesystem.fire.FireMaterials;
import ru.player.firesystem.fire.WorldFire;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;

/** Server thread only. Minecraft reads and mutations stay here, fire dynamics in native/src/fire.rs. */
public final class NativeFire {
    public interface World {
        void kvn$remove(long key);
        void kvn$clear(BlockPos pos);
        DamageSource kvn$smoke(ServerLevel level);
    }

    static { NativeLoader.load(); }
    private static native boolean solve(ByteBuffer buffer, int cells, int targets, float windX, float windZ,
                                        float spread, boolean glass);

    private static final Direction[] FACES = Direction.values();
    // ABI v3. 20 floats per cell including eight indices, 8 floats per shared material.
    private static final int BATCH = 128, CELL = 20, MAT = 8, BASE = BATCH * CELL, TARGETS = BATCH * 8;
    private static final int BURN_OUT = 1, EXTINGUISH = 2, CONTACT = 4, SMOKE = 8;
    private final ByteBuffer buffer = ByteBuffer.allocateDirect((BASE + TARGETS * MAT) * Float.BYTES)
            .order(ByteOrder.nativeOrder());
    private final FloatBuffer rows = buffer.asFloatBuffer();
    private final Long2IntOpenHashMap indices = new Long2IntOpenHashMap(TARGETS);
    private final long[] targets = new long[TARGETS];
    private final BlockState[] materials = new BlockState[TARGETS], states = new BlockState[BATCH];
    private final BlockPos[] positions = new BlockPos[BATCH];
    private final FireCellAccess[] batch = new FireCellAccess[BATCH];
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private long[] keys = new long[BATCH];
    private int contactBudget, smokeBudget;

    public NativeFire() { indices.defaultReturnValue(-1); }

    /** Seed the surviving, exposed rim of a hit. Spread and burnout remain
     * the responsibility of the ordinary world fire solver. */
    public static void igniteImpact(ServerLevel level,Entity source,Vec3 point) {
        if (!FireConfig.enabled() || !level.getGameRules().getBoolean(GameRules.RULE_DOFIRETICK)) return;
        var origin=BlockPos.containing(point);
        if (!level.hasChunkAt(origin) || !level.getFluidState(origin).isEmpty()) return;
        Player player=source instanceof Drone drone ? drone.operator()
                : source instanceof Grenade grenade && grenade.getOwner() instanceof Player owner ? owner : null;
        int remaining=source instanceof Grenade ? 2 : 5;
        double radius=source instanceof Grenade ? 1.85 : 3.15;
        var fire=WorldFire.get(level);
        for (var cursor:BlockPos.withinManhattan(origin,3,3,3)) {
            if (cursor.distToCenterSqr(point)>radius*radius || !level.hasChunkAt(cursor)
                    || !level.getWorldBorder().isWithinBounds(cursor)) continue;
            var state=level.getBlockState(cursor);
            if (state.isAir() || !state.getFluidState().isEmpty() || !FireMaterials.burnable(state,level,cursor)
                    || fire.burning(cursor) || player!=null && !level.mayInteract(player,cursor)) continue;
            var hit=level.clip(new ClipContext(point,Vec3.atCenterOf(cursor),ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.ANY,source));
            if (hit.getType()!=HitResult.Type.MISS && !cursor.equals(hit.getBlockPos())) continue;
            if (fire.igniteBlock(level,cursor.immutable(),1) && --remaining==0) break;
        }
    }

    public static void stain(ServerLevel level, BlockPos pos, boolean surface) {
        if (!surface) WorldFire.soot(level, pos, 2);
        BlockPos below = pos.below();
        BlockState state = level.getBlockState(below);
        if (FireMaterials.scorchable(state, level, below)) WorldFire.soot(level, below, 2);
    }

    public void step(ServerLevel level, long time, Vec3 wind, boolean allowSpread, WorldFire data, World world,
                     Long2ObjectOpenHashMap<FireCellAccess> cells, Long2FloatOpenHashMap heat) {
        if (time % 200 == 0 && !heat.isEmpty()) {
            var it = heat.long2FloatEntrySet().fastIterator();
            while (it.hasNext()) {
                var entry = it.next();
                float residual = entry.getFloatValue() * 0.7f;
                if (residual < 0.05f) it.remove();
                else entry.setValue(residual);
            }
        }
        if (cells.isEmpty()) return;
        int total = cells.size();
        if (keys.length < total) keys = new long[Math.max(total, keys.length * 2)];
        cells.keySet().toLongArray(keys);
        contactBudget = time % 20 == 0 ? 160 : 0;
        smokeBudget = time % 20 == 0 ? 48 : 0;
        float spread = allowSpread ? (float)FireConfig.spread() : 0;
        int count = 0;
        // Snapshot keys, never a live iterator across callbacks into Minecraft.
        // Newly ignited blocks cannot propagate until the following step.
        for (int i = 0; i < total; i++) {
            long key = keys[i];
            FireCellAccess cell = cells.get(key);
            if (cell == null || !level.hasChunk(BlockPos.getX(key) >> 4, BlockPos.getZ(key) >> 4)) continue;
            sample(level, time, wind, data, cells, heat, count++, cell);
            if (count == BATCH) {
                flush(level, data, world, cells, heat, wind, spread, count);
                count = 0;
            }
        }
        if (count != 0) flush(level, data, world, cells, heat, wind, spread, count);
    }

    private void sample(ServerLevel level, long time, Vec3 wind, WorldFire data,
                        Long2ObjectOpenHashMap<FireCellAccess> cells, Long2FloatOpenHashMap heat,
                        int index, FireCellAccess cell) {
        int row = index * CELL;
        batch[index] = cell;
        BlockPos pos = positions[index] = BlockPos.of(cell.kvn$key());
        BlockState state = states[index] = level.getBlockState(pos);
        boolean surface = cell.kvn$surface();
        int flammability = surface ? 0 : FireMaterials.flammability(state, level, pos);
        boolean invalid = surface ? !state.getCollisionShape(level, pos).isEmpty() : flammability <= 0;
        rows.put(row, cell.kvn$power()).put(row+1, cell.kvn$peak()).put(row+2, cell.kvn$age())
                .put(row+3, cell.kvn$fuel()).put(row+4, cell.kvn$capacity());
        rows.put(row+7, flammability).put(row+11, level.random.nextInt(1 << 24));
        for (int i = 12; i < CELL; i++) rows.put(row+i,-1);
        int open = 0, cluster = 0;
        invalid |= state.getFluidState().is(FluidTags.WATER);
        for (Direction face : FACES) {
            if (invalid) break;
            cursor.setWithOffset(pos, face);
            if (!level.hasChunkAt(cursor)) continue;
            BlockState neighbor = level.getBlockState(cursor);
            if (neighbor.getFluidState().is(FluidTags.WATER)) { invalid = true; break; }
            boolean empty = neighbor.isAir() || neighbor.getCollisionShape(level, cursor).isEmpty();
            if (surface && face == Direction.DOWN && empty) { invalid = true; break; }
            if (empty) open++;
            if (cells.containsKey(cursor.asLong())) { cluster++; continue; }
            if (neighbor.isAir()) continue;
            int target = material(level, data, heat, neighbor, 0);
            rows.put(row + 12 + face.ordinal(), target);
        }
        int flags = surface ? 1 : 0;
        if (invalid) flags |= 4;
        else if (level.isRaining() && (level.isRainingAt(pos.above()) || level.isRainingAt(pos))) flags |= 2;
        rows.put(row+5, flags).put(row+6, open).put(row+8, cluster);
        if (invalid) return;

        // Stagger expensive secondary probes. Stop soot at the first obstruction.
        int phase = Long.hashCode(cell.kvn$key()) + (int)(time/5);
        if ((phase & 3) == 0 && cell.kvn$power() > 0.2f && !level.canSeeSky(pos.above())) {
            for (int h = 2; h <= 14; h++) {
                cursor.set(pos.getX() + Math.round(wind.x*h*0.35), pos.getY()+h,
                        pos.getZ() + Math.round(wind.z*h*0.35));
                if (!level.hasChunkAt(cursor)) break;
                BlockState s = level.getBlockState(cursor);
                if (s.isAir() || s.getCollisionShape(level,cursor).isEmpty()) continue;
                if (!cells.containsKey(cursor.asLong())) rows.put(row+18,material(level,data,heat,s,0));
                break;
            }
        }
        if (surface && cell.kvn$generation() < 6 && !level.canSeeSky(pos)) {
            cursor.setWithOffset(pos,FACES[2+(phase & 3)]);
            if (level.hasChunkAt(cursor) && level.isEmptyBlock(cursor) && !cells.containsKey(cursor.asLong())) {
                BlockPos floor = cursor.below();
                if (!level.getBlockState(floor).getCollisionShape(level,floor).isEmpty())
                    rows.put(row+19,material(level,data,heat,level.getBlockState(cursor),index+1));
            }
        } else if ((phase & 3) == 1 && wind.horizontalDistanceSqr() > 0.36) {
            for (int h=1; h<=4; h++) {
                cursor.set(pos.getX()+Math.round(wind.x*h),pos.getY()+1,pos.getZ()+Math.round(wind.z*h));
                if (!level.hasChunkAt(cursor)) break;
                BlockState s=level.getBlockState(cursor);
                if (s.isAir()) continue;
                if (h>1 && !cells.containsKey(cursor.asLong())) rows.put(row+19, material(level,data,heat,s,0));
                break;
            }
        }
    }

    private int material(ServerLevel level, WorldFire data, Long2FloatOpenHashMap heat, BlockState state, int source) {
        long key = cursor.asLong();
        int known = indices.get(key);
        if (known >= 0) return known;
        int kind = source > 0 ? 3 : FireMaterials.glass(state) ? 1 : FireMaterials.meltable(state) ? 2 : 0;
        int flam = FireMaterials.flammability(state,level,cursor);
        if (kind == 0 && flam == 0 && !FireMaterials.scorchable(state,level,cursor)) return -1;
        int index = indices.size();
        indices.put(key,index);
        targets[index] = key;
        materials[index] = state;
        int row = BASE + index*MAT;
        rows.put(row,kind).put(row+1,flam).put(row+2,data.scorch(cursor)).put(row+3,heat.get(key))
                .put(row+4,0).put(row+5,0).put(row+6,0).put(row+7,source);
        return index;
    }

    private void flush(ServerLevel level, WorldFire data, World world, Long2ObjectOpenHashMap<FireCellAccess> cells,
                       Long2FloatOpenHashMap heat, Vec3 wind, float spread, int count) {
        int size = indices.size();
        try {
            if (!solve(buffer,count,size,(float)wind.x,(float)wind.z,spread,FireConfig.glass()))
                throw new IllegalStateException("Invalid KVN fire buffer layout");
            for (int i=0; i<count; i++) {
                FireCellAccess cell = batch[i];
                if (cells.get(cell.kvn$key()) != cell) continue;
                BlockPos pos = positions[i];
                int row = i*CELL;
                int action = (int)rows.get(row+10);
                if (action == EXTINGUISH || level.getBlockState(pos) != states[i]) {
                    world.kvn$remove(cell.kvn$key());
                    if (!cell.kvn$surface() && level.getBlockState(pos) != states[i]) world.kvn$clear(pos);
                    continue;
                }
                cell.kvn$power(rows.get(row));
                cell.kvn$peak(rows.get(row+1));
                cell.kvn$age((int)rows.get(row+2));
                cell.kvn$fuel((int)rows.get(row+3));
                if (action == BURN_OUT) {
                    world.kvn$remove(cell.kvn$key());
                    if (cell.kvn$surface()) {
                        WorldFire.soot(level,pos.below(),3);
                    } else if (FireConfig.burnOut()) {
                        BlockState after = FireMaterials.burnt(states[i],level.random,cell.kvn$peak());
                        world.kvn$clear(pos);
                        if (level.setBlock(pos,after,Block.UPDATE_ALL))
                            AshLayer.settle(level,after.isAir() ? pos : pos.above());
                    }
                    continue;
                }
                if (!cell.kvn$surface() && data.scorch(pos) < (int)rows.get(row+9))
                    WorldFire.soot(level,pos,(int)rows.get(row+9));
                if ((action & CONTACT) != 0 && contactBudget > 0) {
                    contactBudget--;
                    AABB box = cell.kvn$surface() ? new AABB(pos).setMaxY(pos.getY()+0.5+cell.kvn$power())
                            : new AABB(pos).inflate(0.25);
                    for (var entity : level.getEntitiesOfClass(LivingEntity.class,box)) {
                        if (entity.fireImmune()) continue;
                        entity.setRemainingFireTicks(Math.max(entity.getRemainingFireTicks(),80));
                        entity.hurt(level.damageSources().inFire(),1+cell.kvn$power());
                    }
                }
                if ((action & SMOKE) != 0 && smokeBudget > 0 && !level.canSeeSky(pos.above())) {
                    smokeBudget--;
                    for (var entity : level.getEntitiesOfClass(LivingEntity.class,new AABB(pos).inflate(6,3,6)))
                        if (entity.getEyeY() >= pos.getY()+0.6 && !level.canSeeSky(BlockPos.containing(entity.getEyePosition())))
                            entity.hurt(world.kvn$smoke(level),0.3f+cell.kvn$power()*0.4f);
                }
            }
            for (int i=0; i<size; i++) {
                int row=BASE+i*MAT;
                long key=targets[i];
                int action=(int)rows.get(row+4);
                float residual = rows.get(row+3);
                if (action == 0 && residual == 0 && rows.get(row+6) == 0) continue;
                cursor.set(key);
                if (cells.containsKey(key) || !level.hasChunkAt(cursor) || level.getBlockState(cursor)!=materials[i]) {
                    heat.remove(key);
                    continue;
                }
                if (action == 0 && residual > 0) heat.put(key,residual);
                else heat.remove(key);
                if (rows.get(row+6)>rows.get(row+2) && action!=2 && action!=3)
                    WorldFire.soot(level,cursor,(int)rows.get(row+6));
                if (action == 0) continue;
                BlockPos pos=cursor.immutable();
                switch (action) {
                    case 1 -> data.igniteBlock(level,pos,rows.get(row+5));
                    case 2 -> { world.kvn$clear(pos); level.destroyBlock(pos,false); }
                    case 3 -> {
                        world.kvn$clear(pos);
                        level.setBlock(pos,FireMaterials.melted(level,materials[i]),Block.UPDATE_ALL);
                    }
                    case 4 -> WorldFire.weaken(level,pos,1);
                    case 5 -> {
                        FireCellAccess from = batch[(int)rows.get(row+7)-1];
                        data.igniteSurface(level,pos,(int)rows.get(row+5),from.kvn$smoke(),(byte)(from.kvn$generation()+1));
                    }
                }
            }
        } finally {
            indices.clear();
            Arrays.fill(batch,0,count,null);
        }
    }
}
