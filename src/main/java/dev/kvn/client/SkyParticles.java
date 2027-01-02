package dev.kvn.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kvn.KvnMod;
import dev.kvn.SkyBallistics;
import dev.kvn.SkyBurst;
import dev.kvn.SkyRanger;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import ru.player.firesystem.client.BlockFireClient;
import ru.player.firesystem.fire.FireCellsPayload;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import java.util.function.Supplier;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.kvn.KvnMod.*;
import static dev.kvn.SkyBurst.Kind.*;

@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class SkyParticles {
    private static final Map<Long,Sprite> tracers = new HashMap<>();
    private static SpriteSet blastTextures;

    // Keep AFS wind, room escape and lifetime, but shade its moving smoke
    // with the same SnAssets clusters as the plume above the impact.
    public static boolean fireSmoke(VertexConsumer out,Camera camera,Vec3 at,float radius,float angle,
                                    float alpha,int frame,int rgb,int light,float age) {
        if (blastTextures==null) return false;
        if (alpha<.008f) return true;
        var delta=at.subtract(camera.getPosition());
        SkyDust.volume(out,camera,blastTextures.get(frame,PlumeDeck.LAST_FRAME),
                (float)delta.x,(float)delta.y,(float)delta.z,radius,1.22f,angle,
                delta.lengthSqr()<24*24 ? 2 : 1,alpha,rgb,light,SmokeLoad.thin(age,delta.lengthSqr(),frame+angle));
        return true;
    }
    private static final ArrayDeque<Sprite> powder=new ArrayDeque<>();
    private static long lastTick;
    private static int detailBudget;
    private static int roadBudget;
    private static int ignitionBudget;
    private static final Direction[] FIRE_FACES = Direction.values();
    private static int blastBudget;
    // Depth-test against the world, but keep the halo, core and smoke from
    // cutting holes in one another when multiple rounds overlap in projection.
    static final ParticleRenderType LIGHT = new Sheet(true);
    static final ParticleRenderType GAS = new Sheet(false);
    public static boolean distantSheet(ParticleRenderType sheet) {
        return sheet==GAS || sheet==LIGHT || sheet==SMOKE;
    }
    private static ShaderInstance smokeShader;
    public static final ParticleRenderType SMOKE = (tess,textures) -> {
        var builder=GAS.begin(tess,textures);
        if (smokeShader!=null) RenderSystem.setShader(()->smokeShader);
        return builder;
    };

    @SubscribeEvent public static void shaders(RegisterShadersEvent event) throws java.io.IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath(KvnMod.ID,"smoke"),DefaultVertexFormat.PARTICLE),
                shader->smokeShader=shader);
    }

    @SubscribeEvent public static void stitchFire(net.neoforged.neoforge.client.event.TextureAtlasStitchedEvent event) {
        FireFront.stitch(event.getAtlas());
    }

    private static boolean customBlend;

    @SubscribeEvent public static void afterParticles(RenderLevelStageEvent event) {
        if (customBlend && event.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            RenderSystem.defaultBlendFunc();
            customBlend = false;
        }
    }

    private record Sheet(boolean additive) implements ParticleRenderType {
        @Override public BufferBuilder begin(Tesselator tessellator, TextureManager textures) {
            var builder = PARTICLE_SHEET_TRANSLUCENT.begin(tessellator, textures);
            RenderSystem.depthMask(false);
            customBlend = additive;
            if (additive) RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE,GlStateManager.SourceFactor.ZERO,GlStateManager.DestFactor.ONE);
            return builder;
        }
    }

    @SubscribeEvent public static void register(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(PANTSIR_SMOKE.get(),frames -> (type,level,x,y,z,dx,dy,dz) ->
                new PantsirSmoke(level,x,y,z,dx,dy,dz,frames));
        event.registerSpriteSet(SKY_HIT.get(),frames -> {
            blastTextures=frames;
            return (type,level,x,y,z,dx,dy,dz) -> new SkyBlast(level,x,y,z,frames,SMOKE);
        });
        event.registerSpriteSet(SKY_KINDLE.get(),frames -> (type,level,x,y,z,dx,dy,dz) ->
                new Kindling(level,x,y,z,dx,dy,dz,frames));
        for (var entry : List.of(SKY_MUZZLE,SKY_GLOW,SKY_TRACER,SKY_PUFF,
                SKY_FRAGMENTS,SKY_CHIP,SKY_SPLINTER,SKY_DIRT,SKY_SHARD)) {
            event.registerSpriteSet(entry.get(),frames -> (type,level,x,y,z,dx,dy,dz) ->
                    new Sprite(level,x,y,z,dx,dy,dz,type,frames));
        }
    }

    static SpriteSet clusters() { return blastTextures; }

    public static void ground(dev.kvn.GroundBurst burst) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || blastTextures==null) return;
        if (burst.heavy()) {
            GroundBlast.play(burst,blastTextures);
            return;
        }
        float wave=burst.scale()>2 ? MISSILE_SCALE : burst.scale()>=1.5f ? AIRFRAME_BLAST_SCALE : burst.scale();
        SkyDust.emit(mc.level,burst.point(),new Vec3(0,1,0),burst.material(),blastTextures,SMOKE,burst.scale(),wave);
    }

    static void clear() {
        FireFront.clear();
        GasSpace.clear();
        FireAudio.clear();
        tracers.clear();
        powder.clear();
        SkyBlast.clear();
        DronePlume.clear();
        GroundBlast.clear();
        AirframeFire.clear();
        SkyDust.clear();
        SmokeLoad.clear();
        lastTick=0;
        detailBudget=roadBudget=blastBudget=ignitionBudget=0;
    }

    private static Sprite emit(Supplier<SimpleParticleType> type,Vec3 p,Vec3 v,
                               float size,int life,int color,float opacity) {
        var particle = Minecraft.getInstance().particleEngine.createParticle(type.get(),p.x,p.y,p.z,v.x,v.y,v.z);
        if (particle instanceof Sprite s) {
            s.configure(size,life,color,opacity);
            return s;
        }
        return null;
    }

    static void boosterSpark(Vec3 p, Vec3 motion, float size) {
        var spark = emit(SKY_TRACER,p,motion,size,6,0xffb342,.95f);
        if (spark != null) spark.sparkPhysics();
    }

    /** The glare of a heavy blast. The screen effects setting dims it. */
    static void flare(Vec3 p, double range) {
        float strength = .45f+.55f*Minecraft.getInstance().options.screenEffectScale().get().floatValue();
        float size = (float)Math.max(1,range/90);
        emit(SKY_GLOW,p,Vec3.ZERO,4.4f*size,3,0xffe2b0,.6f*strength);
        emit(SKY_GLOW,p,Vec3.ZERO,7.5f*size,12,0xff8a30,.12f*strength);
    }

    static void ember(Vec3 p, Vec3 motion, float size, int life) {
        var spark = emit(SKY_TRACER,p,motion,size,life,0xffa23a,.95f);
        if (spark != null) spark.sparkPhysics();
    }

    private static void budget(ClientLevel level) {
        long tick=level.getGameTime();
        if (tick!=lastTick) {
            lastTick=tick;
            detailBudget=32;
            ignitionBudget=FireDetail.budget(Minecraft.getInstance().options.particles().get(),8);
            roadBudget=50;
            blastBudget=8;
        }
    }

    // Surface-only spray. The two expanding foam ribbons stay behind as the
    // hull moves away. No wake entities, persistent decals or network events.
    private static void wake(Minecraft mc,SkyRanger sky,int side,double travel,int step,float power) {
        if (roadBudget<=0) return;
        Vec3 forward=Vec3.directionFromRotation(0,sky.heading(1));
        Vec3 outward=new Vec3(-forward.z,0,forward.x).scale(side==0 ? 1 : -1);
        if (travel<0) forward=forward.reverse();
        var random=mc.level.random;
        for (int end=-1;end<=1 && roadBudget>0;end+=2) {
            boolean bow=end>0;
            // At rest the wash contracts to a continuously renewed waterline
            // around both flanks. Only sustained motion draws the long wake.
            double idleZ=bow ? 6.6*random.nextDouble()-3.1 : -3.94;
            double idleX=bow ? 1.79 : 0.38+random.nextDouble()*1.12;
            double z=Mth.lerp(power,idleZ,bow ? 3.24 : -3.48);
            double x=Mth.lerp(power,idleX,bow ? 1.69 : 0.50+random.nextFloat()*0.26);
            Vec3 at=sky.position().add(forward.scale(z)).add(outward.scale(x));
            var hit=mc.level.clip(new ClipContext(at.add(0,2.35,0),at.add(0,-0.15,0),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,sky));
            if (hit.getType()==HitResult.Type.MISS || !mc.level.getFluidState(hit.getBlockPos()).is(FluidTags.WATER)) continue;
            Vec3 pos=hit.getLocation().add(0,0.035,0);
            Vec3 wash=outward.scale(0.012+power*(bow ? 0.064 : 0.011)).add(forward.scale(-0.045*power));
            roadBudget--;
            var foam=emit(SKY_PUFF,pos,wash,Mth.lerp(power,0.76f,bow ? 0.94f : 1.80f),
                    Math.round(Mth.lerp(power,40,bow ? 13 : 33)),0xe1f6ff,Mth.lerp(power,0.42f,bow ? 0.7f : 0.47f));
            if (foam!=null) foam.surfaceFoam();
            if (!bow || power<0.16f) continue;
            for (int i=0;i<Math.round(5*power) && roadBudget>0;i+=step) {
                roadBudget--;
                var jet=wash.scale(1+random.nextFloat()).add(0,(0.09+random.nextDouble()*0.16)*power,0);
                var drop=mc.particleEngine.createParticle(ParticleTypes.SPLASH,pos.x,pos.y,pos.z,0,0,0);
                if (drop!=null) {
                    drop.setParticleSpeed(jet.x,jet.y,jet.z);
                    drop.setLifetime(6+random.nextInt(5));
                    drop.setColor(0.83f,0.94f,1);
                    drop.scale(1.2f+random.nextFloat());
                }
            }
        }
    }

    // Use the same signed travel as the animated shoes. During a pivot turn
    // the two trails come off opposite ends, even with the hull stationary.
    static void drive(Minecraft mc,SkyRanger sky,float wash) {
        if (mc.level==null || sky.isInvisible() || SkyRangerClient.inside(sky)) return;
        double range=SkyEffectView.range(mc,sky.position());
        if (range>64) return;
        int step=switch (mc.options.particles().get()) {
            case MINIMAL -> 5;
            case DECREASED -> 2;
            default -> 1;
        };
        if (range>28) step=Math.max(step,3);
        int tick=sky.tickCount+sky.getId();
        if (tick%step!=0) return;
        budget(mc.level);
        if (roadBudget<=0) return;
        var rand=mc.level.random;
        if (sky instanceof dev.kvn.Pantsir hot && hot.heat()>0.32f && tick%(2*step)==0) {
            float intensity=hot.heat();
            for (int i=0;i<4 && roadBudget>0;i++) {
                var steam=hot.muzzleAt(i,1).subtract(hot.barrelDirection(1).scale(rand.nextDouble()*1.8));
                var velocity=Vec3.ZERO.offsetRandom(rand,0.022f).add(0,0.045+0.055*intensity,0);
                PantsirSmoke.emit(steam,velocity,0.12f+0.18f*intensity,18+rand.nextInt(10),0xf1f2f4,
                        0.09f+0.35f*intensity);
                roadBudget--;
            }
        }
        // Normal fire cadence is two ticks. A longer pause releases a thin
        // stream from the moving muzzle, even after a single shot.
        float tail=residualSmoke(sky.shotAge(1));
        if (tail>0 && tick%(step*3)==0) {
            var drift=sky.barrelDirection(1).scale(0.035*tail)
                    .add(0,0.075+0.025*tail,0).offsetRandom(rand,0.017f);
            roadBudget--;
            if (sky instanceof dev.kvn.Pantsir truck) {
                for (int i=0;i<4;i++) PantsirSmoke.emit(truck.muzzleAt(i,1),drift.offsetRandom(rand,0.02f),
                        0.23f,22,0xc0bdb7,0.27f*tail);
            }
            var smoke=sky instanceof dev.kvn.Pantsir ? null : emit(SKY_PUFF,sky.muzzle(1),drift,0.18f+0.13f*tail,26+rand.nextInt(7),
                    0xc0bdb7,0.11f+0.25f*tail);
            if (smoke!=null) {
                smoke.barrel=sky;
                smoke.barrelSmoke=true;
            }
        }
        float speed=0;
        for (int side=0;side<2;side++) {
            double travel=sky.trackDistance(side,1)-sky.trackDistance(side,0);
            if (sky.isInWater()) {
                speed=wash;
                int period=wash<0.05f ? Math.max(1,4/step) : 2;
                if ((tick/step+side)%period==0) wake(mc,sky,side,travel,step,wash);
                continue;
            }
            if (Math.abs(travel)<0.006) continue;
            float rate=Math.min(1,Math.abs(sky.speedKmh())/62f+(float)Math.min(0.08,Math.abs(travel)));
            speed=Math.max(speed,rate);
            if (rate<0.08 && rand.nextFloat()>rate*12.5) continue;
            int sign=travel>0 ? 1 : -1;
            boolean wheels=sky instanceof dev.kvn.Pantsir;
            float x=(side==0 ? 1 : -1)*((wheels ? -17.6f : 21.8f)/16+rand.nextFloat()*0.24f-0.12f);
            int contact=sign>0 ? (wheels ? 4 : 7) : 1;
            float z=wheels ? (float)dev.kvn.Pantsir.axleZ(contact) : sign*37.2f/16;
            var rot=sky.orientation(1);
            var at=sky.position().add(new Vec3(rot.transform(new org.joml.Vector3f(
                    x,sky.wheelHeight(side,contact,1)/16,z))));
            var ray=mc.level.clip(new ClipContext(at.add(0,0.44,0),at.add(0,-0.38,0),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,sky));
            if (ray.getType()==HitResult.Type.MISS) continue;
            var pos=ray.getBlockPos();
            var state=mc.level.getBlockState(pos);
            boolean water=state.getFluidState().is(FluidTags.WATER);
            boolean sand=state.is(BlockTags.SAND);
            boolean snow=state.is(BlockTags.SNOW);
            boolean mud=state.is(Blocks.MUD)||state.is(Blocks.MUDDY_MANGROVE_ROOTS);
            boolean soil=mud||state.is(BlockTags.DIRT)||state.is(Blocks.GRAVEL)
                    ||state.is(Blocks.DIRT_PATH)||state.is(Blocks.FARMLAND);
            boolean powder=sand||snow;
            boolean soft=soil||powder||water;
            if (!soft && rand.nextFloat()>0.18f+rate*0.28f) continue;

            // A short, low ribbon of block fragments from each contact patch.
            // Scatter across the shoe and along the distance travelled this tick
            // so that the trail does not break into dots at cruising speed.
            var p=ray.getLocation().add(0,0.055,0);
            var along=new Vec3(rot.transform(new org.joml.Vector3f(0,0,sign)));
            var across=new Vec3(rot.transform(new org.joml.Vector3f(1,0,0)));
            int count=soil ? 8+Math.round(rate*10) : soft ? 3+Math.round(rate*4) : 1;
            var material=state.is(Blocks.GRASS_BLOCK) ? Blocks.DIRT.defaultBlockState() : state;
            var fragment=new BlockParticleOption(ParticleTypes.BLOCK,material).setPos(pos);
            for (int i=0;i<count && roadBudget>0;i+=step) {
                roadBudget--;
                double offset=rand.nextDouble()*Math.min(Math.abs(travel),0.86);
                double width=rand.nextDouble()*0.52-0.26;
                double back=(0.08+rand.nextDouble()*0.25)*(0.55+0.6*rate);
                double spread=rand.nextDouble()*0.34-0.17+x*0.012;
                double rise=0.07+rand.nextDouble()*(soft ? 0.155+0.10*rate : 0.085);
                double dx=along.x*back+across.x*spread, dz=along.z*back+across.z*spread;
                var chip=mc.particleEngine.createParticle(water?ParticleTypes.SPLASH:fragment,
                        p.x+along.x*offset+across.x*width,p.y,p.z+along.z*offset+across.z*width,dx,rise,dz);
                if (chip!=null) {
                    chip.setParticleSpeed(dx,rise,dz);
                    chip.setLifetime(6+rand.nextInt(6));
                    if (soil && !mud) {
                        float light=0.57f+rand.nextFloat()*0.42f;
                        chip.setColor(light,light,light);
                    }
                    chip.scale(mud ? 1.28f : soil ? 0.62f+rand.nextFloat()*0.61f : soft ? 0.86f : 0.55f);
                }
            }
            // Pale loose dust stays aloft on sand and snow. On turf the
            // distinct square clods remain visible all the way to the ground.
            if (powder && roadBudget>0) {
                roadBudget--;
                int tint=snow ? 0xf0f6ff : state.is(Blocks.RED_SAND) ? 0xc97749 : 0xffe49c;
                emit(SKY_PUFF,p.add(0,0.12,0),along.scale(0.11).add(0,0.09+rate*0.03,0),
                        0.65f+rate*0.47f,17+rand.nextInt(7),tint,0.52f+rate*0.21f);
            }
        }
        // The two vertical grilles in the V5.3 rear modules span x=14.35..26.15,
        // y=17.64..26.38. Keep the first frames attached to the moving mesh.
        if (speed<0.01f) return;
        for (int side=sky instanceof dev.kvn.Pantsir ? 1 : -1;side<=1;side+=2) {
            if (roadBudget<=0) break;
            float x=side*(20.25f+rand.nextFloat()*5-2.5f);
            var outlet=sky.exhaust(x,0,1);
            if (!mc.level.getFluidState(BlockPos.containing(outlet)).isEmpty()) continue;
            roadBudget--;
            var puff=emit(SKY_PUFF,outlet,Vec3.ZERO,0.38f+speed*0.21f,15+rand.nextInt(5),
                    0x777878,0.25f+0.17f*sky.engineLoad());
            if (puff!=null) {
                puff.emitter=sky;
                puff.ventX=x;
                puff.scale(0.46f);
            }
        }
    }

    static float residualSmoke(float age) {
        if (age<4 || age>=80) return 0;
        return 1-(float)Mth.smoothstep((age-4)/76);
    }

    // A held trigger fires ten rounds per second. Share the long-lived
    // powder cloud between adjacent shots, keeping each short pressure puff.
    private static boolean needsPowder(int vehicle,int interval) {
        if (powder.size()>=32) return false;
        for (var it=powder.descendingIterator();it.hasNext();) {
            var cloud=it.next();
            if (cloud.oldEnough(interval)) break;
            if (cloud.source==vehicle) return false;
        }
        return true;
    }

    static float powderFade(float fraction) {
        float f2=fraction*fraction;
        return Math.max(0,1-f2*f2);
    }

    // Sample once at emission. Crossing a block or a chunk seam cannot turn
    // an already visible puff black. Residual smoke has no secondary flash.
    static int powderLight(int ambient, float ticks, boolean flash) {
        int base=Math.max(9,LightTexture.block(ambient));
        float tail=flash ? 1-(float)Mth.smoothstep(Mth.clamp(ticks/20f,0,1)) : 0;
        return LightTexture.pack(Math.round(base+(15-base)*tail),LightTexture.sky(ambient));
    }

    public static void play(SkyBurst burst) {
        var mc = Minecraft.getInstance();
        if (mc.level==null) return;
        var old = tracers.remove(burst.round());
        if (old!=null) old.remove();
        var setting = mc.options.particles().get();
        int step = setting==ParticleStatus.MINIMAL ? 4 : setting==ParticleStatus.DECREASED ? 2 : 1;
        Vec3 p = burst.point(), n = burst.vector().normalize();
        float range=(float)SkyEffectView.range(mc,p);
        if (burst.kind()!=SHOT && burst.kind()!=SALVO && burst.kind()!=LAUNCH)
            DroneAudio.shock(p);
        // The aircraft sends its own breakup snapshot. Only retire the projectile here.
        if (burst.kind()==HORNET_MISSILE) {
            PantsirMissileRenderer.finish(-(int)burst.round(),p);
            return;
        }
        SkyAudio.play(mc,burst,(float)mc.gameRenderer.getMainCamera().getPosition().distanceTo(p));
        boolean crew=mc.player!=null && mc.player.getVehicle() instanceof SkyRanger s && s.getId()==burst.vehicleId();
        if (range>SkyBurst.VIEW_RANGE && !crew) return;
        if (range>72) step=4;
        else if (range>32) step=Math.max(2,step);
        // Share a per-tick detail allowance across vehicles. Never drop
        // flight paths, muzzle flashes or impact cues to make room for debris.
        budget(mc.level);
        var rand = mc.level.random;
        if (burst.kind()==LAUNCH) {
            FireHeat.flash(p,3.4f,10,6);
            emit(SKY_GLOW,p,n.scale(0.12),0.32f,2,0xffb442,0.7f);
            for (int i=0;i<5 && detailBudget>0;i+=step) {
                detailBudget--;
                var v=n.scale(0.09+rand.nextDouble()*0.37).offsetRandom(rand,0.36f);
                PantsirSmoke.emit(p.offsetRandom(rand,0.15f),v,0.28f+rand.nextFloat()*0.18f,
                        21,i%3==0 ? 0x898681 : 0xd4cdc2,0.37f);
            }
            return;
        }
        if (burst.kind()==MISSILE_BLAST) {
            PantsirMissileRenderer.finish(-(int)burst.round(),p);
            var cloud=mc.particleEngine.createParticle(SKY_HIT.get(),p.x,p.y,p.z,0,0,0);
            if (cloud instanceof SkyBlast volume) volume.ignite(burst,n,step,4.7f);
            for (int i=0;i<28 && detailBudget>0;i+=step) {
                detailBudget--;
                var speed=Vec3.ZERO.offsetRandom(rand,1.6f).add(0,0.28,0);
                emit(SKY_TRACER,p,speed,0.065f,7+rand.nextInt(7),0xffbd54,0.9f);
            }
            return;
        }
        if (burst.kind()==SHOT || burst.kind()==SALVO) {
            SkyRanger vehicle=mc.level.getEntity(burst.vehicleId()) instanceof SkyRanger s ? s : null;
            boolean pair=burst.kind()==SALVO;
            float partial=mc.getTimer().getGameTimeDeltaPartialTick(false);
            if (vehicle!=null) {
                if (!pair || (burst.round()&3)==0) vehicle.beginRecoil(partial);
                SkyCases.eject(vehicle,burst.round());
            }
            boolean optic = crew && SkyOptics.active() && vehicle!=null && vehicle.seat(mc.player)==SkyRanger.GUNNER;
            var tracer = emit(SKY_TRACER,p,Vec3.ZERO,0.105f,SkyBallistics.LIFETIME,0xffffff,1);
            if (tracer!=null) {
                tracer.round = burst;
                tracer.origin=p.subtract(n.scale(SkyBallistics.MUZZLE));
                if (!pair) tracer.barrel=vehicle;
                tracer.advance();
                tracers.put(burst.round(),tracer);
            }
            // Only the visual effects use the interpolated pose. The packet's
            // velocity includes hull motion and is not the direction of the bore.
            if (!pair && vehicle!=null) {
                p=vehicle.muzzle(partial);
                n=vehicle.barrelDirection(partial);
            }
            // A short hot core followed by expanding gas. The sight looks
            // straight down the barrel, so attenuate the flare in that view.
            // Stagger the cores so both adjacent bores remain legible from the side.
            Vec3 front = pair ? p.add(n.scale(0.10+0.22*(burst.round()&1))) : p;
            if (!pair || (burst.round()&1)==0) FireHeat.flash(front,1.6f,7,2);
            boolean distant=range>128 || SkyEffectView.depthScale(range)<1
                    || VoxyView.active() && range>mc.gameRenderer.getRenderDistance()*0.65;
            var flash=emit(SKY_MUZZLE,front,n.scale(0.12),pair && !distant ? 0.13f : 0.48f+rand.nextFloat()*0.11f,1,0xffedcf,
                    optic ? 0.14f : distant ? 0.84f : 1);
            if (flash!=null) {
                flash.distantMuzzle=distant;
                if (!pair) flash.barrel=vehicle;
            }
            if (detailBudget<=0) return;
            if (pair) {
                int count=step==1 && !optic ? 3 : 1;
                for (int i=0;i<count && detailBudget>0;i++) {
                    detailBudget--;
                    var v=n.scale(0.14+0.3*rand.nextDouble()).add(0,0.06,0).offsetRandom(rand,0.19f);
                    PantsirSmoke.emit(p,v,0.53f+rand.nextFloat()*0.32f,16,0xccc7bd,optic ? 0.25f : 0.46f);
                }
                return;
            }
            if (step==1 && !optic) {
                var core=emit(SKY_FRAGMENTS,p.add(n.scale(0.52)),n.scale(0.19),0.54f,2,0xfff5cc,0.7f);
                if (core!=null) {
                    core.barrel=vehicle;
                    core.boreOffset=0.52f;
                }
            }
            boolean linger=needsPowder(burst.vehicleId(),step==1 ? 10 : 16);
            int count=step==1 && !optic ? 2 : 1;
            for (int i=0;i<count && detailBudget>0;i++) {
                detailBudget--;
                boolean longPuff=linger && i==0;
                var drift=longPuff ? Vec3.ZERO.offsetRandom(rand,0.09f).add(n.scale(0.19+rand.nextDouble()*0.11))
                        .add(0,0.055,0) : Vec3.ZERO.offsetRandom(rand,0.21f).add(n.scale(0.28+0.31*rand.nextDouble()));
                // Keep powder smoke visible through the sight while clearing the reticle.
                if (optic) drift=drift.add(0,0.065,0);
                var smoke=emit(SKY_PUFF,p,drift,1.31f+rand.nextFloat()*0.55f,
                        longPuff ? 94+rand.nextInt(7) : distant ? 9 : 14+rand.nextInt(4),
                        0xd4cdc5,optic ? 0.31f : step==1 ? 0.355f : 0.41f);
                if (smoke!=null) {
                    smoke.muzzleGas=true;
                    smoke.distantMuzzle=distant;
                    smoke.barrel=vehicle;
                    if (longPuff) {
                        smoke.lingering=true;
                        smoke.source=burst.vehicleId();
                        powder.addLast(smoke);
                    }
                }
                if (step==1 && !optic) {
                    var spark=emit(SKY_TRACER,front,Vec3.ZERO.offsetRandom(rand,0.28f).add(n.scale(0.41)),
                            0.043f+rand.nextFloat()*0.04f,2+rand.nextInt(2),0xffefc8,1);
                    if (spark!=null) spark.barrel=vehicle;
                }
            }
            return;
        }

        impact(mc,burst,range,step,1);
    }

    // Hornet and Mavic supply ground dust in a separate pre-crater packet.
    // KVN and Swift already carry the contact normal and material here.
    static final float MISSILE_SCALE=1.62f, AIRFRAME_BLAST_SCALE=2.05f;

    static void aircraftBlast(Vec3 point,long seed,float scale,SkyBurst impact) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || blastTextures==null) return;
        float range=(float)SkyEffectView.range(mc,point);
        if (range>SkyBurst.VIEW_RANGE) return;
        Vec3 normal=Vec3.ZERO;
        scale=Mth.clamp(scale,.55f,AIRFRAME_BLAST_SCALE);
        if (impact!=null && impact.kind()!=AIRBURST) {
            normal=impact.vector().normalize();
            SkyDust.emit(mc.level,point,normal,impact.kind(),blastTextures,SMOKE,1.12f*scale,scale);
        } else if (impact==null && mc.player!=null && VoxyView.loaded(mc.level,point.x,point.z)) {
            var hit=mc.level.clip(new ClipContext(point.add(0,.06,0),point.subtract(0,.95,0),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,mc.player));
            if (hit.getType()==HitResult.Type.BLOCK && hit.getDirection()==Direction.UP
                    && mc.level.getFluidState(hit.getBlockPos()).isEmpty()) normal=new Vec3(0,1,0);
        }
        Vec3 center=point.add(normal.scale(.15*scale));
        FireHeat.impact(center.add(0,.4*scale,0),scale);
        var setting=mc.options.particles().get();
        int step=setting==ParticleStatus.MINIMAL || range>72 ? 4 :
                setting==ParticleStatus.DECREASED || range>32 ? 2 : 1;
        budget(mc.level);
        if (blastBudget<=0) return;
        int detail=blastBudget--<=3 ? 4 : step;
        DronePlume.emit(mc.level,center,normal,scale,seed,detail,blastTextures);
        if (range>96) return;
        var rng=mc.level.random;
        for (int i=0;i<32 && detailBudget>0;i+=detail) {
            detailBudget--;
            double angle=i*2.39996;
            double speed=(.24+.52*rng.nextDouble())*scale;
            var v=new Vec3(Math.cos(angle)*speed,.13+speed*rng.nextDouble(),Math.sin(angle)*speed);
            v=v.add(normal.scale(Math.max(0,.04-v.dot(normal))));
            // Thin the loose debris independently of sparks and smoke.
            if (HornetDebris.keepFragment(i/detail)) {
                var debris=mc.particleEngine.createParticle(DEBRIS.get(),center.x,center.y,center.z,v.x,v.y,v.z);
                if (debris!=null) debris.scale((.9f+rng.nextFloat()*1.24f)*scale);
            }
            if (i%3!=0) emit(SKY_TRACER,center,v.scale(1.12),.027f+.029f*rng.nextFloat(),
                    5+rng.nextInt(7),0xff9a32,.93f);
        }
    }

    private static void impact(Minecraft mc,SkyBurst burst,float range,int step,float scale) {
        var rand=mc.level.random;
        Vec3 p=burst.point(), n=burst.vector().normalize();
        boolean air = burst.kind()==AIRBURST || burst.kind()==HORNET_HIT, metal = burst.kind()==METAL;
        boolean hot = air || metal || burst.kind()==STONE;
        Vec3 at = p.add(n.scale(0.065));
        Vec3 blast=at.add(n.scale(air ? 0 : 0.13));
        if (blastBudget<=0) return;
        // Debris from nearby impacts cannot exhaust the cloud allowance.
        int detail=blastBudget--<=3 ? 4 : step;
        var cloud=mc.particleEngine.createParticle(SKY_HIT.get(),blast.x,blast.y,blast.z,0,0,0);
        if (cloud instanceof SkyBlast volume) volume.ignite(burst,n,detail,scale);
        if (burst.kind()==HORNET_HIT) return;
        if (step>=4 || range>=48 || detailBudget<=0 || SkyEffectView.depthScale(range)<1) return;
        float heat=Mth.clamp((32f-range)/18f,0,1);
        if (hot && heat>0)
            emit(SKY_FRAGMENTS,at,n.scale(0.15),air ? 1.34f : 0.87f,4,0xffd18c,heat);
        // SkyDust supplies the delayed ground plume after the initial flash.
        var chips = switch (burst.kind()) {
            case WOOD -> SKY_SPLINTER;
            case GLASS -> SKY_SHARD;
            case SOIL, SOFT -> SKY_DIRT;
            default -> SKY_CHIP;
        };
        int count = air ? 6 : metal ? 7 : burst.kind()==SOFT ? 2 : 5;
        for (int i=0;i<count && detailBudget>0;i+=step) {
            detailBudget--;
            Vec3 spray = Vec3.ZERO.offsetRandom(rand,air ? 1.2f : 0.88f);
            if (!air) spray = spray.add(n.scale(0.17+rand.nextDouble()*0.4-spray.dot(n)));
            if (hot && heat>0) emit(SKY_TRACER,at,spray,0.07f+rand.nextFloat()*0.08f,4+rand.nextInt(5),0xffd797,heat);
            if (i<4 && burst.kind()!=SOFT) emit(chips,at,spray.scale(0.52),0.18f+rand.nextFloat()*0.13f,
                    7+rand.nextInt(6),0xffffff,1);
        }
    }

    // Observe AFS deltas before they enter its map. This covers every ignition
    // source and does not replay an entire fire on a periodic full sync.
    public static void ignitions(FireCellsPayload packet) {
        Minecraft mc=Minecraft.getInstance();
        ClientLevel level=mc.level;
        if (level==null || !level.dimension().location().equals(packet.dimension())) return;
        budget(level);
        Vec3 eye=Display.fireEye(mc);
        for (int i=0; i<packet.positions().length && ignitionBudget>0; i++) {
            long key=packet.positions()[i];
            if (packet.intensity()[i]==0 || (packet.progress()[i]&255)>24 || BlockFireClient.burning(key)) continue;
            BlockPos pos=BlockPos.of(key);
            if (pos.distToCenterSqr(eye)>64*64 || !level.hasChunkAt(pos)) continue;
            Vec3 point=Vec3.atBottomCenterOf(pos).add(0,0.08,0);
            Direction face=Direction.UP;
            if ((packet.flags()[i]&1)==0) {
                if (level.isEmptyBlock(pos)) continue;
                double best=Double.POSITIVE_INFINITY;
                for (Direction side:FIRE_FACES) {
                    BlockPos next=pos.relative(side);
                    double distance=next.distToCenterSqr(eye);
                    if (distance>=best || !level.hasChunkAt(next) || !level.isEmptyBlock(next)) continue;
                    best=distance;
                    face=side;
                }
                if (!Double.isFinite(best)) continue;
                point=Vec3.atCenterOf(pos).relative(face,0.54);
            }
            ignitionBudget--;
            if (point.distanceToSqr(eye)<36*36) {
                // A separate puff at every block would obscure the shared flame.
                emit(SKY_TRACER,point,Vec3.ZERO.offsetRandom(level.random,.083f).add(0,.14,0),
                        .027f,9,0xff9b3c,.86f);
                continue;
            }
            mc.particleEngine.createParticle(SKY_KINDLE.get(),point.x,point.y,point.z,
                    face.getStepX(),face.getStepY(),face.getStepZ());
        }
    }

    private static final class Kindling extends TextureSheetParticle {
        private final SpriteSet frames;

        Kindling(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,SpriteSet frames) {
            super(level,x,y,z);
            this.frames=frames;
            lifetime=18;
            hasPhysics=false;
            gravity=-0.095f;
            friction=0.91f;
            xd=dx*0.033;
            yd=0.036+dy*0.023;
            zd=dz*0.033;
            quadSize=0.29f;
            setSpriteFromAge(frames);
        }

        @Override public void tick() {
            super.tick();
            if (!isAlive()) return;
            float f=(float)age/lifetime;
            setSpriteFromAge(frames);
            quadSize=0.26f+0.24f*Mth.sin(f*Mth.PI);
            setColor(1,0.95f-0.46f*f,0.56f-0.43f*f);
            setAlpha(1-f*f);
            if (age%4!=1 || Minecraft.getInstance().level!=level) return;
            budget(level);
            if (detailBudget<2) return;
            detailBudget-=2;
            Vec3 pos=new Vec3(x,y,z);
            Vec3 wind=ru.player.firesystem.client.BlockFireClient.wind().scale(0.035);
            emit(SKY_PUFF,pos,wind.offsetRandom(random,0.03f).add(0,0.10,0),
                    0.48f+0.34f*f,32,0x353535,0.43f);
            emit(SKY_TRACER,pos,wind.offsetRandom(random,0.085f).add(0,0.16,0),
                    0.033f,9,0xff9b3c,0.88f);
        }
        @Override public int getLightColor(float partial) { return LightTexture.FULL_BRIGHT; }
        @Override public ParticleRenderType getRenderType() { return GAS; }
    }

    // Capture once on the first draw, which can be most of a tick after the
    // packet. Never steer an airborne tracer with subsequent turret motion.
    record Launch(Vec3 tip, Vec3 axis, Vec3 motion, float start) {
        Vec3 head(Vec3 predicted, float time, Vec3 hit) {
            if (time>=2) return predicted;
            double elapsed=Math.max(0,time-start);
            double travel=0.16+SkyBallistics.SPEED*elapsed;
            Vec3 local=tip.add(axis.scale(travel)).add(motion.scale(elapsed));
            if (hit!=null) {
                // A nearby wall can end the flight before the transition finishes.
                double distance=tip.distanceTo(hit);
                if (time<1) return travel>=distance ? hit : tip.lerp(hit,travel/distance);
                if (tip.distanceToSqr(local)>=distance*distance) local=hit;
            }
            return local.lerp(predicted,Mth.smoothstep(elapsed/(2-start)));
        }
    }

    private static final class Sprite extends TextureSheetParticle {
        private final boolean lit,smoke,chip;
        private float size,opacity;
        private SkyBurst round;
        private Vec3 origin;
        private Launch launch;
        private SkyRanger emitter,barrel;
        private float ventX,boreOffset;
        private int source;
        private boolean stopped,muzzleGas,barrelSmoke,distantMuzzle,foam,lingering;
        private int powderAmbient=-1;
        private SkyEffectView.Sightline sightline;

        Sprite(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,
               SimpleParticleType type,SpriteSet frames) {
            super(level,x,y,z);
            smoke = type==SKY_PUFF.get();
            lit = type==SKY_MUZZLE.get() || type==SKY_GLOW.get() || type==SKY_TRACER.get()
                    || type==SKY_FRAGMENTS.get();
            chip = !lit && !smoke;
            hasPhysics = chip || smoke;
            gravity = smoke ? -0.047f : chip ? 0.91f : 0.07f;
            friction = smoke ? 0.89f : 0.95f;
            xd=dx; yd=dy; zd=dz;
            roll=oRoll=random.nextFloat()*Mth.TWO_PI;
            pickSprite(frames);
            configure(0.3f,8,0xffffff,1);
        }

        boolean oldEnough(int ticks) { return age>=ticks; }

        void sparkPhysics() {
            hasPhysics = true;
            gravity = .48f;
        }

        void surfaceFoam() {
            foam=true;
            gravity=0;
            friction=0.94f;
        }

        void configure(float radius,int ticks,int rgb,float opacity) {
            size=quadSize=radius;
            lifetime=ticks;
            this.opacity=alpha=opacity;
            setColor((rgb>>16&255)/255f,(rgb>>8&255)/255f,(rgb&255)/255f);
        }

        @Override public void tick() {
            if (round!=null) {
                barrel=null; // Don't replay the launch if the first tick was off screen.
                if (age>=1) launch=null;
                if (++age>=lifetime || stopped) remove();
                else advance();
                return;
            }
            if (!smoke && barrel!=null) {
                // Particle.move uses the bounding box, so detach it at the last
                // rendered position too, or the sparks jump back to packet time.
                setPos(x,y,z);
                barrel=null;
            }
            super.tick();
            if (barrel!=null) {
                var at=barrel.muzzle(1);
                setPos(at.x,at.y,at.z);
                if (age>=(muzzleGas ? 1 : 3) || barrel.isRemoved()) {
                    xo=x; yo=y; zo=z;
                    var motion=barrel.getPosition(1).subtract(barrel.getPosition(0)).scale(0.25);
                    xd+=motion.x; yd+=motion.y; zd+=motion.z;
                    barrel=null;
                }
            }
            if (emitter!=null) {
                var at=emitter.exhaust(ventX,age,1);
                setPos(at.x,at.y,at.z);
                if (age>=4 || emitter.isRemoved()) {
                    var flow=emitter.exhaust(ventX,age+1,1).subtract(at)
                            .add(emitter.position().subtract(emitter.getPosition(0)).scale(0.4))
                            .offsetRandom(random,0.045f);
                    xd=flow.x; yd=flow.y; zd=flow.z;
                    emitter=null;
                }
            }
            float t = (float)age/lifetime;
            alpha = opacity*(1-t*t);
            if (foam) {
                // The surface is animated per frame, including entry and fade.
                quadSize=size*1.65f;
            } else if (lingering) {
                quadSize=size*(0.52f+0.64f*age/(age+7f)+0.22f*t);
                alpha=opacity*powderFade(t);
                if (alpha<1/255f) remove();
            } else if (smoke) {
                quadSize = size*(0.52f+1.35f*t);
                alpha = opacity*(1-t);
                if (alpha<1/255f) remove();
            } else if (chip) {
                oRoll=roll;
                roll+=0.42f;
            } else quadSize = size*(1-0.44f*t);
        }

        void advance() {
            xo=x; yo=y; zo=z;
            Vec3 from = new Vec3(x,y,z);
            var predicted = SkyBallistics.position(round.point(),round.vector(),age+1);
            var next = SkyBallistics.limit(origin,from,predicted);
            stopped = next!=predicted;
            var player = Minecraft.getInstance().player;
            if (player!=null && level.hasChunkAt(BlockPos.containing(next))) {
                // The shooter may be outside entity tracking range. SALVO is
                // the Pantsir packet and uses the first solid collision face.
                var block=level.clip(round.kind()==SALVO
                        ? new ClipContext(from,next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player)
                        : SkyBallistics.prediction(from,next,player));
                if (block.getType()!=HitResult.Type.MISS) {
                    next=block.getLocation();
                    stopped=true;
                }
            }
            setPos(next.x,next.y,next.z);
        }

        @Override public void remove() {
            if (round!=null) tracers.remove(round.round(),this);
            if (lingering) powder.remove(this);
            super.remove();
        }

        @Override public int getLightColor(float partial) {
            if (lit) return LightTexture.FULL_BRIGHT;
            if (!muzzleGas && !barrelSmoke) return super.getLightColor(partial);
            if (powderAmbient<0) powderAmbient=VoxyView.loaded(level,x,z)
                    ? super.getLightColor(partial) : LightTexture.pack(0,15);
            return powderLight(powderAmbient,age+partial,muzzleGas);
        }

        @Override public ParticleRenderType getRenderType() {
            if (round!=null || distantMuzzle) return GAS;
            return lit ? LIGHT : smoke ? SMOKE : ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
        }

        private Vec3 interpolated(float partial) {
            return new Vec3(Mth.lerp(partial,xo,x),Mth.lerp(partial,yo,y),Mth.lerp(partial,zo,z));
        }

        @Override public AABB getRenderBoundingBox(float partial) {
            if (barrel!=null && !barrel.isRemoved()) return SkyEffectView.bounds(barrel.getPosition(partial),8);
            if (launch!=null) return SkyEffectView.bounds(interpolated(partial),4+2*SkyBallistics.SPEED);
            if (round!=null || distantMuzzle) return SkyEffectView.bounds(interpolated(partial),4);
            return super.getRenderBoundingBox(partial);
        }

        private void renderFoam(VertexConsumer out,Camera camera,float partial) {
            float t=Mth.clamp((age+partial)/lifetime,0,1);
            float fade=(float)Mth.smoothstep(Math.min(1,t*5))*(1-(float)Mth.smoothstep(t));
            float a=opacity*fade;
            if (a<0.10f) return;
            float radius=size*(0.68f+0.97f*t);
            float c=radius*Mth.cos(roll),s=radius*Mth.sin(roll);
            Vec3 eye=camera.getPosition();
            float x0=(float)(Mth.lerp(partial,xo,x)-eye.x);
            float y0=(float)(y-eye.y);
            float z0=(float)(Mth.lerp(partial,zo,z)-eye.z);
            int light=getLightColor(partial);
            // Emit a horizontal surface directly. Some renderers replace the
            // vanilla billboard code and always rotate it towards the player.
            out.addVertex(x0+c-s,y0,z0+s+c).setUv(getU1(),getV1()).setColor(rCol,gCol,bCol,a).setLight(light);
            out.addVertex(x0+c+s,y0,z0+s-c).setUv(getU1(),getV0()).setColor(rCol,gCol,bCol,a).setLight(light);
            out.addVertex(x0-c+s,y0,z0-s-c).setUv(getU0(),getV0()).setColor(rCol,gCol,bCol,a).setLight(light);
            out.addVertex(x0-c-s,y0,z0-s+c).setUv(getU0(),getV1()).setColor(rCol,gCol,bCol,a).setLight(light);
        }

        private void renderDistantMuzzle(VertexConsumer out,Camera camera,float partial) {
            Vec3 point=interpolated(partial);
            Vec3 delta=point.subtract(camera.getPosition());
            double range=delta.length();
            float scale=SkyEffectView.depthScale(range);
            if (scale<1 && blocked(camera,point,range,scale)) return;
            float original=quadSize;
            quadSize=Math.max(original,(smoke ? 4.5f : 2.8f)*SkyEffectView.pixelSize(range))*scale;
            var rotation=new org.joml.Quaternionf(camera.rotation()).rotateZ(roll);
            renderRotatedQuad(out,rotation,(float)delta.x*scale,(float)delta.y*scale,(float)delta.z*scale,partial);
            quadSize=original;
        }

        private boolean blocked(Camera camera,Vec3 point,double distance,float scale) {
            if (sightline==null) sightline=new SkyEffectView.Sightline();
            return sightline.blocked(camera.getPosition(),point,distance,scale);
        }

        @Override public void render(VertexConsumer out,Camera camera,float partial) {
            // An impact packet can retire a round between the particle tick and draw.
            if (!isAlive()) return;
            if (foam) {
                renderFoam(out,camera,partial);
                return;
            }
            if (barrel!=null && barrel.isRemoved()) barrel=null;
            if (barrel!=null && round!=null) {
                launch=new Launch(barrel.muzzle(partial),barrel.barrelDirection(partial),
                        barrel.getPosition(1).subtract(barrel.getPosition(0)),partial);
                barrel=null;
            }
            if (barrel!=null) {
                // The flash and attached gas follow the recoiling barrel.
                var tip=barrel.muzzle(partial);
                if (boreOffset!=0) tip=tip.add(barrel.barrelDirection(partial).scale(boreOffset));
                xo=x=tip.x; yo=y=tip.y; zo=z=tip.z;
            }
            if (emitter!=null) {
                // Use the same interpolated pose as the grille on this frame,
                // including when the particle queue is a tick behind the hull.
                var p=emitter.exhaust(ventX,age+partial,partial);
                xo=x=p.x; yo=y=p.y; zo=z=p.z;
            }
            if (smoke && alpha<1/255f) return;
            if (round!=null) {
                Vec3 head = interpolated(partial);
                Vec3 start=round.point();
                if (launch!=null) {
                    head=launch.head(head,age+partial,stopped ? new Vec3(x,y,z) : null);
                    start=launch.tip();
                }
                Vec3 eye = head.subtract(camera.getPosition());
                double distance=eye.length();
                float scale=SkyEffectView.depthScale(distance);
                if (scale<1 && blocked(camera,head,distance,scale)) return;
                Vec3 dir = launch!=null ? head.subtract(start).normalize() : new Vec3(x-xo,y-yo,z-zo).normalize();
                Vec3 width = dir.cross(eye).normalize();
                double length = Math.min(Math.min(2.55,distance*0.052),head.distanceTo(start));
                eye=eye.scale(scale);
                Vec3 tail = eye.subtract(dir.scale(length*scale));
                // Only the small, alpha-blended core persists to the range limit.
                // Keep the additive-looking glow local even with the sight zoomed.
                Vec3 toward=eye.scale(-1/Math.max(0.001,distance*scale));
                if (width.lengthSqr()<0.01) width=new Vec3(camera.getLeftVector());
                Vec3 along=width.cross(toward).normalize();
                double widthAtRange=Mth.clamp(distance*0.0046/SkyOptics.zoom(partial),0.023,0.23);
                float pixel=SkyEffectView.pixelSize(distance);
                if (distance>=78 && widthAtRange<=pixel*1.5) {
                    // At two pixels across a single strip covers the same silhouette
                    // as six rounded quads. Retain an end cap when viewed head-on.
                    double r=1.05*pixel*scale;
                    double sx=width.x*r, sy=width.y*r, sz=width.z*r;
                    double tx=along.x*r, ty=along.y*r, tz=along.z*r;
                    vertex(out,eye,tx+sx,ty+sy,tz+sz,0xfff6dc,0.82f);
                    vertex(out,tail,sx-tx,sy-ty,sz-tz,0xfff6dc,0.82f);
                    vertex(out,tail,-tx-sx,-ty-sy,-tz-sz,0xfff6dc,0.82f);
                    vertex(out,eye,tx-sx,ty-sy,tz-sz,0xfff6dc,0.82f);
                    return;
                }
                double radius=Math.max(widthAtRange,1.25*pixel)*scale;
                float glow=Mth.clamp((78f-(float)distance)/54f,0,1);
                if (glow>0) {
                    capsule(out,eye,tail,width,along,radius*4.2,0xffbf78,0.26f*glow,0);
                    capsule(out,eye,tail,width,along,radius*2,0xffce88,0.56f*glow,0);
                }
                capsule(out,eye,tail,width,along,radius,0xfff6dc,1,0.46f);
                return;
            }
            if (smoke && !distantMuzzle) {
                var eye=camera.getPosition();
                var p=interpolated(partial).subtract(eye);
                if (GasSpace.clipper(level,eye,(float)p.x,(float)p.y,(float)p.z,quadSize*1.45f)!=null) {
                    int tint=(int)(255*rCol)<<16 | (int)(255*gCol)<<8 | (int)(255*bCol);
                    SkyDust.volume(out,camera,sprite,(float)p.x,(float)p.y,(float)p.z,quadSize,1,roll,
                            0,alpha,tint,getLightColor(partial));
                    return;
                }
            }
            if (distantMuzzle) renderDistantMuzzle(out,camera,partial);
            else super.render(out,camera,partial);
        }

        private void capsule(VertexConsumer out,Vec3 a,Vec3 b,Vec3 width,Vec3 along,
                             double radius,int rgb,float alpha,float edge) {
            for (int sign=-1;sign<=1;sign+=2) {
                Vec3 p=sign>0?a:b, q=sign>0?b:a;
                double r=radius*sign;
                double sx=width.x*r, sy=width.y*r, sz=width.z*r;
                double tx=along.x*r, ty=along.y*r, tz=along.z*r;
                vertex(out,p,sx,sy,sz,rgb,edge);
                vertex(out,q,sx,sy,sz,rgb,edge);
                vertex(out,q,0,0,0,rgb,alpha);
                vertex(out,p,0,0,0,rgb,alpha);
                // Two quads per rounded end, no per-vertex vector allocations.
                vertex(out,p,0,0,0,rgb,alpha);
                vertex(out,p,-sx,-sy,-sz,rgb,edge);
                vertex(out,p,(tx-sx)*0.707,(ty-sy)*0.707,(tz-sz)*0.707,rgb,edge);
                vertex(out,p,tx,ty,tz,rgb,edge);
                vertex(out,p,0,0,0,rgb,alpha);
                vertex(out,p,tx,ty,tz,rgb,edge);
                vertex(out,p,(tx+sx)*0.707,(ty+sy)*0.707,(tz+sz)*0.707,rgb,edge);
                vertex(out,p,sx,sy,sz,rgb,edge);
            }
        }

        private void vertex(VertexConsumer out,Vec3 p,double dx,double dy,double dz,int rgb,float opacity) {
            out.addVertex((float)(p.x+dx),(float)(p.y+dy),(float)(p.z+dz)).setUv((getU0()+getU1())/2,(getV0()+getV1())/2)
                    .setColor(rgb>>16&255,rgb>>8&255,rgb&255,(int)(255*opacity))
                    .setLight(LightTexture.FULL_BRIGHT);
        }
    }
}
