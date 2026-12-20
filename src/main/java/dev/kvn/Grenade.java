package dev.kvn;

import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ThrowableItemProjectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;

@Mod.EventBusSubscriber(modid = KvnMod.ID)
public final class Grenade extends ThrowableItemProjectile {
    private static final EntityDataAccessor<Float> RELEASE_YAW =
            SynchedEntityData.defineId(Grenade.class, EntityDataSerializers.FLOAT);

    @Override protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(RELEASE_YAW, 0f);
    }

    public float releaseYaw() { return entityData.get(RELEASE_YAW); }

    // The label in grams is independent of the Minecraft balance values.
    public enum Kind {
        OFSP_25(600, 3.6f, 48, 9, 8, 0.044f, 0.065),
        VOG_17(36, 1.45f, 0, 0, 0, 0.036f, 0.018),
        VOG(50, 1.8f, 36, 7, 6, 0.052f, 0.032);

        public final int grams;
        final float strength, shardDamage, gravity;
        final int shards, reach;
        final double drag;

        Kind(int grams, float strength, int shards, int reach, float shardDamage, float gravity, double drag) {
            this.grams = grams;
            this.strength = strength;
            this.shards = shards;
            this.reach = reach;
            this.shardDamage = shardDamage;
            this.gravity = gravity;
            this.drag = drag;
        }

        public static Kind of(ItemStack stack) {
            return switch (Drum.type(stack)) {
                case 2 -> VOG_17;
                case 3 -> VOG;
                default -> OFSP_25;
            };
        }
    }

    public Grenade(EntityType<? extends Grenade> type, Level level) {
        super(type, level);
    }

    @Override
    protected Item getDefaultItem() {
        return KvnMod.GRENADE.get();
    }

    @Override
    protected Component getTypeName() {
        return getItem().getHoverName();
    }

    void release(Mavic craft, Quaternionf camera) {
        entityData.set(RELEASE_YAW, craft.getYRot());
        setPos(craft.getX(), craft.getY() + 0.025, craft.getZ());
        if (Kind.of(getItem()) != Kind.VOG_17) {
            setDeltaMovement(craft.getDeltaMovement().add(0, -0.06, 0));
            return;
        }

        // Snapshot the crosshair once. Never follow a moving target or use a client-supplied position.
        var lens = MavicCamera.lens(craft, 1, camera);
        Vec3 eye = craft.position().add(lens.x, lens.y, lens.z);
        var forward = camera.transform(new Vector3f(0, 0, 1));
        Vec3 far = eye.add(forward.x * 64, forward.y * 64, forward.z * 64);
        BlockHitResult pick = level().clip(new ClipContext(eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        if (pick.getType() == HitResult.Type.BLOCK && pick.getLocation().y < getY()) {
            setNoGravity(true);
            setDeltaMovement(pick.getLocation().subtract(position()).normalize().scale(0.85));
        } else {
            setDeltaMovement(0, -0.16, 0);
        }
    }

    @Override
    protected float getGravity() {
        return Kind.of(getItem()).gravity;
    }

    @Override
    public void tick() {
        super.tick();
        if (isRemoved()) return;
        // A missed pick (e.g. a block removed in flight) must still fall back to earth.
        if (isNoGravity() && (tickCount >= 80 || isInWater())) setNoGravity(false);
        if (isInWater()) return;
        var velocity = getDeltaMovement();
        if (isNoGravity()) setDeltaMovement(velocity.normalize().scale(0.85));
        else setDeltaMovement(velocity.scale(1.0 / (1.0 + Kind.of(getItem()).drag * velocity.length())));
    }

    @Override
    protected boolean canHitEntity(Entity entity) {
        return !(entity instanceof Mavic) && super.canHitEntity(entity);
    }

    @Override
    protected void onHit(HitResult hit) {
        super.onHit(hit);
        if (level() instanceof ServerLevel server && !isRemoved() && hit.getType() != HitResult.Type.MISS) {
            Vec3 center = hit.getLocation();
            if (hit instanceof BlockHitResult block) {
                center = center.add(Vec3.atLowerCornerOf(block.getDirection().getNormal()).scale(0.035));
            }
            detonate(server, center);
            discard();
        }
    }

    void detonate(ServerLevel server, Vec3 center) {
        Kind kind = Kind.of(getItem());
        // Use vanilla damage and Forge hooks, but replace the white explosion packet with SnAssets.
        Explosion blast = new Explosion(server, this, center.x, center.y, center.z, kind.strength,
                false, Explosion.BlockInteraction.KEEP);
        if (ForgeEventFactory.onExplosionStart(server, blast)) return;
        blast.explode();
        blast.finalizeExplosion(false);
        blast.getHitPlayers().keySet().forEach(player -> player.hurtMarked = true);
        server.playSound(null, center.x, center.y, center.z, SoundEvents.GENERIC_EXPLODE,
                SoundSource.BLOCKS, 4, 1.1f - 0.1f * kind.strength);
        GrenadeBurst.emit(server, this, center, kind);
    }

    @SubscribeEvent
    public static void respectCover(ExplosionEvent.Detonate event) {
        var explosion = event.getExplosion();
        if (explosion.getDirectSourceEntity() instanceof Grenade) {
            // Vanilla adds one point of damage even if exposure is zero.
            event.getAffectedEntities().removeIf(e -> e instanceof LivingEntity
                    && Explosion.getSeenPercent(explosion.getPosition(), e) == 0);
        }
    }
}
