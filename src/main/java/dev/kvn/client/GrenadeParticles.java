package dev.kvn.client;

import dev.kvn.Grenade;
import dev.kvn.GrenadeBurst;
import dev.kvn.FlightNoise;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.ParticleStatus;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class GrenadeParticles {
    @SubscribeEvent
    public static void register(RegisterParticleProvidersEvent event) {
        for (var entry : java.util.List.of(KvnMod.FLASH, KvnMod.FLAME, KvnMod.SMOKE, KvnMod.DEBRIS, KvnMod.SPARK)) {
            event.registerSpriteSet(entry.get(), sprites -> {
                if (entry == KvnMod.FLAME) GeranBoost.flare = sprites;
                return (type, level, x, y, z, dx, dy, dz) ->
                        new Sprite(level, x, y, z, dx, dy, dz, sprites, type);
            });
        }
    }

    public static void play(GrenadeBurst burst) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        float scale=burst.kind().particleSize() / Grenade.Kind.OFSP_25.particleSize();
        if (burst.impact() != null) {
            if (burst.origin()==GrenadeBurst.Origin.KVN) FiberCable.impact((int)burst.impact().round());
            var sound=FlightNoise.Blast.of(burst).sound();
            var point=burst.center().add(burst.impact().vector().scale(.08));
            DroneAudio.detonation(mc,sound,point,1,burst.impact().kind());
            SkyParticles.aircraftBlast(burst.center(),burst.impact().round(),
                    SkyParticles.AIRFRAME_BLAST_SCALE*GrenadeBurst.FPV_SCALE,burst.impact());
            return;
        }
        Vec3 p = burst.center();
        // The existing missile impact shares this packet with Mavic drops.
        if (burst.iglaImpact()) {
            DroneAudio.explosion(mc,KvnMod.DROP_BLAST,p,scale,!DroneAudio.surface(mc,p,.45));
            iglaFlash(p);
            return;
        }
        DroneAudio.detonation(mc,FlightNoise.Blast.of(burst).sound(),p,scale,DroneAudio.contact(mc,p,.45));
        // Mavic releases use the ordinary grenade packet, including the
        // authoritative fragment paths. Use the same volume as the other drones.
        SkyParticles.aircraftBlast(p,mc.level.getGameTime(),scale,null);
        var engine = mc.particleEngine;
        ParticleStatus setting = mc.options.particles().get();
        int step = setting == ParticleStatus.MINIMAL ? 4 : setting == ParticleStatus.DECREASED ? 2 : 1;
        for (int i = 0; i < burst.paths().size(); i += step) {
            Vec3 path = burst.paths().get(i);
            if (path.lengthSqr() < 0.04) continue;
            var spark = engine.createParticle(KvnMod.SPARK.get(), p.x, p.y, p.z, path.x, path.y, path.z);
            if (spark != null && burst.kind() == Grenade.Kind.OFSP_25) spark.scale(2.2f);
        }
    }

    // Original short Igla flash, embers and rising smoke. No second drone plume.
    public static void iglaFlash(Vec3 p) {
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        float size=Grenade.Kind.OFSP_25.particleSize();
        FireHeat.flash(p.add(0,.36,0),3,11,6);
        var engine=mc.particleEngine;
        var random=mc.level.random;
        var flash=engine.createParticle(KvnMod.FLASH.get(),p.x,p.y+size*.26,p.z,size,0,0);
        if (flash!=null) {
            flash.setLifetime(5);
            flash.setColor(1,.87f,.55f);
        }
        var setting=mc.options.particles().get();
        int step=setting==ParticleStatus.MINIMAL ? 4 : setting==ParticleStatus.DECREASED ? 2 : 1;
        for (int i=0;i<size*15;i+=step) {
            double a=random.nextDouble()*Mth.TWO_PI;
            double radius=size*(.03+random.nextDouble()*.12);
            double dx=Math.cos(a)*radius, dz=Math.sin(a)*radius;
            if (i<size*8) engine.createParticle(KvnMod.SPARK.get(),p.x,p.y+.08,p.z,
                    dx*8,.35+random.nextDouble()*size,dz*8);
            if ((i/step)%4==0) engine.createParticle(KvnMod.SMOKE.get(),p.x+dx,p.y+.08,p.z+dz,
                    dx*.58,.055+random.nextDouble()*.11,dz*.58);
        }
    }

    private static final class Sprite extends TextureSheetParticle {
        private final SpriteSet frames;
        private final SimpleParticleType type;
        private final float initialSize;

        Sprite(ClientLevel level, double x, double y, double z, double dx, double dy, double dz,
               SpriteSet frames, SimpleParticleType type) {
            super(level, x, y, z);
            this.frames = frames;
            this.type = type;
            xd = dx;
            yd = dy;
            zd = dz;
            roll = oRoll = random.nextFloat() * Mth.TWO_PI;
            if (type == KvnMod.FLASH.get()) {
                lifetime = 8;
                quadSize = (float) dx;
                xd = zd = 0;
                yd = 0.04;
                hasPhysics = false;
            } else if (type == KvnMod.FLAME.get()) {
                lifetime = 10 + random.nextInt(5);
                friction = 0.89f;
                quadSize = 1.45f + random.nextFloat() * 0.9f;
                setColor(1, 0.52f, 0.12f);
            } else if (type == KvnMod.SPARK.get()) {
                lifetime = Math.max(2, Mth.ceil(Math.sqrt(dx*dx + dy*dy + dz*dz) * 1.5));
                xd /= lifetime;
                yd /= lifetime;
                zd /= lifetime;
                friction = 1;
                hasPhysics = false; // The packet already ends at the first hit.
                quadSize = 0.115f + random.nextFloat() * 0.08f;
                setColor(1, 0.76f, 0.32f);
                roll = oRoll = 0;
            } else if (type == KvnMod.SMOKE.get()) {
                lifetime = 30 + random.nextInt(16);
                gravity = -0.035f;
                friction = 0.92f;
                quadSize = 1.26f + random.nextFloat() * 0.72f;
                setColor(0.33f, 0.30f, 0.27f);
                alpha = 0;
            } else {
                lifetime = 12 + random.nextInt(9);
                quadSize = 0.068f + random.nextFloat() * 0.127f;
                gravity = 1;
                friction = 0.96f;
            }
            initialSize = quadSize;
            if (type == KvnMod.DEBRIS.get()) pickSprite(frames);
            else setSpriteFromAge(frames);
        }

        @Override public void tick() {
            super.tick();
            if (!isAlive()) return;
            float t = (float) age / lifetime;
            if (type != KvnMod.DEBRIS.get()) setSpriteFromAge(frames);
            if (type == KvnMod.SMOKE.get()) {
                alpha = 0.78f * Math.min(1, age / 7f) * (1 - t);
                quadSize = initialSize * (0.55f + t * 1.45f);
            } else if (type == KvnMod.FLASH.get()) {
                quadSize = initialSize * (0.78f + t * 0.52f);
                alpha = 1 - t * t;
            } else if (type == KvnMod.FLAME.get()) {
                gCol *= 0.92f;
                bCol *= 0.8f;
                alpha = 1 - t;
            } else if (type == KvnMod.DEBRIS.get()) {
                oRoll = roll;
                roll += 0.35f;
            } else alpha = 1 - t * t;
        }

        @Override public int getLightColor(float partial) {
            return type == KvnMod.FLASH.get() || type == KvnMod.FLAME.get() || type == KvnMod.SPARK.get()
                    ? LightTexture.FULL_BRIGHT : super.getLightColor(partial);
        }

        @Override public ParticleRenderType getRenderType() {
            if (VoxyView.active()) return type==KvnMod.SMOKE.get() ? SkyParticles.SMOKE : SkyParticles.GAS;
            return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
        }
    }
}
