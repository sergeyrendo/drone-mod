package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;

/** One networked body for both door halves. Clients interpolate the server pose. */
public final class FallingDoor extends Entity {
    private static final EntityDataAccessor<BlockState> LOWER=SynchedEntityData.defineId(FallingDoor.class,EntityDataSerializers.BLOCK_STATE);
    private static final EntityDataAccessor<BlockState> UPPER=SynchedEntityData.defineId(FallingDoor.class,EntityDataSerializers.BLOCK_STATE);
    private static final EntityDataAccessor<Quaternionf> ROTATION=SynchedEntityData.defineId(FallingDoor.class,EntityDataSerializers.QUATERNION);
    private final Quaternionf previous=new Quaternionf(), current=new Quaternionf();
    private Vec3 target;
    private DoorMotion body;
    private final List<AABB> obstacles=new ArrayList<>();
    private final Shapes.DoubleLineConsumer collectBox=(x0,y0,z0,x1,y1,z1)->
            obstacles.add(new AABB(x0,y0,z0,x1,y1,z1));
    private int remaining=180, soundDelay;
    final List<ItemStack> drops=new ArrayList<>();

    public FallingDoor(EntityType<? extends FallingDoor> type,Level level) {
        super(type,level);
        noPhysics=true;
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder data) {
        data.define(LOWER,Blocks.AIR.defaultBlockState());
        data.define(UPPER,Blocks.AIR.defaultBlockState());
        data.define(ROTATION,new Quaternionf());
    }

    public BlockState lower() { return entityData.get(LOWER); }
    public BlockState upper() { return entityData.get(UPPER); }
    AABB bodyBounds() { return body.bounds(); }
    boolean settled() { return body.resting; }
    public Quaternionf orientation(float t) { return previous.slerp(current,t,new Quaternionf()); }
    @Override public AABB getBoundingBoxForCulling() { return new AABB(position(),position()).inflate(1.15); }
    @Override public boolean ignoreExplosion(Explosion explosion) { return true; }
    @Override public boolean isAttackable() { return false; }

    void release(BlockPos base,BlockState lower,BlockState upper,BlockHitResult hit,Vec3 flight) {
        entityData.set(LOWER,lower);
        entityData.set(UPPER,upper);
        AABB shape=lower.getShape(level(),base).bounds();
        Vec3 pivot=shape.getCenter().add(0,0.5,0);
        setPos(Vec3.atLowerCornerOf(base).add(pivot));
        body=new DoorMotion(position(),shape);
        Direction facing=lower.getValue(DoorBlock.FACING);
        boolean right=lower.getValue(DoorBlock.HINGE)==DoorHingeSide.RIGHT;
        if (lower.getValue(DoorBlock.OPEN)) facing=right ? facing.getCounterClockWise() : facing.getClockWise();
        Vec3 across=Vec3.atLowerCornerOf((right ? facing.getCounterClockWise() : facing.getClockWise()).getNormal());
        Vec3 direction=flight.lengthSqr()>1e-8 ? flight.normalize() : Vec3.atLowerCornerOf(hit.getDirection().getOpposite().getNormal());
        body.launch(hit.getLocation(),direction,across,!DoorBlock.isWoodenDoor(lower));
    }

    void playBreak() {
        level().playSound(null,getX(),getY(),getZ(),lower().getSoundType(level(),blockPosition(),this).getBreakSound(),
                SoundSource.BLOCKS,1.4f,0.76f);
    }

    @Override public void lerpTo(double x,double y,double z,float yaw,float pitch,int steps) {
        target=new Vec3(x,y,z);
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide) {
            if (target!=null) {
                setPos(target);
                target=null;
            }
            previous.set(current);
            current.set(entityData.get(ROTATION));
            if (tickCount==1) previous.set(current);
            return;
        }
        if (body==null || --remaining<=0) {
            for (ItemStack stack:drops) Block.popResource(level(),blockPosition(),stack);
            discard();
            return;
        }
        if (body.resting) {
            if (tickCount%10!=0 || !level().noCollision(this,body.bounds().move(0,-0.035,0))) return;
            body.resting=false;
        }
        for (var shape:level().getBlockCollisions(this,body.searchBounds())) shape.forAllBoxes(collectBox);
        body.advance(obstacles,isInWater());
        obstacles.clear();
        setPos(body.center);
        entityData.set(ROTATION,new Quaternionf(body.rotation));
        if (body.impact>0.17 && tickCount>=soundDelay) {
            soundDelay=tickCount+4;
            level().playSound(null,getX(),getY(),getZ(),lower().getSoundType(level(),blockPosition(),this).getFallSound(),
                    SoundSource.BLOCKS,(float)Math.min(1.3,body.impact*1.8),0.78f);
        }
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.put("Lower",NbtUtils.writeBlockState(lower()));
        tag.put("Upper",NbtUtils.writeBlockState(upper()));
        tag.putInt("Remaining",remaining);
        if (body!=null) {
            tag.put("Spin",newDoubleList(body.spin.x,body.spin.y,body.spin.z));
            tag.put("Travel",newDoubleList(body.velocity.x,body.velocity.y,body.velocity.z));
            var q=body.rotation;
            tag.put("PanelRotation",newFloatList(q.x,q.y,q.z,q.w));
        }
        ListTag loot=new ListTag();
        for (var stack:drops) if (!stack.isEmpty()) loot.add(stack.save(registryAccess()));
        tag.put("Drops",loot);
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        var blocks=registryAccess().lookupOrThrow(Registries.BLOCK);
        entityData.set(LOWER,NbtUtils.readBlockState(blocks,tag.getCompound("Lower")));
        entityData.set(UPPER,NbtUtils.readBlockState(blocks,tag.getCompound("Upper")));
        remaining=Math.clamp(tag.getInt("Remaining"),1,180);
        drops.clear();
        for (Tag stack:tag.getList("Drops",Tag.TAG_COMPOUND)) ItemStack.parse(registryAccess(),stack).ifPresent(drops::add);
        var shape=lower().getShape(level(),blockPosition());
        if (shape.isEmpty()) return;
        body=new DoorMotion(position(),shape.bounds());
        var spin=tag.getList("Spin",Tag.TAG_DOUBLE);
        var speed=tag.getList("Travel",Tag.TAG_DOUBLE);
        var q=tag.getList("PanelRotation",Tag.TAG_FLOAT);
        body.spin=new Vec3(spin.getDouble(0),spin.getDouble(1),spin.getDouble(2));
        body.velocity=new Vec3(speed.getDouble(0),speed.getDouble(1),speed.getDouble(2));
        if (q.size()==4) body.restore(new Quaternionf(q.getFloat(0),q.getFloat(1),q.getFloat(2),q.getFloat(3)));
        entityData.set(ROTATION,new Quaternionf(body.rotation));
    }
}
