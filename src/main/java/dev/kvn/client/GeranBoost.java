package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.Hornet;
import dev.kvn.KvnMod;
import dev.kvn.WingVariant;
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
import org.joml.Vector3f;

import java.util.WeakHashMap;

/** One continuous SnAssets plume per launch, shared by the world and laptop render passes. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class GeranBoost extends TextureSheetParticle {
    static SpriteSet flare;
    private static final WeakHashMap<Hornet, Long> seen = new WeakHashMap<>();
    private final Hornet wing;
    private Vec3 last;

    private GeranBoost(ClientLevel level, Hornet wing) {
        super(level, wing.getX(), wing.getY(), wing.getZ());
        this.wing = wing;
        pickSprite(flare);
        hasPhysics = false;
        lifetime = Hornet.BOOST_DROP + 6;
    }

    @SubscribeEvent public static void launch(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Hornet wing) || !(wing.level() instanceof ClientLevel level)
                || !wing.variant().geran() || wing.awaitingStart()) return;
        long t = wing.flightTicks();
        if (t < -2 || t > Hornet.BOOST_DROP + 2) return;
        if (t >= Hornet.BOOST_DROP) {
            Long previous = seen.remove(wing);
            if (previous != null && t - previous <= 3 && wing.isAlive()) HornetDebris.releaseBooster(wing);
        } else if (flare != null && wing.hasBooster() && seen.put(wing, t) == null) {
            Minecraft.getInstance().particleEngine.add(new GeranBoost(level, wing));
        }
    }

    private record Outlet(Vec3 point, Vec3 axis) {}

    // Coordinates are the centres of the rear nozzle rims in the exported OBJ meshes.
    private Outlet outlet(float partial) {
        var pose = wing.modelPose(partial);
        boolean four = wing.variant() == WingVariant.GERAN_4;
        var local = four ? new Vector3f(0, -.1985f, -1.1375f) : new Vector3f(0, -.541f, -2.148f);
        var axis = four ? new Vector3f(0,0,-1) : new Vector3f(0,-.32f,-1).normalize();
        Vec3 origin = wing.getPosition(partial).add(0,wing.variant().pivot(),0).add(pose.offset());
        return new Outlet(origin.add(new Vec3(pose.rotation().transform(local.mul(wing.variant().scale())))),
                new Vec3(pose.rotation().transform(axis)));
    }

    @Override public void tick() {
        if (++age > lifetime || wing.isRemoved() || !wing.hasBooster() || wing.netted() || wing.damaged()) {
            remove();
            return;
        }
        var nozzle = outlet(1);
        var p = nozzle.point();
        var axis = nozzle.axis();
        setPos(p.x, p.y, p.z);
        var mc = Minecraft.getInstance();
        double range = SkyEffectView.range(mc,p);
        float strength = wing.boostPower(.5f);
        if (range > 256 || strength <= .001f) {
            last = null;
            return;
        }
        var mode = mc.options.particles().get();
        boolean low = mode == ParticleStatus.MINIMAL || range > 100;
        boolean full = mode == ParticleStatus.ALL && range < 48;
        long elapsed = wing.flightTicks();
        if (elapsed < 5) FireHeat.flash(p, 4.4f * strength, 9, 4);
        else if ((elapsed & 1) == 0) FireHeat.flash(p, 2.1f * strength, 6, 3);

        // Fill the actual swept path, also when the camera is behind the craft.
        Vec3 end = p.add(axis.scale(1.38 * wing.variant().scale() * strength));
        if (last == null || last.distanceToSqr(end) > 25) last = end;
        int n = Math.clamp(Mth.ceil(last.distanceTo(end)/(full ? .53 : low ? 2.4 : 1.1)), 1, 6);
        for (int i = 0; i < n; i++) {
            var position = end.lerp(last, (double)i/n).offsetRandom(random,.09f);
            var drift = axis.scale(.08 * strength).offsetRandom(random,.042f).add(.008,.031,0);
            float size = (.38f + .21f * random.nextFloat()) * (low ? 1.4f : 1);
            PantsirSmoke.emit(position,drift,size,32 + random.nextInt(14),
                    elapsed < 4 ? 0xffd090 : 0xe9e2d5, (.18f + .23f * strength) / (full ? 1.35f : 1));
        }
        last = end;
        if (elapsed < 5) {
            for (int i = 0; i < (full ? 4 : 1); i++) {
                var drift = axis.scale(.2).offsetRandom(random,.35f).add(0,.06,0);
                PantsirSmoke.emit(end,drift,.56f+random.nextFloat()*.32f,48,0xe0cfb6,.45f);
            }
        }
        if (!low) {
            int count = elapsed < 6 ? 5 : full ? 2 : 1;
            for (int i = 0; i < count; i++) {
                var motion = axis.scale(.24 + random.nextFloat()*.5).offsetRandom(random,.3f);
                SkyParticles.boosterSpark(p, motion, .023f + random.nextFloat()*.028f);
            }
        }
    }

    @Override public ParticleRenderType getRenderType() { return SkyParticles.LIGHT; }
    @Override public int getLightColor(float partial) { return LightTexture.FULL_BRIGHT; }
    @Override public AABB getRenderBoundingBox(float partial) { return wing.getBoundingBox().inflate(6 * wing.variant().scale()); }

    @Override public void render(VertexConsumer out, Camera camera, float partial) {
        float power = wing.boostPower(partial);
        if (wing.isRemoved() || power <= .002f) return;
        var nozzle = outlet(partial);
        var rel = nozzle.point().subtract(camera.getPosition());
        var axis = nozzle.axis();
        double distance = rel.length();
        if (distance < .12) return;
        float t = wing.flightTicks() + partial;
        float flicker = .96f + .052f*Mth.sin(2.64f*t) + .045f*Mth.sin(4.75f*t);
        float scale = wing.variant().scale();
        float length = (.13f + 2.52f*power) * flicker * scale;
        int slices = distance < 28 ? 14 : distance < 90 ? 8 : 5;
        // Connect successive sections with the radial profile of the SnAssets flare.
        // Keeping a shared edge prevents gaps even when the nozzle fills the screen.
        Vec3 side = axis.cross(rel).normalize();
        float along = (float)Math.abs(rel.dot(axis)/distance);
        float fade = Math.min(1, power * 3);
        if (side.lengthSqr() > .5) {
            Vec3 prev = rel;
            float width = .105f * scale, heat = fade;
            for (int i = 1; i <= slices; i++) {
                float u = i / (float)slices;
                float turbulence = Mth.sin(29*u-1.7f*t)*Mth.sin(12*u+2.1f*t);
                var center = rel.add(axis.scale(u*length)).add(side.scale(.073*u*u*turbulence));
                float radius = (.105f + (.54f+.13f*turbulence)*u) * (1-.34f*u*u) * flicker * scale;
                float intensity = (1-u*u*u) * fade;
                var a = side.scale(width);
                var b = side.scale(radius);
                float v = (i-1) / (float)slices;
                for (int layer = 0; layer < 3; layer++) {
                    section(out,prev,a,1,v,heat,layer);
                    section(out,prev,a,-1,v,heat,layer);
                    section(out,center,b,-1,u,intensity,layer);
                    section(out,center,b,1,u,intensity,layer);
                }
                prev = center;
                heat = intensity;
                width = radius;
            }
        }
        // The head-on projection of the ribbon collapses to a line.
        var rotation = new Quaternionf(camera.rotation());
        for (int i=0; i<7; i++) {
            float u = i / 7f;
            var center = rel.add(axis.scale(u*length));
            float core = i == 0 ? 1 : .4f*along*along;
            alpha = fade * (.24f + core*.69f) * (1-u*u);
            quadSize = (.32f + u*.94f)*flicker*scale;
            setColor(1,.45f+core*.46f,.06f+core*.58f);
            renderRotatedQuad(out,rotation,(float)center.x,(float)center.y,(float)center.z,partial);
        }
    }

    private void section(VertexConsumer out, Vec3 p, Vec3 width, int edge, float u, float heat, int layer) {
        float scale = edge * (layer == 0 ? .65f : layer == 1 ? 1.23f : 2.6f);
        float green = layer == 0 ? .97f-.42f*u : layer == 1 ? .66f-.45f*u : .32f;
        float blue = layer == 0 ? .84f*(1-u) : layer == 1 ? .19f*(1-u) : .025f;
        float opacity = layer == 0 ? 1-u*u : layer == 1 ? .95f : .39f;
        out.addVertex((float)(p.x + width.x*scale), (float)(p.y + width.y*scale), (float)(p.z + width.z*scale))
                .setUv((getU0()+getU1())*.5f, edge > 0 ? getV0() : getV1())
                .setColor(255,(int)(255*green),(int)(255*blue),(int)(255*opacity*heat))
                .setLight(LightTexture.FULL_BRIGHT);
    }
}
