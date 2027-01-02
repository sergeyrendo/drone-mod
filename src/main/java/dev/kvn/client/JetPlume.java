package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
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
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.joml.Vector3f;

import java.util.WeakHashMap;

/**
 * The exhaust flame of the Geran-4, drawn with SnAssets sprites. Its outline is a leaf: as wide as the
 * nozzle at the root, widest at a third of its length, then closing to a point. Length, brightness and
 * colour come from the revs, the flame and the fuel of the simulated engine, not from the throttle.
 */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class JetPlume extends TextureSheetParticle {
    private static final WeakHashMap<Hornet, Long> plumes = new WeakHashMap<>();
    private static SpriteSet sprites;
    // Order of jet_plume.json.
    private static final int SOLID = 0, GLOW = 1, CLUSTER = 2, FIRE = 4, LAST = 10;

    // Half of the width at every twentieth of the length, in nozzle radii.
    private static final float[] OUTLINE = {1, 1.13f, 1.22f, 1.285f, 1.33f, 1.35f, 1.35f, 1.325f, 1.28f, 1.215f, 1.13f,
            1.03f, .92f, .81f, .70f, .59f, .475f, .36f, .24f, .12f, 0};
    static final float NOZZLE = .112f;

    private final Hornet wing;
    private float oldRevs, revs, oldFlame, flame, oldFuel, fuel, oldMetal, metal;

    private JetPlume(ClientLevel level, Hornet wing) {
        super(level, wing.getX(), wing.getY(), wing.getZ());
        this.wing = wing;
        hasPhysics = false;
        // An engine that was already running when it came into view has hot metal.
        oldRevs = revs = wing.jetRevs();
        oldFlame = flame = wing.jetFlame();
        oldFuel = fuel = wing.jetFuel();
        oldMetal = metal = wing.flightTicks() > 0 ? heat(flame, fuel) * revs : 0;
        setSprite(sprites.get(SOLID, LAST));
    }

    @SubscribeEvent public static void register(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(KvnMod.JET_PLUME.get(), frames -> {
            sprites = frames;
            return (type, level, x, y, z, dx, dy, dz) -> null;
        });
    }

    @SubscribeEvent public static void follow(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Hornet wing) || !wing.variant().jet()
                || !(wing.level() instanceof ClientLevel level) || sprites == null || wing.jetFlame() <= .01f) return;
        // A heartbeat also restores the plume after a particle engine flush.
        Long tick = plumes.get(wing);
        if (tick == null || level.getGameTime() - tick > 3) {
            plumes.put(wing, level.getGameTime());
            Minecraft.getInstance().particleEngine.add(new JetPlume(level, wing));
        }
    }

    /** Half width of the flame at a share of its length, in nozzle radii. */
    static float outline(float along) {
        float at = Mth.clamp(along, 0, 1) * (OUTLINE.length - 1);
        int i = Math.min((int)at, OUTLINE.length - 2);
        return Mth.lerp(at - i, OUTLINE[i], OUTLINE[i + 1]);
    }

    /** Fuel that the shaft has not caught up with yet: a light-up or an opened throttle. */
    static float surplus(float revs, float fuel) {
        return Mth.clamp(fuel - .2f - .8f * Math.max(0, revs - .33f) / .67f, 0, 1);
    }

    /** Length of the flame in blocks. At cruising revs the proportions are those of the outline, 4.3 to 1. */
    static float length(float revs, float flame, float fuel) {
        return 2 * NOZZLE * Mth.sqrt(Mth.clamp(flame, 0, 1)) * (1.95f + 4 * revs * revs + 2 * surplus(revs, fuel));
    }

    static float heat(float flame, float fuel) { return flame * (.35f + .65f * fuel); }

    // The centre of the nozzle rim in the exported mesh.
    private Vec3 nozzle(float partial) {
        var pose = wing.modelPose(partial);
        return wing.getPosition(partial).add(0, wing.variant().pivot(), 0).add(pose.offset())
                .add(new Vec3(pose.rotation().transform(new Vector3f(0, -.0077f, -1.745f).mul(wing.variant().scale()))));
    }

    @Override public void tick() {
        oldRevs = revs;
        oldFlame = flame;
        oldFuel = fuel;
        oldMetal = metal;
        if (wing.isRemoved() || flame <= .01f && wing.jetFlame() <= .01f && metal < .02f) {
            plumes.remove(wing);
            remove();
            return;
        }
        plumes.put(wing, level.getGameTime());
        // The synced slots move in steps of a hundredth. Take the steps out.
        revs += .6f * (wing.jetRevs() - revs);
        float before = flame;
        flame += .7f * (wing.jetFlame() - flame);
        fuel += .6f * (wing.jetFuel() - fuel);
        float load = heat(flame, fuel) * revs;
        metal += (load > metal ? .075f : .03f) * (load - metal);
        Vec3 p = nozzle(1);
        setPos(p.x, p.y, p.z);
        var mc = Minecraft.getInstance();
        double range = SkyEffectView.range(mc, p);
        if (flame > .15f && (wing.flightTicks() & 1) == 0 && range < 48) FireHeat.flash(p, 1.5f * load, 4, 3);
        // Cold kerosene smokes until the whole ring of flame has caught.
        if (wing.flightTicks() < 0 && flame > before + .005f && flame < .97f && range < 128) {
            var back = new Vec3(wing.modelPose(1).rotation().transform(new Vector3f(0, 0, -1)));
            int puffs = mc.options.particles().get() == ParticleStatus.ALL && range < 64 ? 2 : 1;
            for (int i = 0; i < puffs; i++)
                PantsirSmoke.exhaust(p.add(back.scale(.2 + .35 * random.nextDouble())),
                        back.scale(.16 + .1 * random.nextDouble()).add(0, .02, 0).offsetRandom(random, .03f),
                        .2f + .14f * random.nextFloat(), 26 + random.nextInt(14), 0xb9b4ab, .34f * (1 - flame * .6f));
        }
    }

    @Override public ParticleRenderType getRenderType() { return SkyParticles.SMOKE; }
    @Override public int getLightColor(float partial) { return LightTexture.FULL_BRIGHT; }
    @Override public AABB getRenderBoundingBox(float partial) { return wing.getBoundingBox().inflate(4); }

    @Override public void render(VertexConsumer out, Camera camera, float partial) {
        if (wing.isRemoved()) return;
        Vec3 rim = nozzle(partial).subtract(camera.getPosition());
        double distance = rim.length();
        if (distance < .12) return;
        var basis = wing.modelPose(partial).rotation();
        Vec3 axis = new Vec3(basis.transform(new Vector3f(0, 0, -1)));
        Vec3 right = new Vec3(basis.transform(new Vector3f(1, 0, 0))), up = axis.cross(right);
        if (distance < 96) hotMetal(out, rim, axis, right, up, Mth.lerp(partial, oldMetal, metal), distance);
        float n = Mth.lerp(partial, oldRevs, revs), lit = Mth.lerp(partial, oldFlame, flame), feed = Mth.lerp(partial, oldFuel, fuel);
        if (lit <= .01f) return;
        float t = (level.getGameTime() + wing.getId() * 37L) % 24000 + partial;
        float heat = heat(lit, feed);
        float length = length(n, lit, feed) * (1 + .025f * Mth.sin(2.3f * t) + .02f * Mth.sin(3.7f * t));
        // Never thinner than a pixel, so that the flame stays visible as a point far away.
        float width = Math.max(1, 1.3f * SkyEffectView.footprint(distance) / NOZZLE);
        length *= Math.max(1, .5f * width);
        shells(out, rim, axis, right, up, length, NOZZLE * width, heat, n, t, distance);
        if (distance < 80) {
            tongues(out, rim, axis, length, heat, t);
            turbulence(out, camera, rim, axis, right, up, length, heat, t, distance);
        }
        // Looking into the nozzle the thin shells are seen edge-on. The hot gas inside fills the disc.
        float behind = (float)Math.max(0, -axis.dot(rim) / distance);
        Vec3 mouth = rim.add(axis.scale(.03 + .1 * length));
        card(out, camera, sprites.get(GLOW, LAST), mouth, NOZZLE * width * (2.1f + 1.3f * behind), t * .05f,
                DronePlume.temperature(.52f + .2f * heat), heat * (.34f + .3f * behind));
        // Bring it forward of the skin, which would cover the white heart from there.
        mouth = mouth.add(axis.scale(.34 * length * behind));
        card(out, camera, sprites.get(GLOW, LAST), mouth, NOZZLE * width * 1.15f, -t * .07f,
                DronePlume.temperature(.90f + .10f * heat), heat * (.45f + .55f * Math.max(behind, Math.min(1, width - 1))));
    }

    /** Nested surfaces of the same outline. The outer one is red and thin, the inner ones white-hot. */
    private void shells(VertexConsumer out, Vec3 rim, Vec3 axis, Vec3 right, Vec3 up, float length, float nozzle,
                        float heat, float revs, float t, double distance) {
        int slices = distance < 24 ? 20 : distance < 80 ? 12 : 7;
        int sides = distance < 24 ? 16 : distance < 80 ? 10 : 6;
        int count = distance < 20 ? 6 : distance < 64 ? 4 : 2;
        double clear = count > 2 ? .8 : .1;
        var solid = sprites.get(SOLID, LAST);
        for (int k = count - 1; k >= 0; k--) {
            float layer = k / (count - 1f);
            float size = .34f + .66f * layer, reach = length * (.56f + .44f * layer);
            var cluster = k == count - 1 && distance < 48 || k == count - 2 && count > 4
                    ? sprites.get(CLUSTER + (k & 1), LAST) : null;
            float opacity = heat * Mth.lerp(layer, .95f, .5f) * Mth.sqrt(4f / count);
            Ring old = null;
            for (int i = 0; i <= slices; i++) {
                float u = i / (float)slices;
                var ring = new Ring(sides);
                float radius = nozzle * size * outline(u);
                float slope = nozzle * size * (outline(u + .025f) - outline(u - .025f)) / (.05f * reach);
                float sway = .016f * length * u * u;
                Vec3 center = rim.add(axis.scale(u * reach)).add(right.scale(sway * Mth.sin(6 * u - .71f * t)))
                        .add(up.scale(sway * Mth.cos(5 * u - .57f * t)));
                // The core cools along the jet, the skin cools where it meets the air.
                float warm = (1.04f - .50f * layer) * (1 - (.24f + .32f * layer) * u) * (.84f + .16f * heat);
                // Pressure waves in a fast jet leave faint bright knots on its axis.
                float knots = (1 - layer) * revs * revs * revs * .10f * Mth.cos(19 * u - .6f) * (1 - u);
                int rgb = DronePlume.temperature(warm + knots);
                float fade = opacity * Math.min(1, (1 - u) * 4.2f) * (1 - .34f * u);
                float flow = .95f * u - .21f * t + .37f * k;
                float v = Math.abs((flow - Mth.floor(flow)) * 2 - 1);
                for (int j = 0; j < sides; j++) {
                    float a = Mth.TWO_PI * j / sides;
                    float ripple = 1 + u * (.03f + .07f * layer) * (Mth.sin(3 * a + 10 * u - 1.13f * t + k)
                            + .6f * Mth.sin(5 * a - 15 * u + 1.47f * t));
                    Vec3 radial = right.scale(Mth.cos(a)).add(up.scale(Mth.sin(a)));
                    Vec3 p = center.add(radial.scale(radius * ripple));
                    // Gas glows by its depth along the ray, so the rim of every shell fades out.
                    double facing = Math.abs(radial.subtract(axis.scale(slope)).normalize().dot(p.normalize()));
                    // The middle of the skin stays clear, so the white-hot core shows through it.
                    double depth = Mth.smoothstep(Math.min(1, facing / .62));
                    depth *= 1 - clear * Math.sqrt(layer) * facing * facing * (1 - .8 * u);
                    ring.put(j, p, (float)(.10 + .90 * depth), Math.abs(a / Mth.PI - 1), v, rgb, fade);
                }
                if (old != null) for (int j = 0; j < sides; j++) {
                    int next = (j + 1) % sides;
                    old.emit(out, solid, cluster, j);
                    old.emit(out, solid, cluster, next);
                    ring.emit(out, solid, cluster, next);
                    ring.emit(out, solid, cluster, j);
                }
                old = ring;
            }
        }
    }

    private static final class Ring {
        private final Vec3[] points;
        private final float[] facing, across;
        private float along, fade;
        private int rgb;

        Ring(int sides) {
            points = new Vec3[sides];
            facing = new float[sides];
            across = new float[sides];
        }

        void put(int j, Vec3 p, float facing, float across, float along, int rgb, float fade) {
            points[j] = p;
            this.facing[j] = facing;
            this.across[j] = across;
            this.along = along;
            this.rgb = rgb;
            this.fade = fade;
        }

        void emit(VertexConsumer out, TextureAtlasSprite solid, TextureAtlasSprite cluster, int j) {
            // The middle of a smoke cluster has no empty corners.
            var image = cluster == null ? solid : cluster;
            float u = cluster == null ? .5f : .24f + .52f * across[j], v = cluster == null ? .5f : .24f + .52f * along;
            vertex(out, points[j], image, u, v, rgb, fade * facing[j]);
        }
    }

    /** SnAssets flame sprites along the axis, turned to the viewer like a blade. */
    private void tongues(VertexConsumer out, Vec3 rim, Vec3 axis, float length, float heat, float t) {
        Vec3 side = axis.cross(rim);
        if (side.lengthSqr() < 1e-6) return;
        // Seen from behind, a flat card would turn into a line.
        float broad = (float)(side.length() / rim.length());
        side = side.normalize();
        for (int i = 0; i < 2; i++) {
            float clock = t * .55f + i * .5f;
            int frame = Mth.floor(clock);
            float phase = clock - frame;
            var image = sprites.get(FIRE + Math.floorMod(frame * 3 + i * 2, 7), LAST);
            float reach = length * (.78f + .16f * phase), flip = (frame + i & 1) == 0 ? .46f : -.46f;
            float alpha = heat * broad * .55f * Mth.sin(Mth.PI * phase);
            Vec3 left = null, right = null;
            for (int j = 0; j <= 8; j++) {
                float u = j / 8f;
                // The square sprite is drawn in to the outline, so its corners never stick out at the tip.
                Vec3 center = rim.add(axis.scale(reach * u)), edge = side.scale(NOZZLE * outline(u));
                Vec3 a = center.subtract(edge), b = center.add(edge);
                if (j > 0) {
                    float old = u - .125f;
                    tongue(out, left, image, .5f - flip, old, alpha);
                    tongue(out, right, image, .5f + flip, old, alpha);
                    tongue(out, b, image, .5f + flip, u, alpha);
                    tongue(out, a, image, .5f - flip, u, alpha);
                }
                left = a;
                right = b;
            }
        }
    }

    private static void tongue(VertexConsumer out, Vec3 p, TextureAtlasSprite image, float across, float along, float alpha) {
        vertex(out, p, image, across, .96f - .92f * along, 0xffe0ae, alpha * Math.min(1, 3 * (1 - along)));
    }

    /** SnAssets smoke clusters, glowing, carried down the jet inside its outline. */
    private void turbulence(VertexConsumer out, Camera camera, Vec3 rim, Vec3 axis, Vec3 right, Vec3 up,
                            float length, float heat, float t, double distance) {
        int count = distance < 24 ? 12 : 6;
        for (int i = 0; i < count; i++) {
            float clock = t * .21f + i / (float)count;
            int lap = Mth.floor(clock);
            float u = clock - lap, turn = 2.4f * (i + 7 * lap);
            float radius = NOZZLE * outline(u);
            Vec3 at = rim.add(axis.scale(u * length)).add(right.scale(.34f * radius * Mth.cos(turn)))
                    .add(up.scale(.34f * radius * Mth.sin(turn)));
            float alpha = heat * (.24f + .16f * u) * Math.min(1, u * 7) * (1 - u * u);
            card(out, camera, sprites.get(CLUSTER + (i & 1), LAST), at, radius * .78f, turn + .2f * t,
                    DronePlume.temperature((1.02f - .55f * u) * (.84f + .16f * heat)), alpha);
        }
    }

    // The exhaust housing from the lip forward: distance from the rim and radius in blocks, share of the heat.
    private static final float[][] HOUSING = {{0, .109f, 1}, {.038f, .117f, .88f}, {.158f, .141f, .55f}, {.27f, .187f, .30f},
            {.346f, .2f, .18f}, {.58f, .203f, 0}};

    /** The glowing housing. It stays translucent, so the metal and its seams show through. */
    private static void hotMetal(VertexConsumer out, Vec3 rim, Vec3 axis, Vec3 right, Vec3 up, float heat, double distance) {
        if (heat < .012f) return;
        var image = sprites.get(SOLID, LAST);
        int sides = distance < 20 ? 16 : 8;
        for (int i = 1; i < HOUSING.length; i++) for (int j = 0; j < sides; j++)
            for (int corner = 0; corner < 4; corner++) {
                float[] ring = HOUSING[corner == 0 || corner == 3 ? i - 1 : i];
                float a = Mth.TWO_PI * (j + corner / 2) / sides, hot = heat * ring[2], amber = hot * hot * hot;
                Vec3 p = rim.subtract(axis.scale(ring[0])).add(right.scale(ring[1] * Mth.cos(a))).add(up.scale(ring[1] * Mth.sin(a)));
                int rgb = (int)(128 + 127 * Math.min(1, hot * 1.8f)) << 16 | (int)(19 + 126 * amber) << 8 | (int)(14 + 43 * amber * hot);
                vertex(out, p, image, .5f, .5f, rgb, .8f * hot);
            }
    }

    /** A sprite facing the camera. The smoke shader rounds its corners. */
    private static void card(VertexConsumer out, Camera camera, TextureAtlasSprite image, Vec3 at, float radius,
                             float roll, int rgb, float alpha) {
        int a = (int)(255 * Mth.clamp(alpha, 0, 1));
        if (a < 2) return;
        var left = camera.getLeftVector();
        var up = camera.getUpVector();
        float c = radius * Mth.cos(roll), s = radius * Mth.sin(roll);
        for (int j = 0; j < 4; j++) {
            float x = j < 2 ? 1 : -1, y = j == 1 || j == 2 ? 1 : -1;
            float dx = x * c - y * s, dy = x * s + y * c;
            out.addVertex((float)at.x - left.x * dx + up.x * dy, (float)at.y - left.y * dx + up.y * dy,
                            (float)at.z - left.z * dx + up.z * dy)
                    .setUv(x > 0 ? image.getU1() : image.getU0(), y > 0 ? image.getV0() : image.getV1())
                    .setColor(a << 24 | rgb).setLight(LightTexture.FULL_BRIGHT);
        }
    }

    // The high light bytes hold the place on a round card. The middle switches its soft rim off.
    private static final int WHOLE = LightTexture.FULL_BRIGHT & 0x00ff00ff | 0x80008000;

    static void vertex(VertexConsumer out, Vec3 p, TextureAtlasSprite image, float u, float v, int rgb, float alpha) {
        out.addVertex((float)p.x, (float)p.y, (float)p.z)
                .setUv(Mth.lerp(u, image.getU0(), image.getU1()), Mth.lerp(v, image.getV0(), image.getV1()))
                .setColor((int)(255 * Mth.clamp(alpha, 0, 1)) << 24 | rgb).setLight(WHOLE);
    }
}
