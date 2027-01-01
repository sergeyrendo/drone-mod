package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kvn.FlightControl;
import dev.kvn.KvnMod;
import dev.kvn.VideoDevice;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Vector3f;

import java.util.WeakHashMap;

/** Both player views use the same hinge angle and rim contact point. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
final class Fieldbook {
    // Glass corners in the hinge frame, with a small depth offset above the offline texture.
    static final float HALF_WIDTH=6.92f/16, BOTTOM=1.438f/16, TOP=9.49f/16, GLASS_Z=.078f/16;
    private static final WeakHashMap<LivingEntity,Motion> held=new WeakHashMap<>();

    private static final class Motion {
        final int slot;
        int before, time, lastRaise, raise;
        boolean linked, closing;
        Motion(int slot) { this.slot=slot; }

        void advance(boolean powered) {
            if (linked && !powered) closing=true;
            if (powered) closing=false;
            linked=powered;
            before=time;
            lastRaise=raise;
            time=Mth.clamp(time+(closing ? -1 : 1),0,20);
            raise=Mth.clamp(raise+(powered && time>=14 ? 1 : -1),0,10);
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.level==null) {
            held.clear();
            return;
        }
        if (mc.isPaused()) return;
        for (var player:mc.level.players()) {
            var stack=player.getMainHandItem();
            if (!stack.is(KvnMod.LAPTOP.get())) {
                held.remove(player);
                continue;
            }
            // Stack data changes on connection and telemetry packets. Only an
            // actual equipment change should restart the hand animation.
            int slot=player.getInventory().selected;
            var motion=held.get(player);
            if (motion==null || motion.slot!=slot) {
                motion=new Motion(slot);
                held.put(player,motion);
            }
            motion.advance(FlightControl.powered(stack));
        }
    }

    static boolean raised(LivingEntity player) {
        var motion=held.get(player);
        return motion!=null && motion.linked && motion.lastRaise==10 && motion.raise==10;
    }

    private final float angle, lift, tilt, size, y, z, reach, open;
    private final boolean right;

    private Fieldbook(LivingEntity player,float partial,boolean firstPerson) {
        var motion=held.get(player);
        float time=motion==null ? 0 : Mth.lerp(partial,(float)motion.before,motion.time);
        lift=motion==null ? 0 : HornetModels.ease(Mth.lerp(partial,(float)motion.lastRaise,motion.raise)/10);
        right=player.getMainArm()==HumanoidArm.RIGHT;
        // Approach the closed lip, follow its arc, then release to the side of the deck.
        reach=HornetModels.ease(time/4)*(1-HornetModels.ease((time-15)/5));
        open=HornetModels.ease((time-4)/11);
        angle=Mth.lerp(open,90,VideoDevice.LID_OPEN);
        if (firstPerson) {
            var projection=RenderSystem.getProjectionMatrix();
            float distance=.66f;
            float fit=distance*Math.min(.94f/(HALF_WIDTH*projection.m00()),1.82f/((TOP-BOTTOM)*projection.m11()));
            size=Mth.lerp(lift,.71f,fit);
            tilt=Mth.lerp(lift,21,-VideoDevice.LID_OPEN);
            y=Mth.lerp(lift,-.225f,-(BOTTOM+TOP)*.5f*fit);
            z=Mth.lerp(lift,-1.14f,-distance-GLASS_Z*fit);
        } else {
            size=.76f;
            tilt=0;
            y=-(player.isCrouching() ? 5.2f : 2f)/16-.275f+.115f*lift;
            z=-.81f+.15f*lift+.15f*open*reach;
        }
    }

    private Vector3f palm(boolean active) {
        var p=new Vector3f(active ? .515f : -.515f,-.211f,.395f);
        if (active) {
            var rim=new Vector3f(.49f,10.77f/16,.029f).rotateX(angle*Mth.DEG_TO_RAD);
            p.lerp(rim,reach);
            // Withdraw outside the bezel instead of sweeping across the glass.
            p.x+=.115f*open*4*reach*(1-reach);
        }
        return p.rotateX(tilt*Mth.DEG_TO_RAD).mul(size).add(0,y,z);
    }

    static void arms(HumanoidModel<?> model,LivingEntity player,float partial) {
        var f=new Fieldbook(player,partial,false);
        float sign=f.right ? 1 : -1;
        Grip.reach(model,model.rightArm,f.palm(f.right),sign,1);
        Grip.reach(model,model.leftArm,f.palm(!f.right),sign,-1);
        model.head.xRot=Mth.lerp(f.open,model.head.xRot,.61f-f.lift*.29f);
        model.head.yRot*=1-f.open;
    }

    static void render(LivingEntity player,PoseStack pose,MultiBufferSource buffers,int light,float partial,boolean first) {
        var f=new Fieldbook(player,partial,first);
        pose.pushPose();
        if (!first) pose.mulPose(Axis.ZP.rotationDegrees(180));
        pose.translate(0,f.y,f.z);
        pose.scale(f.size,f.size,f.size);
        pose.mulPose(Axis.XP.rotationDegrees(f.tilt));
        HornetModels.laptop(player.getMainHandItem(),pose,buffers,light,f.angle);
        pose.popPose();
        if (first) {
            float sign=f.right ? 1 : -1;
            Grip.arm(pose,buffers,light,!f.right,f.palm(false).mul(sign,1,1));
            Grip.arm(pose,buffers,light,f.right,f.palm(true).mul(sign,1,1));
        }
    }
}
