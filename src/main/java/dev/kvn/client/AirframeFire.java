package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.GeranWreck;
import dev.kvn.Hornet;
import dev.kvn.KvnMod;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.joml.Quaternionf;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Fire on an aircraft that was shot down, on its torn wing and on the wreck. Bullet holes alone never burn.
 * The tongues are the hot gas of DronePlume, the soot behind them is the smoke of the missile trails.
 */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
final class AirframeFire extends TextureSheetParticle {
    private static final Map<Hornet, State> aircraft = new WeakHashMap<>();
    private static final int RANGE = 256;
    private static int tongues;
    private final float radius, phase, heat;

    private static final class State {
        int torn;
        Vec3 last;
    }

    private AirframeFire(ClientLevel level, Vec3 p, Vec3 motion, float radius, SpriteSet textures) {
        super(level, p.x, p.y, p.z);
        xd = motion.x;
        yd = motion.y;
        zd = motion.z;
        this.radius = radius;
        friction = .86f;
        gravity = -.05f;
        hasPhysics = false;
        lifetime = 7 + random.nextInt(6);
        phase = random.nextFloat() * Mth.TWO_PI;
        heat = .82f + .18f * random.nextFloat();
        setSprite(textures.get(random.nextInt(5), PlumeDeck.LAST_FRAME));
        tongues++;
    }

    static void clear() {
        aircraft.clear();
        tongues = 0;
    }

    @SubscribeEvent public static void tick(EntityTickEvent.Post event) {
        if (!(event.getEntity().level() instanceof ClientLevel)) return;
        if (event.getEntity() instanceof Hornet plane) fly(plane);
        else if (event.getEntity() instanceof GeranWreck wreck) wreck(wreck);
    }

    private static void fly(Hornet plane) {
        int torn = plane.torn();
        var state = aircraft.get(plane);
        if (state == null) {
            // A wing that was already gone when the aircraft came into view has long since landed.
            aircraft.put(plane, state = new State());
            state.torn = torn;
        }
        for (int side = 1; side >= -1; side -= 2)
            if ((torn & ~state.torn & (side > 0 ? 1 : 2)) != 0) HornetDebris.loseWing(plane, side);
        state.torn = torn;
        if (!plane.burning() || plane.isRemoved()) {
            state.last = null;
            return;
        }
        var variant = plane.variant();
        double length = variant.extents().z;
        // Torn fuel lines at the root of the lost wing, otherwise the engine bay.
        Vec3 seat = torn == 0 || torn == 3 ? new Vec3(0, .1, (variant.fpvWing() ? .45 : -.5) * length)
                : new Vec3((torn == 1 ? 1 : -1) * variant.wingRoot(), .04, variant.fpvWing() ? .3 * length : -.1 * length);
        Vec3 at = point(plane, seat);
        burn(state.last == null || state.last.distanceToSqr(at) > 100 ? at : state.last, at, plane.getDeltaMovement(),
                variant.geran() ? 1 : .6f, 1, plane.getId());
        state.last = at;
    }

    private static Vec3 point(Hornet plane, Vec3 local) {
        var pose = plane.modelPose(1);
        return plane.position().add(0, plane.variant().pivot(), 0).add(pose.offset())
                .add(rotate(pose.rotation(), local));
    }

    private static Vec3 rotate(Quaternionf q, Vec3 v) { return new Vec3(q.transform(v.toVector3f())); }

    private static void wreck(GeranWreck wreck) {
        long age = wreck.age();
        if (wreck.variant() == null || age < 0 || age > GeranWreck.SMOKE_TICKS) return;
        float flame = 1 - age / (float)GeranWreck.FLAME_TICKS;
        int torn = wreck.torn();
        Vec3 seat = torn == 1 || torn == 2 ? new Vec3(torn == 1 ? .55 : -.55, .05, -.4) : new Vec3(0, .1, -1.5);
        Vec3 at = wreck.position().add(0, GeranWreck.BELLY, 0).add(rotate(wreck.orientation(1), seat));
        if (flame > 0) burn(at, at, Vec3.ZERO, .55f + .45f * flame, flame, wreck.getId());
        else if (age % 3 == 0) soot(at, Vec3.ZERO, .42f, .42f * (1 - age / (float)GeranWreck.SMOKE_TICKS), 90);
    }

    /** One tick of fire along the path of its seat. */
    static void burn(Vec3 from, Vec3 to, Vec3 motion, float size, float strength, int id) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || SkyParticles.clusters() == null) return;
        double range = SkyEffectView.range(mc, to);
        if (range > RANGE) return;
        var mode = mc.options.particles().get();
        boolean low = mode == ParticleStatus.MINIMAL || range > 110, full = mode == ParticleStatus.ALL && range < 56;
        double path = from.distanceTo(to);
        var random = mc.level.random;
        int flames = Mth.clamp(Mth.ceil(path / ((full ? .3 : low ? 1.3 : .55) * size)), 1, full ? 11 : low ? 3 : 6);
        for (int i = 0; i < flames && tongues < 400; i++) {
            if (random.nextFloat() > .35f + strength) continue;
            Vec3 at = to.lerp(from, (i + random.nextDouble() * .6) / flames).offsetRandom(random, .16f * size);
            // The gas leaves with part of the speed of the aircraft, so the fire streams out behind it.
            Vec3 drift = motion.scale(.38).add(0, .035 + .03 * random.nextDouble(), 0).offsetRandom(random, .06f);
            mc.particleEngine.add(new AirframeFire(mc.level, at, drift,
                    size * (.4f + .3f * random.nextFloat()) * (.55f + .45f * strength), SkyParticles.clusters()));
        }
        int clouds = Mth.clamp(Mth.ceil(path / ((full ? .55 : low ? 2.1 : 1) * size)), 1, full ? 6 : low ? 2 : 4);
        if (path < .3 && (mc.level.getGameTime() + id) % (low ? 4 : 2) != 0) clouds = 0;
        for (int i = 0; i < clouds; i++) {
            Vec3 at = to.lerp(from, (i + random.nextDouble()) / clouds).offsetRandom(random, .2f * size);
            soot(at, motion.scale(.16).offsetRandom(random, .05f), size * (path < .3 ? .6f : .85f + .45f * random.nextFloat()), .58f,
                    low ? 70 : 110 + random.nextInt(60));
        }
        if ((mc.level.getGameTime() + id & 1) == 0) FireHeat.flash(to, 2.2f * size * strength, 7 * size, 4);
    }

    private static void soot(Vec3 at, Vec3 drift, float size, float density, int ticks) {
        int grey = 26 + Minecraft.getInstance().level.random.nextInt(22);
        PantsirSmoke.emit(at, drift.add(0, .05, 0), size, ticks, grey + 4 << 16 | grey + 1 << 8 | grey, density);
    }

    @Override public void remove() {
        if (isAlive()) tongues--;
        super.remove();
    }
    @Override public ParticleRenderType getRenderType() { return SkyParticles.SMOKE; }
    @Override public int getLightColor(float partial) { return LightTexture.FULL_BRIGHT; }
    @Override public AABB getRenderBoundingBox(float partial) { return getBoundingBox().inflate(2 * radius); }

    @Override public void render(VertexConsumer out, Camera camera, float partial) {
        float t = (age + partial) / lifetime;
        if (t >= 1) return;
        var eye = camera.getPosition();
        float x = (float)(Mth.lerp(partial, xo, this.x) - eye.x);
        float y = (float)(Mth.lerp(partial, yo, this.y) - eye.y);
        float z = (float)(Mth.lerp(partial, zo, this.z) - eye.z);
        float d2 = x * x + y * y + z * z;
        float size = radius * (.55f + 1.15f * t - .5f * t * t * t);
        float hot = heat * (1 - .78f * t) * (.94f + .06f * Mth.sin(phase + 9 * t));
        float density = 3.1f * (1 - t * t) * Math.min(1, 6 * t + .35f);
        float spin = phase + 1.3f * t;
        int half = d2 < 24 * 24 ? 2 : d2 < 70 * 70 ? 1 : 0;
        if (t < .6f) SkyDust.volume(out, camera, sprite, x, y, z, size * .6f, 1.1f, -spin, half > 0 ? 1 : 0, density,
                DronePlume.temperature(Math.min(1, hot * 1.3f)), LightTexture.FULL_BRIGHT);
        SkyDust.volume(out, camera, sprite, x, y, z, size, 1.16f, spin, half, density,
                DronePlume.temperature(hot), LightTexture.FULL_BRIGHT);
    }
}
