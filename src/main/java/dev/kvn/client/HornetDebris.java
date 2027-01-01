package dev.kvn.client;

import dev.kvn.Hornet;
import dev.kvn.HornetBurst;
import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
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

    public static void trail(Vec3 p, Vec3 motion) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || SkyEffectView.range(mc,p)>192) return;
        int stride=mc.options.particles().get()==ParticleStatus.ALL ? 2 : 4;
        if (mc.level.getGameTime()%stride!=0) return;
        PantsirSmoke.emit(p,motion.scale(.13).add(0,.06,0),.35f,26,0x45413e,.52f);
        mc.level.addParticle(ParticleTypes.FLAME,p.x,p.y,p.z,0,.04,0);
    }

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
        DroneAudio.detonation(mc,dev.kvn.FlightNoise.Blast.wing(burst.variant()).sound(),p,1,
                DroneAudio.contact(mc,p,.95));
        double distance=SkyEffectView.range(mc,p);
        int step=mc.options.particles().get()==ParticleStatus.MINIMAL || distance>92 ? 4 :
                mc.options.particles().get()==ParticleStatus.DECREASED || distance>40 ? 2 : 1;
        SkyParticles.aircraftBlast(p,burst.id(),SkyParticles.AIRFRAME_BLAST_SCALE,null);
        if (distance>128) return;
        // All viewers of a breakup use the same shuffle, without sending per-piece data.
        long seed=burst.id()*0x9e3779b97f4a7c15L ^ BlockPos.containing(p).asLong();
        var rng=RandomSource.create(seed);
        var scatter=new Scatter(seed);
        var models=mc.getModelManager();
        var plane=mc.level.getEntity(burst.id()) instanceof Hornet h ? h : null;
        // Shear the wing panels and fuselage into separate, textured pieces.
        // Every polygon that straddles a fracture is divided at that plane.
        var model=models.getModel(HornetModels.model(burst.variant(), "airframe"));
        var section=new HornetSection(model.getParticleIcon());
        var surface=HornetSkin.surface(model,plane,burst.cuts());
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
            int panels=step==1 ? 3+rng.nextInt(3) : step==2 ? 3 : 2;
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
        double size=step==1 ? .235 : step==2 ? .28 : .33;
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
        for (var face:faces) face.split(axis,offset,a,b);
        var thickness=Math.abs(axis.y)>.7 ? new Vec3(1,0,0) : new Vec3(0,1,0);
        section.seal(a,axis,offset,thickness,a,b,145);
    }

    private static void add(List<Face> faces,HornetBurst burst,Quaternionf rotation,Scatter scatter) {
        if (faces.isEmpty()) return;
        add(faces,burst,rotation,scatter,Bounds.of(faces));
    }

    private static void add(List<Face> faces,HornetBurst burst,Quaternionf rotation,Scatter scatter,Bounds bounds) {
        if (!keepFragment(scatter.fragments++)) return;
        if (pieces.size()>=LIMIT) {
            var oldest=pieces.stream().filter(p->p.settledAt!=0).findFirst().orElse(pieces.getFirst());
            pieces.remove(oldest);
        }
        pieces.addLast(new Piece(faces,burst,rotation,scatter,bounds));
    }

    // The spent pod leaves whole. Use the same ground contacts and cleanup as debris.
    static void releaseBooster(Hornet wing) {
        var models = Minecraft.getInstance().getModelManager();
        var faces = HornetSkin.original(models.getModel(HornetModels.model(wing.variant(), "booster")));
        if (faces.isEmpty()) return;
        if (pieces.size() >= LIMIT) pieces.removeFirst();
        pieces.addLast(new Piece(faces, wing));
    }

    private static final class Piece {
        final List<Face> faces;
        final Vec3 pivot;
        final Quaternionf rotation;
        final Vector3f thinAxis;
        final boolean panel;
        boolean hitGround,passed;
        Quaternionf groundRotation;
        final float spin,tilt,yaw,flutter;
        Vec3 previous,pos,velocity;
        int age, airborne;
        int expires=Integer.MAX_VALUE;
        double ground;
        int settledAt;

        Piece(List<Face> faces, Hornet wing) {
            this.faces = faces;
            var bounds = Bounds.of(faces);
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
            this.rotation=rotation;
            pivot=bounds.center;
            var extent=bounds.extent;
            panel=extent.x>.23 && extent.y<.12;
            thinAxis=new Vector3f().setComponent(extent.minComponent(),1);
            Vec3 offset=new Vec3(rotation.transform(pivot.toVector3f()));
            pos=previous=burst.center().add(offset);
            var random=scatter.rng;
            velocity=burst.velocity().scale(.32+.21*random.nextDouble()).add(scatter.toss(offset));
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
            if (piece.settledAt!=0 && piece.pos.distanceToSqr(event.getCamera().getPosition())>56*56) continue;
            Vec3 world=piece.previous.lerp(piece.pos,partial);
            if (!event.getFrustum().isVisible(AABB.ofSize(world,2,2,2))) continue;
            Vec3 at=world.subtract(event.getCamera().getPosition());
            pose.pushPose();
            pose.translate(at.x,at.y,at.z);
            float time=piece.age-1+partial;
            pose.mulPose(piece.orientation(time));
            float scale=Mth.clamp((piece.expires-time)/14,0,1);
            pose.scale(scale,scale,scale);
            pose.translate(-piece.pivot.x,-piece.pivot.y,-piece.pivot.z);
            HornetSkin.draw(piece.faces,pose,out,LevelRenderer.getLightColor(mc.level,BlockPos.containing(world)));
            pose.popPose();
        }
        buffers.endBatch(HornetSkin.TYPE);
    }
}
