package dev.kvn.client;

import com.mojang.math.Axis;
import dev.kvn.SkyRanger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;

import java.util.ArrayDeque;

/** Local debris, one per confirmed launch. No item or entity traffic. */
final class SkyCases {
    private static final ArrayDeque<SkyCases> casings = new ArrayDeque<>();
    private static final int LIFE = 140;
    private static final net.minecraft.resources.ResourceLocation BRASS=
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(dev.kvn.KvnMod.ID,"textures/entity/pantsir_case.png");
    private final boolean pantsir;
    private Vec3 pos,prev,velocity;
    private float pitch,oldPitch,yaw,oldYaw,spin,twist;
    private int age;
    private boolean resting,clink;

    static void clear() { casings.clear(); }

    static void eject(SkyRanger sky,long id) {
        var eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        if (sky.distanceToSqr(eye)>48*48) return;
        if (casings.size()>=160) casings.removeFirst();
        casings.addLast(new SkyCases(sky,(int)id&3,RandomSource.create(id*0x9e3779b97f4a7c15L)));
    }

    private SkyCases(SkyRanger sky,int barrel,RandomSource random) {
        var orientation = sky.orientation(1).rotateY(sky.traverse(1)*Mth.DEG_TO_RAD);
        pantsir=sky instanceof dev.kvn.Pantsir;
        pos=prev=sky instanceof dev.kvn.Pantsir truck ? truck.casePortAt(barrel,1) : sky.casePort(1);
        float sign=pantsir && barrel<2 ? -1 : 1;
        clink=pantsir && (barrel&1)!=0;
        velocity = new Vec3(orientation.transform(new Vector3f(sign*(0.19f+0.12f*random.nextFloat()),
                0.13f+0.11f*random.nextFloat(),0.02f+0.09f*random.nextFloat())))
                .add(sky.getPosition(1).subtract(sky.getPosition(0)));
        pitch=oldPitch=(sky.elevation(1)-90)*Mth.DEG_TO_RAD;
        yaw=oldYaw=(180-sky.heading(1)+sky.traverse(1))*Mth.DEG_TO_RAD;
        spin = (random.nextBoolean() ? 1 : -1)*(0.34f+random.nextFloat()*0.45f);
        twist = 0.12f+random.nextFloat()*0.31f;
    }

    static void tick(Minecraft mc) {
        if (mc.level==null || mc.player==null) clear();
        else casings.removeIf(c -> c.advance(mc));
    }

    private boolean advance(Minecraft mc) {
        if (++age>LIFE) return true;
        prev=pos;
        oldPitch=pitch;
        oldYaw=yaw;
        if (resting) return false;
        if (!mc.level.hasChunkAt(BlockPos.containing(pos))) return true;
        pitch+=spin;
        yaw+=twist;
        velocity=velocity.scale(0.988).add(0,-0.036,0);
        var end=pos.add(velocity);
        var hit=mc.level.clip(new ClipContext(pos,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
        if (hit.getType()==HitResult.Type.MISS) {
            pos=end;
            return false;
        }
        var normal=Vec3.atLowerCornerOf(hit.getDirection().getNormal());
        pos=hit.getLocation().add(normal.scale(0.037));
        double speed=velocity.dot(normal);
        velocity=velocity.subtract(normal.scale(speed)).scale(0.61).add(normal.scale(-speed*0.34));
        spin*=-0.52f;
        twist*=0.63f;
        if (!clink && speed < -0.12) {
            if (pantsir) {
                var block=hit.getBlockPos();
                var material=mc.level.getBlockState(block).getSoundType(mc.level,block,null);
                boolean soft=material==SoundType.GRASS || material==SoundType.GRAVEL || material==SoundType.SAND
                        || material==SoundType.SNOW || material==SoundType.WOOL || material==SoundType.MUD;
                float force=Mth.clamp((float)-speed*2.5f,0.3f,1f);
                mc.level.playLocalSound(pos.x,pos.y,pos.z,dev.kvn.KvnMod.PANTSIR_CASE.get(),SoundSource.PLAYERS,
                        force*(soft ? 0.12f : 0.32f),(soft ? 0.75f : 0.92f)+0.13f*mc.level.random.nextFloat(),false);
            } else {
                mc.level.playLocalSound(pos.x,pos.y,pos.z,SoundEvents.CHAIN_HIT,SoundSource.PLAYERS,0.22f,
                        1.45f+Math.abs(spin),false);
            }
            clink=true;
        }
        if (hit.getDirection()==Direction.UP && Math.abs(speed)<0.13) {
            pitch = (Math.round(pitch/Mth.PI-0.5f)+0.5f)*Mth.PI;
            resting=true;
        }
        return false;
    }

    static void render(RenderLevelStageEvent event) {
        var mc=Minecraft.getInstance();
        if (casings.isEmpty() || mc.level==null) return;
        renderBatch(event,mc,false);
        renderBatch(event,mc,true);
    }

    private static void renderBatch(RenderLevelStageEvent event,Minecraft mc,boolean pantsir) {
        var pose=event.getPoseStack();
        var buffers=mc.renderBuffers().bufferSource();
        var type=RenderType.entityCutoutNoCull(pantsir ? BRASS : SkyRangerModel.CASE_TEXTURE);
        var out=buffers.getBuffer(type);
        float t=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var eye=event.getCamera().getPosition();
        for (var c:casings) {
            if (c.pantsir!=pantsir) continue;
            double distance=c.pos.distanceToSqr(eye);
            if (distance>48*48) continue;
            var world=c.prev.lerp(c.pos,t);
            if (!event.getFrustum().isVisible(AABB.ofSize(world,0.34,0.34,0.34))) continue;
            var p=world.subtract(eye);
            pose.pushPose();
            pose.translate(p.x,p.y,p.z);
            pose.mulPose(Axis.YP.rotation(Mth.lerp(t,c.oldYaw,c.yaw)));
            pose.mulPose(Axis.XP.rotation(Mth.lerp(t,c.oldPitch,c.pitch)));
            float scale=(pantsir ? 0.021f : 0.028f)*Math.min(1,(LIFE+1-c.age-t)/9);
            pose.scale(scale,scale,scale);
            int light=LevelRenderer.getLightColor(mc.level,BlockPos.containing(c.pos));
            if (pantsir) PantsirModel.ammo("case",pose,out,light);
            else SkyRangerModel.drawCase(pose,out,light,distance<16);
            pose.popPose();
        }
        buffers.endBatch(type);
    }
}
