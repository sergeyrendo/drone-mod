package dev.kvn;

import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ThrowableItemProjectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ExplosionEvent;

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

    // Grams drive the tooltip and visuals. Strength and damage are Minecraft balance values.
    public enum Kind {
        OFSP_25(600, 3.6f, 48, 9, 8, 0.044f, 0.065),
        VOG_17(36, 1.45f, 0, 0, 0, 0.036f, 0.018),
        VOG(50, 1.8f, 36, 7, 6, 0.052f, 0.032),
        // PG-7V and PG-7VL fills from GICHD, Explosive Ordnance Guide, 3rd ed., pp. 109–110.
        PG_7(390, 2.0f),
        PG_7VL(1030, 2.8f),
        // Approximate charge from S. Fedoseev, Weapons of Modern Infantry, part II.
        TBG_7V(1800, 4.2f);

        public final int grams;
        final float strength, shardDamage, gravity;
        final int shards, reach;
        final double drag;

        // Swift-only charges never fly as independent projectiles.
        Kind(int grams, float strength) {
            this(grams, strength, 0, 0, 0, 0, 0);
        }

        Kind(int grams, float strength, int shards, int reach, float shardDamage, float gravity, double drag) {
            this.grams = grams;
            this.strength = strength;
            this.shards = shards;
            this.reach = reach;
            this.shardDamage = shardDamage;
            this.gravity = gravity;
            this.drag = drag;
        }

        public boolean shaped() {
            return this == PG_7 || this == PG_7VL;
        }

        public float particleSize() {
            // Preserve the existing small grenade effects and use OFSP as the Swift reference.
            return switch (this) {
                case VOG -> 2.18f;
                case VOG_17 -> 1.58f;
                default -> 3.45f * (float)Math.cbrt((double)grams / OFSP_25.grams);
            };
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

    boolean release(Mavic craft, int slot) {
        // Use the loaded round's world-space centre before it leaves the drum.
        for (var part : new Airframe(craft, 1).boxes()) {
            if (part.part != OrientedBox.Part.POD || part.index != slot) continue;
            entityData.set(RELEASE_YAW, craft.getYRot());
            double bottom = Math.max(craft.getY() + 0.001, part.center.y - getBbHeight() / 2);
            setPos(part.center.x, bottom, part.center.z);
            setDeltaMovement(craft.getDeltaMovement().add(0, -0.06, 0));
            return true;
        }
        return false;
    }

    @Override
    protected double getDefaultGravity() {
        return Kind.of(getItem()).gravity;
    }

    @Override
    public void tick() {
        super.tick();
        if (isRemoved() || isInWater()) return;
        Vec3 velocity = getDeltaMovement();
        NativeCommon.grenadeVelocity(motion, velocity.x, velocity.y, velocity.z, Kind.of(getItem()).drag);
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
        GrenadeBurst.detonate(server, this, getOwner(), center, Kind.of(getItem()));
    }

    @SubscribeEvent
    public static void respectCover(ExplosionEvent.Detonate event) {
        var explosion = event.getExplosion();
        if (explosion.getDirectSourceEntity() instanceof Grenade || explosion.getDirectSourceEntity() instanceof Swift) {
            // Vanilla adds one point of damage even if exposure is zero.
            event.getAffectedEntities().removeIf(e -> e instanceof LivingEntity
                    && Explosion.getSeenPercent(explosion.center(), e) == 0);
        }
    }
}
