package dev.kvn.client;

import dev.kvn.GeranWreck;
import dev.kvn.Hornet;
import dev.kvn.HornetBurst;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static dev.kvn.client.HornetSkin.Face;

/** Client debris sleeps on contact. No extra save data, drops or collision entities. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class HornetDebris {
    private static final ArrayDeque<Piece> pieces=new ArrayDeque<>();
    private static final int LIMIT=256, AIR_LIMIT=20*30, GROUND_LIFE=20*120;
    private static int impactCooldown,passCooldown;
    private static Impact impact,pass;

    private record Impact(KvnMod.FlightSound sound,Vec3 point,float gain,float pitch,double score) {}

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            pieces.clear();
            impactCooldown=passCooldown=0;
            impact=pass=null;
            HornetSkin.clear();
        }
    }

    public static void play(HornetBurst burst) {
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        Vec3 p=burst.center();
        if (burst.wreck()) {
            DroneAudio.playAt(mc,KvnMod.HORNET_PANEL,p,SoundSource.BLOCKS,1,.68f);
            DroneAudio.playAt(mc,KvnMod.AIRFRAME_HIT,p,SoundSource.BLOCKS,.78f,.76f);
        } else {
            DroneAudio.detonation(mc,dev.kvn.FlightNoise.Blast.wing(burst.variant()).sound(),p,1,
                    DroneAudio.contact(mc,p,.95));
            // A heavy warhead on the ground is already drawn from its point of contact.
            if (!GroundBlast.covers(p)) SkyParticles.aircraftBlast(p,burst.id(),SkyParticles.AIRFRAME_BLAST_SCALE,null);
        }
        double distance=SkyEffectView.range(mc,p);
        int step=mc.options.particles().get()==ParticleStatus.MINIMAL || distance>92 ? 4 :
                mc.options.particles().get()==ParticleStatus.DECREASED || distance>40 ? 2 : 1;
        if (distance>128) return;
        // All viewers of a breakup use the same shuffle, without sending per-piece data.
        long seed=burst.seed();
        var rng=RandomSource.create(seed);
        var scatter=new Scatter(seed);
        var models=mc.getModelManager();
        var plane=mc.level.getEntity(burst.id()) instanceof Hornet h ? h : null;
        // Shear the wing panels and fuselage into separate, textured pieces.
        // Every polygon that straddles a fracture is divided at that plane.
        boolean separateMotor = burst.variant().geran() && !burst.wreck();
        var model=models.getModel(HornetModels.model(burst.variant(), separateMotor ? "shell" : "airframe"));
        var section=new HornetSection(model.getParticleIcon());
        var surface=HornetSkin.surface(model,plane,burst.variant(),burst.cuts(),burst.torn());
        if (burst.variant().geran()) {
            // Preserve each livery and its own tail assembly. The propeller is
            // a separate OBJ, stowed across the shaft when the engine stops.
            List<Face> prop = burst.propeller() && burst.variant().propellers() > 0
                    ? HornetSkin.original(models.getModel(HornetModels.model(burst.variant(), "propeller"))) : List.of();
            var engine = new ArrayList<Face>();
            if (separateMotor)
                engine.addAll(HornetSkin.original(models.getModel(HornetModels.model(burst.variant(), "engine"))));
            engine.addAll(prop);
            geran(section, surface, engine, burst, scatter, rng);
            ignite(burst, burst.wreck() ? 2 : burst.damage()==HornetBurst.Damage.SCRAPS ? 7 : 4);
            return;
        }
        // Separate the tail before cutting across the span. Otherwise a wing root
        // can carry a detached strip of stabilizer a full block behind it.
        var tail=new ArrayList<Face>();
        List<Face> center=new ArrayList<>();
        split(section,surface,new Vec3(jitter(rng,.34),jitter(rng,.22),1),-.61+jitter(rng,.106),tail,center);
        for (int side:new int[]{-1,1}) {
            var wing=new ArrayList<Face>();
            var rest=new ArrayList<Face>();
            // Stay outside the top panel so its outer rim cannot float above a wing.
            double rootAt=.264+jitter(rng,.025);
            split(section,center,new Vec3(side,0,jitter(rng,.09)),rootAt,rest,wing);
            center=rest;
            int panels=burst.wreck() ? 1+rng.nextInt(2) : step==1 ? 3+rng.nextInt(3) : step==2 ? 3 : 2;
            for (int i=panels-1;i>0;i--) {
                double offset=rootAt+(1.49-rootAt)*(i+jitter(rng,.23))/panels;
                var tip=new ArrayList<Face>();
                var root=new ArrayList<Face>();
                split(section,wing,new Vec3(side,jitter(rng,.11),jitter(rng,.42)),offset,root,tip);
                add(tip,burst,burst.rotation(),scatter);
                wing=root;
            }
            add(wing,burst,burst.rotation(),scatter);
        }
        // Only wing panels keep their silhouette. Break the cabin, boom and fins
        // in all three directions, even at reduced particle settings.
        // Without an explosion they only snap apart.
        double size=burst.wreck() ? .62 : step==1 ? .235 : step==2 ? .28 : .33;
        shatter(section,center,burst,burst.rotation(),scatter,rng,size,8);
        shatter(section,tail,burst,burst.rotation(),scatter,rng,size,8);
        if (burst.propeller() && step==1) {
            for (int i = 0; i < burst.variant().propellers(); i++) {
                var prop = models.getModel(HornetModels.model(burst.variant(), i == 0 ? "propeller" : "propeller2"));
                var orientation = new Quaternionf(burst.rotation());
                if (burst.variant().propellers() == 1) orientation.rotateZ(burst.rotor());
                shatter(new HornetSection(prop.getParticleIcon()),HornetSkin.original(prop),burst,
                        orientation,scatter,rng,size,4);
            }
        }
        ignite(burst,burst.damage()==HornetBurst.Damage.SCRAPS ? 5 : 2);
    }

    // The largest pieces of a breakup trail fire and soot until they land.
    private static void ignite(HornetBurst burst,int count) {
        pieces.stream().filter(p->p.age==0 && p.source==burst.id())
                .sorted(java.util.Comparator.comparingDouble(p->-p.diameter)).limit(count)
                .forEach(p->p.fire=30+p.faces.size()%5*9);
    }

    /** The wing falls away from an aircraft that is still in the air. */
    static void loseWing(Hornet plane,int side) {
        var mc=Minecraft.getInstance();
        var pose=plane.modelPose(1);
        Vec3 center=plane.position().add(0,plane.variant().pivot(),0).add(pose.offset());
        if (mc.level==null || SkyEffectView.range(mc,center)>128) return;
        var model=mc.getModelManager().getModel(HornetModels.model(plane.variant(),"airframe"));
        var section=new HornetSection(model.getParticleIcon());
        var skin=HornetSkin.surface(model,null,plane.variant(),plane.holes(),0);
        var wing=new ArrayList<Face>();
        HornetSkin.tear(skin,plane.variant(),side,section,wing);
        if (wing.isEmpty()) return;
        var burst=new HornetBurst(plane.getId(),plane.variant(),center,plane.getDeltaMovement(),pose.rotation(),0,
                false,HornetBurst.Damage.BLAST,0,plane.holes());
        var piece=new Piece(wing,burst,pose.rotation(),new Scatter(burst.seed()),Bounds.of(wing));
        // The freed panel keeps its speed for a moment, lifts off and lags behind the hull.
        piece.velocity=plane.getDeltaMovement().scale(.8)
                .add(new Vec3(pose.rotation().transform(new Vector3f(side*.16f,.17f,0))));
        piece.fire=70;
        enqueue(piece);
        int chips=plane.variant().geran() ? 6 : 3;
        for (int i=0;i<chips;i++) PantsirSmoke.emit(piece.pos.offsetRandom(mc.level.random,.8f),
                plane.getDeltaMovement().scale(.3),.5f,46,0x3a3734,.7f);
    }

    /** What stays on the ground of a Geran. Its seed leaves the same stumps that lost the flying tips. */
    static List<Face> hull(GeranWreck wreck) {
        var models=Minecraft.getInstance().getModelManager();
        var model=models.getModel(HornetModels.model(wreck.variant(),"airframe"));
        var section=new HornetSection(model.getParticleIcon());
        var skin=HornetSkin.surface(model,null,wreck.variant(),wreck.cuts(),wreck.torn());
        skin=crash(section,skin,wreck.variant(),wreck.torn(),wreck.seed(),null);
        skin=new ArrayList<>(skin);
        if (wreck.propeller() && wreck.variant().propellers()>0)
            skin.addAll(HornetSkin.original(models.getModel(HornetModels.model(wreck.variant(),"propeller"))));
        return Scorch.apply(skin,Bounds.of(skin).extent,(int)wreck.seed()&255,true);
    }

    // Breaks the span of a crashed hull. The entity and the packet of the same crash share the seed.
    private static List<Face> crash(HornetSection section,List<Face> skin,dev.kvn.WingVariant variant,int torn,long seed,
                                    List<List<Face>> tips) {
        var rng=RandomSource.create(seed);
        int side=rng.nextBoolean() ? 1 : -1;
        // Ragged breaches, scorched rims and closed edges on the broken skin.
        skin=HornetSkin.cut(skin,new Vec3(.065*side,.16,-.62+jitter(rng,.26)),.165,rng.nextLong(),section);
        long tear=rng.nextLong();
        if ((torn & (side>0 ? 1 : 2))==0) skin=HornetSkin.cut(skin,new Vec3(1.12*side,.02,-.94),.18,tear,section);
        // A loose lead is visible across the broken upper skin.
        section.lead(skin,new Vec3(.01,.135,-.98),new Vec3(-.13*side,.26,-.66),new Vec3(.06,.12,-.35));
        for (int sign:new int[]{side,-side}) {
            var axis=new Vec3(sign,jitter(rng,.18),jitter(rng,.15));
            if ((torn & (sign>0 ? 1 : 2))!=0) continue;
            var inner=new ArrayList<Face>();
            var tip=new ArrayList<Face>();
            split(section,skin,axis,GeranWreck.wingEnd(variant,torn,seed,sign),inner,tip);
            skin=inner;
            if (tips!=null) tips.add(tip);
        }
        return skin;
    }

    // A crash drops the wing tips, and the hull stays as an entity. A detonation
    // separates both wings, nose, fuselage and motor at the imported seams.
    // A missile rips those into scraps. Never sample away the large parts.
    private static void geran(HornetSection section, List<Face> skin, List<Face> engine, HornetBurst burst,
                              Scatter scatter, RandomSource rng) {
        var rotation = burst.rotation();
        if (burst.wreck()) {
            var tips = new ArrayList<List<Face>>();
            crash(section,skin,burst.variant(),burst.torn(),burst.seed(),tips);
            for (var tip : tips) fragment(tip,burst,rotation,scatter);
            return;
        }
        boolean scraps = burst.damage() == HornetBurst.Damage.SCRAPS;
        int side = rng.nextBoolean() ? 1 : -1;
        skin = HornetSkin.cut(skin, new Vec3(.065*side,.16,-.62+jitter(rng,.26)), .165, rng.nextLong(), section);
        skin = HornetSkin.cut(skin, new Vec3(1.12*side,.02,-.94), .18, rng.nextLong(), section);
        for (int sign : new int[]{side,-side}) {
            var inner = new ArrayList<Face>();
            var wing = new ArrayList<Face>();
            split(section, skin, new Vec3(sign,jitter(rng,.18),jitter(rng,.15)),.39,inner,wing);
            skin = inner;
            if (scraps) {
                shatter(section,wing,burst,rotation,scatter,rng,.82,5);
                continue;
            }
            var panel = new ArrayList<Face>();
            var tip = new ArrayList<Face>();
            split(section,wing,new Vec3(sign,.06,jitter(rng,.24)),1.39+jitter(rng,.21),panel,tip);
            fragment(panel,burst,rotation,scatter);
            fragment(tip,burst,rotation,scatter);
        }
        // The motor is a separate Blockbench group, including only
        // the piston variant's own propeller. Leads stay on the hull.
        fragment(engine,burst,rotation,scatter);
        double seam = burst.variant().propellers() > 0 ? -2.08 : -1.71;
        for (int i=-1;i<=1;i++) {
            section.lead(skin,new Vec3(i*.057,.02,seam+.02),new Vec3(i*.12,.09,seam-.18),
                    new Vec3(i*.14-.08,-.078,seam-.37+.06*i));
        }
        if (scraps) {
            shatter(section,skin,burst,rotation,scatter,rng,.58,6);
            return;
        }
        var mid = new ArrayList<Face>();
        var nose = new ArrayList<Face>();
        split(section,skin,new Vec3(.31,jitter(rng,.32),1),1.2+jitter(rng,.29),mid,nose);
        fragment(nose,burst,rotation,scatter);
        fragment(mid,burst,rotation,scatter);
    }

    private static void fragment(List<Face> faces, HornetBurst burst, Quaternionf rotation, Scatter scatter) {
        if (faces.isEmpty()) return;
        var piece = new Piece(faces,burst,rotation,scatter,Bounds.of(faces));
        if (burst.wreck()) piece.velocity = piece.velocity.scale(.23).add(0,.07,0);
        enqueue(piece);
    }

    private record Bounds(Vec3 center, Vector3f extent) {
        static Bounds of(List<Face> faces) {
            var min=new Vector3f(Float.POSITIVE_INFINITY);
            var max=new Vector3f(Float.NEGATIVE_INFINITY);
            var point=new Vector3f();
            for (var f:faces) for (var v:f.points()) {
                var p=v.pos();
                point.set((float)p.x,(float)p.y,(float)p.z);
                min.min(point);
                max.max(point);
            }
            return new Bounds(new Vec3(new Vector3f(min).add(max).mul(.5f)),max.sub(min));
        }
    }

    private static void shatter(HornetSection section,List<Face> faces,HornetBurst burst,Quaternionf rotation,
                                Scatter scatter,RandomSource rng,double size,int depth) {
        if (faces.isEmpty()) return;
        var bounds=Bounds.of(faces);
        // Bias lengthwise cuts so the narrow nose cannot stay in one piece.
        var span=new Vector3f(bounds.extent).mul(1,1,1.28f);
        int longest=span.maxComponent();
        if (depth==0 || span.get(longest)<=size+jitter(rng,.018)) {
            add(faces,burst,rotation,scatter,bounds);
            return;
        }
        var axis=new Vec3(longest==0 ? 1 : jitter(rng,.15),longest==1 ? 1 : jitter(rng,.15),
                longest==2 ? 1 : jitter(rng,.15));
        double offset=axis.dot(bounds.center)+jitter(rng,.09)*bounds.extent.get(longest);
        var low=new ArrayList<Face>();
        var high=new ArrayList<Face>();
        split(section,faces,axis,offset,low,high);
        shatter(section,low,burst,rotation,scatter,rng,size,depth-1);
        shatter(section,high,burst,rotation,scatter,rng,size,depth-1);
    }

    private static double jitter(RandomSource rng,double amount) {
        return (2*rng.nextDouble()-1)*amount;
    }

    // Keep one piece per three cuts. Sampling after the cuts preserves the
    // original fragment sizes instead of leaving large intact aircraft parts.
    static boolean keepFragment(int index) {
        return index%3==1;
    }

    private static final class Scatter {
        final RandomSource rng;
        int fragments;
        double heading;

        Scatter(long seed) {
            rng=RandomSource.create(~seed);
            heading=rng.nextDouble()*Math.PI*2;
        }

        Vec3 toss(Vec3 offset) {
            // Stagger consecutive panels around the impact, like a fanned deck.
            heading+=2.39996323+jitter(rng,.39);
            double speed=.16+rng.nextDouble()*.46;
            return new Vec3(Math.cos(heading)*speed,.22+jitter(rng,.32),Math.sin(heading)*speed)
                    .add(offset.normalize().scale(.12+rng.nextDouble()*.23));
        }
    }

    private static void split(HornetSection section,List<Face> faces,Vec3 axis,double offset,List<Face> a,List<Face> b) {
        if (faces.isEmpty()) return;
        // Scale the teeth to the part. Small scraps get a few coarse ones, because there are many of them.
        double size=Bounds.of(faces).extent.length(), depth=Math.clamp(size*.09,.03,.16);
        section.fracture(faces,axis,offset,depth,depth*(size>1.8 ? 1.1 : 3.2),axis.hashCode()*31L+Double.hashCode(offset),a,b,145);
    }

    private static void add(List<Face> faces,HornetBurst burst,Quaternionf rotation,Scatter scatter) {
        if (faces.isEmpty()) return;
        add(faces,burst,rotation,scatter,Bounds.of(faces));
    }

    private static void add(List<Face> faces,HornetBurst burst,Quaternionf rotation,Scatter scatter,Bounds bounds) {
        // An explosion is sampled. Otherwise every piece stays.
        if (!keepFragment(scatter.fragments++) && burst.damage()==HornetBurst.Damage.BLAST) return;
        var piece=new Piece(faces,burst,rotation,scatter,bounds);
        if (burst.wreck()) piece.velocity=piece.velocity.scale(.4).add(0,.05,0);
        enqueue(piece);
    }

    private static void enqueue(Piece piece) {
        if (pieces.size()>=LIMIT) {
            var oldest=pieces.stream().filter(p->p.settledAt!=0).findFirst().orElse(pieces.getFirst());
            pieces.remove(oldest);
        }
        pieces.addLast(piece);
    }

    // The spent pod leaves whole. Use the same ground contacts and cleanup as debris.
    static void releaseBooster(Hornet wing) {
        var models = Minecraft.getInstance().getModelManager();
        var faces = HornetSkin.original(models.getModel(HornetModels.model(wing.variant(), "booster")));
        if (faces.isEmpty()) return;
        enqueue(new Piece(faces, wing));
    }

    private static final class Piece {
        final List<Face> faces, displayFaces;
        final Vec3 pivot;
        final Quaternionf rotation;
        final Vector3f thinAxis;
        final float diameter;
        final boolean panel;
        boolean hitGround,passed;
        int source=-1,fire;
        Quaternionf groundRotation;
        float spin,tilt,yaw;
        final float flutter;
        Vec3 previous,pos,velocity;
        int age, airborne;
        int expires=Integer.MAX_VALUE;
        double ground;
        int settledAt;

        Piece(List<Face> faces, Hornet wing) {
            this.faces = displayFaces = faces;
            var bounds = Bounds.of(faces);
            diameter = bounds.extent.length();
            pivot = bounds.center();
            var pose = wing.modelPose(0);
            rotation = new Quaternionf(pose.rotation());
            thinAxis = new Vector3f().setComponent(bounds.extent().minComponent(), 1);
            panel = false;
            pos = previous = wing.getPosition(0).add(0,wing.variant().pivot(),0).add(pose.offset())
                    .add(new Vec3(rotation.transform(pivot.toVector3f())));
            velocity = wing.position().subtract(wing.getPosition(0)).scale(.88).add(0,-.12,0);
            spin = -.065f;
            tilt = .055f;
            yaw = .018f;
            flutter = 0;
            expires = 20 * 14;
        }

        Piece(List<Face> faces,HornetBurst burst,Quaternionf rotation,Scatter scatter,Bounds bounds) {
            this.faces=faces;
            displayFaces=Scorch.apply(faces, bounds.extent, burst.id(), burst.wreck());
            this.rotation=rotation;
            source=burst.id();
            pivot=bounds.center;
            var extent=bounds.extent;
            diameter=extent.length();
            panel=extent.x>.23 && extent.y<.12;
            thinAxis=new Vector3f().setComponent(extent.minComponent(),1);
            Vec3 offset=new Vec3(rotation.transform(pivot.toVector3f()));
            pos=previous=burst.center().add(offset);
            var random=scatter.rng;
            double carry = .32+.21*random.nextDouble();
            if (burst.variant().geran()) carry /= Math.max(1, burst.velocity().length());
            velocity=burst.velocity().scale(carry).add(scatter.toss(offset));
            spin=(random.nextFloat()-.5f)*.72f;
            tilt=(random.nextFloat()-.5f)*.49f;
            yaw=(random.nextFloat()-.5f)*.66f;
            flutter=extent.y<.10f ? .20f+random.nextFloat()*.21f : 0;
        }

        Quaternionf orientation(float t) {
            if (settledAt!=0 && t>=settledAt+5) return groundRotation;
            float spinTime=settledAt==0 ? t : Math.min(t,settledAt);
            var q=new Quaternionf(rotation).rotateY(yaw*spinTime).rotateX(spin*spinTime)
                    .rotateZ(tilt*spinTime+flutter*Mth.sin(spinTime*.38f));
            if (settledAt!=0) q.slerp(groundRotation,Mth.clamp((t-settledAt)/5,0,1));
            return q;
        }

        private Vec3 land(Vec3 contact) {
            // Rest on the broad side, with the lowest vertex just above the block.
            var q=orientation(age);
            var normal=q.transform(new Vector3f(thinAxis));
            var up=new Vector3f(0,1,0);
            if (normal.y<0) normal.negate();
            groundRotation=new Quaternionf().rotationTo(normal,up).mul(q);
            Vec3 localUp=new Vec3(groundRotation.transformInverse(up));
            double bottom=Double.POSITIVE_INFINITY;
            for (var face:faces) for (var v:face.points()) bottom=Math.min(bottom,v.pos().dot(localUp));
            ground=contact.y;
            settledAt=age;
            if (expires==Integer.MAX_VALUE) expires=age+GROUND_LIFE;
            velocity=Vec3.ZERO;
            return contact.add(0,pivot.dot(localUp)-bottom+.003,0);
        }

        // Trigger just before closest approach, after clipping the path against blocks.
        // A burst can contain hundreds of tiny pieces. Only the loudest pass wins.
        private void passSound(Vec3 eye,Vec3 next) {
            if (passed || hitGround || age<3 || age>35) return;
            var step=next.subtract(pos);
            double speed2=step.lengthSqr();
            if (speed2<.17) return;
            double t=eye.subtract(pos).dot(step)/speed2;
            if (t<0 || t>2) return;
            double distance=eye.distanceTo(pos.add(step.scale(t)));
            if (distance>5.5) return;
            passed=true;
            if (passCooldown>0) return;
            float speed=(float)Math.sqrt(speed2);
            float gain=(panel?.58f:.43f)*Math.min(1,speed)*(float)(1-distance/6);
            if (gain>.06f && (pass==null || gain>pass.score))
                pass=new Impact(KvnMod.HORNET_PASS,pos,gain,Mth.clamp((panel?.78f:1.08f)+speed*.13f+spin*.16f,.8f,1.42f),gain);
        }

        // Only the strongest audible first contact in a short interval gets a voice.
        private void impactSound(Minecraft mc,Vec3 contact) {
            if (hitGround) return;
            hitGround=true;
            if (impactCooldown>0 || velocity.y>-.16) return;
            var sound=panel ? KvnMod.HORNET_PANEL : KvnMod.HORNET_CHIP;
            var point=contact.add(0,.035,0);
            double range=DroneAudio.ear(mc).distanceTo(point);
            if (range>=sound.radius()) return;
            float gain=(panel?.60f:.43f)*Math.min(1,(float)-velocity.y*1.8f);
            double score=gain*(1-range/sound.radius());
            if (impact==null || score>impact.score)
                impact=new Impact(sound,point,gain,1+spin*.31f,score);
        }

        boolean tick(Minecraft mc,Vec3 eye) {
            if (++age>=expires) return true;
            previous=pos;
            if (settledAt!=0) {
                if ((age-settledAt)%20!=0 || !mc.level.hasChunkAt(BlockPos.containing(pos))) return false;
                var foot=new Vec3(pos.x,ground,pos.z);
                var support=mc.level.clip(new ClipContext(foot.add(0,.025,0),foot.add(0,-.025,0),
                        ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
                if (support.getType()==HitResult.Type.BLOCK) return false;
                settledAt=0;
            }
            if (++airborne>AIR_LIMIT) return true;
            velocity=velocity.scale(.974).add(0,-.043,0);
            if (flutter>0 && velocity.y<-.11)
                velocity=velocity.multiply(.982,.96,.982).add(flutter*.036*Mth.sin(age*.33f),0,flutter*.029*Mth.cos(age*.27f));
            var next=pos.add(velocity);
            if (mc.level.hasChunkAt(BlockPos.containing(next))) {
                var hit=mc.level.clip(new ClipContext(pos,next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
                if (hit.getType()==HitResult.Type.BLOCK) {
                    Vec3 normal=Vec3.atLowerCornerOf(hit.getDirection().getNormal());
                    if (normal.y>0) impactSound(mc,hit.getLocation());
                    next=hit.getLocation().add(normal.scale(.075));
                    velocity=velocity.subtract(normal.scale(1.55*velocity.dot(normal))).scale(.52);
                    if (normal.y>0 && velocity.lengthSqr()<.012) next=land(hit.getLocation());
                }
            }
            passSound(eye,next);
            pos=next;
            if (fire>0) {
                fire--;
                AirframeFire.burn(previous,pos,velocity,Math.min(.8f,.24f+.17f*diameter),Math.min(1,fire/24f),age);
            }
            return false;
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.isPaused() || mc.level==null || mc.player==null) return;
        if (impactCooldown>0) impactCooldown--;
        if (passCooldown>0) passCooldown--;
        Vec3 eye=DroneAudio.ear(mc);
        pieces.removeIf(p->p.tick(mc,eye));
        if (pass!=null) {
            DroneAudio.playAt(mc,pass.sound,pass.point,SoundSource.BLOCKS,pass.gain,pass.pitch);
            pass=null;
            passCooldown=6;
        }
        if (impact!=null) {
            DroneAudio.playAt(mc,impact.sound,impact.point,SoundSource.BLOCKS,impact.gain,impact.pitch);
            impact=null;
            impactCooldown=3;
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || pieces.isEmpty()) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        var pose=event.getPoseStack();
        var buffers=mc.renderBuffers().bufferSource();
        var out=buffers.getBuffer(HornetSkin.TYPE);
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (var piece:pieces) {
            if (piece.settledAt!=0 && piece.pos.distanceToSqr(event.getCamera().getPosition())>96*96) continue;
            Vec3 world=piece.previous.lerp(piece.pos,partial);
            float d = piece.diameter;
            if (!event.getFrustum().isVisible(AABB.ofSize(world,d,d,d))) continue;
            Vec3 at=world.subtract(event.getCamera().getPosition());
            pose.pushPose();
            pose.translate(at.x,at.y,at.z);
            float time=piece.age-1+partial;
            pose.mulPose(piece.orientation(time));
            float scale=Mth.clamp((piece.expires-time)/14,0,1);
            pose.scale(scale,scale,scale);
            pose.translate(-piece.pivot.x,-piece.pivot.y,-piece.pivot.z);
            HornetSkin.draw(piece.displayFaces,pose,out,LevelRenderer.getLightColor(mc.level,BlockPos.containing(world)));
            pose.popPose();
        }
        buffers.endBatch(HornetSkin.TYPE);
    }
}
