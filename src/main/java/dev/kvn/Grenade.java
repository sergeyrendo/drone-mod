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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

@EventBusSubscriber(modid = KvnMod.ID)
public final class Grenade extends ThrowableItemProjectile {
    private final double[] motion = new double[3];
    private static final EntityDataAccessor<Float> RELEASE_YAW =
            SynchedEntityData.defineId(Grenade.class, EntityDataSerializers.FLOAT);

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(RELEASE_YAW, 0f);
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
            adjustVelocity(pick.getLocation().subtract(position()));
        } else {
            setDeltaMovement(0, -0.16, 0);
        }
    }

    @Override
    protected double getDefaultGravity() {
        return Kind.of(getItem()).gravity;
    }

    @Override
    public void tick() {
        super.tick();
        if (isRemoved()) return;
        // A missed pick (e.g. a block removed in flight) must still fall back to earth.
        if (isNoGravity() && (tickCount >= 80 || isInWater())) setNoGravity(false);
        if (isInWater()) return;
        adjustVelocity(getDeltaMovement());
    }

    private void adjustVelocity(Vec3 velocity) {
        NativeCommon.grenadeVelocity(motion, velocity.x, velocity.y, velocity.z, Kind.of(getItem()).drag, isNoGravity());
        setDeltaMovement(motion[0], motion[1], motion[2]);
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
        // Keep vanilla damage and NeoForge hooks while sending our custom particle packet.
        Explosion blast = new Explosion(server, this, center.x, center.y, center.z, kind.strength,
                false, Explosion.BlockInteraction.KEEP);
        if (EventHooks.onExplosionStart(server, blast)) return;
        blast.explode();
        blast.finalizeExplosion(false);
        blast.getHitPlayers().keySet().forEach(player -> player.hurtMarked = true);
        server.playSound(null, center.x, center.y, center.z, SoundEvents.GENERIC_EXPLODE.value(),
                SoundSource.BLOCKS, 4, 1.1f - 0.1f * kind.strength);
        GrenadeBurst.emit(server, this, center, kind);
    }

    @SubscribeEvent
    public static void respectCover(ExplosionEvent.Detonate event) {
        var explosion = event.getExplosion();
        if (explosion.getDirectSourceEntity() instanceof Grenade) {
            // Vanilla adds one point of damage even if exposure is zero.
            event.getAffectedEntities().removeIf(e -> e instanceof LivingEntity
                    && Explosion.getSeenPercent(explosion.center(), e) == 0);
        }
    }
}
