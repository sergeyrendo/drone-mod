package dev.kvn;

import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.Explosion;

/** One explosion and one source for vanilla, protection mods and Voxel Trauma. */
public final class PantsirDamage extends DamageSource {
    private final Entity hit;
    private boolean applying;

    PantsirDamage(Entity weapon,Player owner,Entity hit) {
        super(weapon.damageSources().explosion(weapon,owner).typeHolder(),weapon,owner);
        this.hit=hit;
    }

    public boolean direct(Entity victim) { return applying && victim==hit; }

    @Override public boolean is(TagKey<DamageType> tag) {
        return applying && tag==DamageTypeTags.BYPASSES_COOLDOWN || super.is(tag);
    }

    EntityBasedExplosionDamageCalculator calculator() {
        var weapon=getDirectEntity();
        boolean missile=weapon instanceof PantsirMissile;
        return new EntityBasedExplosionDamageCalculator(weapon) {
            @Override public boolean shouldDamageEntity(Explosion blast,Entity victim) {
                if (!super.shouldDamageEntity(blast,victim)) return false;
                if (victim!=hit || !(victim instanceof LivingEntity) || missile && !(victim instanceof Player)) return true;
                // The detonation event has already filtered the victims. Apply
                // the direct hit in place of radial damage, keeping knockback.
                // Only this call can ignore hurt cooldown between the four rounds.
                applying=true;
                try {
                    victim.hurt(PantsirDamage.this,missile ? 100f : 10f);
                } finally {
                    applying=false;
                }
                return false;
            }
        };
    }
}
