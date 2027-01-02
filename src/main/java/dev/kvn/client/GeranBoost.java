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
import org.joml.Vector3f;

import java.util.WeakHashMap;

/** The attached plume of the launch booster, shared by the world and laptop render passes. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class GeranBoost extends TextureSheetParticle {
    static SpriteSet flare;
    private static final WeakHashMap<Hornet, Long> seen = new WeakHashMap<>();
    private final Hornet wing;
    // The Geran-2 starter has a short flame and a nozzle that glows.
    private final boolean compactPlume;
    private Vec3 last;

    private GeranBoost(ClientLevel level, Hornet wing) {
        super(level, wing.getX(), wing.getY(), wing.getZ());
        this.wing = wing;
        compactPlume = wing.variant() != WingVariant.GERAN_4;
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
        // Start at the bright core and sweep backwards along the emitted path.
        // Clip the ground puff at the surface while the booster is still on the rail.
        double core = compactPlume ? shortLength(strength) * .89 : 1.15 * wing.variant().scale() * strength;
        Vec3 end = p.add(axis.scale(core));
        if (elapsed < 6) {
            var hit = level.clip(new net.minecraft.world.level.ClipContext(p,end,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE,wing));
            if (hit.getType()!=net.minecraft.world.phys.HitResult.Type.MISS)
                end=hit.getLocation().add(0,.12,0);
        }
        if (last==null || last.distanceToSqr(end)>64) last=end;
        int n=Math.clamp(Mth.ceil(last.distanceTo(end)/(full ? .43 : low ? 1.65 : .79)),1,full ? 7 : 4);
        for (int i=0;i<n;i++) {
            var position=end.lerp(last,(double)i/n).offsetRandom(random,.075f);
            var drift=axis.scale(.105*strength).offsetRandom(random,.032f).add(.008,.043,0);
            float size=(.5f+.16f*random.nextFloat())*(low ? 1.48f : 1);
            PantsirSmoke.exhaust(position,drift,size,50+random.nextInt(18),
                    (i&1)==0 ? 0xfff7e4 : 0xfffefa, .86f*strength);
            if (full && (i&1)==0)
                PantsirSmoke.exhaust(position.offsetRandom(random,.22f),drift.offsetRandom(random,.06f),
                        size*1.36f,66,0xf5f4f0,.46f*strength);
        }
        last=end;
        if (elapsed<7) {
            int count=full ? 5 : low ? 1 : 3;
            for (int i=0;i<count;i++) {
                float a=Mth.TWO_PI*(i+random.nextFloat())/count;
                var drift=new Vec3(.24*Mth.cos(a),.052+.075*random.nextDouble(),.24*Mth.sin(a));
                PantsirSmoke.exhaust(end,drift,.75f+random.nextFloat()*.52f,64,0xfff6e6,.64f*strength);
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

    private static float shortLength(float power) { return .03f + 2.425f*power*power; }

    @Override public ParticleRenderType getRenderType() { return SkyParticles.GAS; }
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
        float scale = compactPlume ? 1 : wing.variant().scale();
        if (compactPlume && distance < 96) glow(out,rel,axis,power*Mth.clamp(t*.2f,0,1),distance);
        float length = compactPlume ? shortLength(power)*(.98f+.02f*flicker)
                : (.13f+2.1f*power)*scale*flicker;
        // Thin shells near the camera approximate a radial temperature
        // gradient. Draw the luminous core last so it stays white in daylight.
        int slices = distance < 24 ? 12 : distance < 80 ? 9 : 5;
        int sides = distance < 24 ? 12 : distance < 80 ? 8 : 5;
        var basis = wing.modelPose(partial).rotation();
        Vec3 right = new Vec3(basis.transform(new Vector3f(1,0,0)));
        Vec3 up = axis.cross(right);
        float fade = Math.min(1,power*(compactPlume ? 1.75f : 3));
        int shells = distance < 20 ? 7 : distance < 48 ? 4 : 3;
        for (int shell=shells-1; shell>=0; shell--) {
            float layer = shell/(shells-1f);
            float size = (.32f + 1.28f*layer)*(compactPlume ? .79f : 1);
            float reach = length*(.83f+.17f*layer);
            float density = shell==0 ? fade : fade*(.89f-.72f*layer)*Mth.sqrt(2f/(shells-1));
            Vec3 prev = rel;
            float r = .103f * size * scale;
            for (int j=0;j<sides;j++) {
                vertex(out,rel,0,density,layer);
                vertex(out,radial(rel,right,up,r,j+1,sides),0,density,layer);
                vertex(out,radial(rel,right,up,r,j,sides),0,density,layer);
                vertex(out,rel,0,density,layer);
            }
            for (int i=1; i<=slices; i++) {
                float u=i/(float)slices;
                float wave=13*u-1.06f*t;
                float bend=(compactPlume ? .028f : .10f)*u*u*power;
                Vec3 center=rel.add(axis.scale(u*reach))
                        .add(right.scale(bend*Mth.sin(wave))).add(up.scale(bend*Mth.cos(wave*.81f+t*.17f)));
                float radius = (.103f+(compactPlume ? .074f : .40f)*u)*(1-u*u*u*u*u)
                        * (1+(compactPlume ? .052f : .103f)*Mth.sin(2*wave)*u) * scale * size;
                float v=(i-1f)/slices;
                Vec3 a=radial(prev,right,up,r,0,sides);
                Vec3 b=radial(center,right,up,radius,0,sides);
                for (int j=1;j<=sides;j++) {
                    Vec3 nextA=radial(prev,right,up,r,j,sides);
                    Vec3 nextB=radial(center,right,up,radius,j,sides);
                    vertex(out,a,v,density,layer);
                    vertex(out,nextA,v,density,layer);
                    vertex(out,nextB,u,density,layer);
                    vertex(out,b,u,density,layer);
                    a=nextA;
                    b=nextB;
                }
                prev=center;
                r=radius;
            }
        }
    }

    private static Vec3 radial(Vec3 center, Vec3 right, Vec3 up, float radius, int i, int count) {
        float a=Mth.TWO_PI*(i%count)/count;
        double x=radius*Mth.cos(a), y=radius*Mth.sin(a);
        return center.add(right.x*x+up.x*y,right.y*x+up.y*y,right.z*x+up.z*y);
    }

    private void vertex(VertexConsumer out, Vec3 p, float u, float fade, float layer) {
        float green = (1-.37f*layer)*(1-.42f*u);
        float blue = (.90f-.39f*layer)*(1-.46f*u);
        if (!compactPlume) blue *= .62f;
        float alpha = fade * (1-u*u)*(1-.30f*u);
        out.addVertex((float)p.x,(float)p.y,(float)p.z)
                .setUv((getU0()+getU1())*.5f,Mth.lerp(.5f+.12f*u,getV0(),getV1()))
                .setColor(255,(int)(255*green),(int)(255*blue),(int)(255*alpha))
                .setLight(LightTexture.FULL_BRIGHT);
    }

    // Red-hot bands follow the tapered exhaust housing. All dimensions here
    // are in blocks after the model scale, measured forward from the rim.
    private void glow(VertexConsumer out, Vec3 rim, Vec3 axis, float heat, double distance) {
        if (heat < .012f) return;
        Vec3 right = axis.cross(Math.abs(axis.y) < .95 ? new Vec3(0,1,0) : new Vec3(1,0,0)).normalize();
        Vec3 up = axis.cross(right);
        int n = distance < 20 ? 16 : 8;
        Vec3 prev = right;
        for (int i = 1; i <= n; i++) {
            float angle = i*Mth.TWO_PI/n;
            Vec3 radial = right.scale(Mth.cos(angle)).add(up.scale(Mth.sin(angle)));
            band(out,rim,axis,prev,radial,0,.078,.106,.088,heat,.78f*heat);
            band(out,rim,axis,prev,radial,.106,.088,.174,.146,.78f*heat,.53f*heat);
            band(out,rim,axis,prev,radial,.174,.146,.32,.154,.53f*heat,0);
            prev = radial;
        }
    }

    private void band(VertexConsumer out, Vec3 rim, Vec3 axis, Vec3 a, Vec3 b, double z0, double r0,
                      double z1, double r1, float hot, float cool) {
        Vec3 back = rim.subtract(axis.scale(z0)), front = rim.subtract(axis.scale(z1));
        metal(out,back.add(a.scale(r0)),hot);
        metal(out,front.add(a.scale(r1)),cool);
        metal(out,front.add(b.scale(r1)),cool);
        metal(out,back.add(b.scale(r0)),hot);
    }

    private void metal(VertexConsumer out, Vec3 p, float heat) {
        out.addVertex((float)p.x,(float)p.y,(float)p.z)
                .setUv((getU0()+getU1())*.5f,(getV0()+getV1())*.5f)
                .setColor(255,(int)(48*heat),6,(int)(211*heat))
                .setLight(LightTexture.FULL_BRIGHT);
    }
}
