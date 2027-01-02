package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import dev.kvn.KvnMod;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** One allowance for all smoke on screen. Above it, old and distant puffs lose
 * some of their depth slices one after another. Fresh explosions keep theirs. */
@EventBusSubscriber(modid=KvnMod.ID,value=Dist.CLIENT)
public final class SmokeLoad {
    private static final int QUADS=6000;
    static final int FRESH=60;
    private static float level, peak;
    private SmokeLoad() {}

    static void clear() { level=peak=0; }
    static float level() { return level; }

    // Screens of overlapping smoke. Every one shades each pixel once more.
    private static float allowance(ParticleStatus quality) {
        return switch (quality) {
            case ALL -> 20;
            case DECREASED -> 13;
            case MINIMAL -> 8;
        };
    }

    public static ByteBufferBuilder.Result sort(MeshData mesh,ByteBufferBuilder memory,Camera camera) {
        var projection=RenderSystem.getProjectionMatrix();
        // Half of the squared diagonal is the area. The screen is 2/m00 by 2/m11 at unit depth.
        var indices=SmokeOrder.indices(mesh,memory,camera.getLookVector(),
                Math.abs(projection.m00()*projection.m11())/8);
        float quads=mesh.drawState().vertexCount()/4f;
        peak=Math.max(peak,Math.max(SmokeOrder.coverage()/allowance(Minecraft.getInstance().options.particles().get()),
                quads/QUADS));
        return indices;
    }

    // Rise quickly and recover slowly, only as far as the allowance needs.
    static float step(float level,float load) {
        if (load>1) return Math.min(1,level+Math.min(.08f,.1f*(load-1)+.01f));
        return load<.7f ? Math.max(0,level-.01f) : level;
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (Minecraft.getInstance().isPaused()) return;
        level=step(level,peak);
        peak=0;
    }

    /** 0 keeps every slice, 1 removes as many as a puff can spare. The phase staggers the puffs of a cloud. */
    static float thin(float age,double distanceSquared,float phase) {
        return thin(level,age,distanceSquared,phase);
    }

    static float thin(float level,float age,double distanceSquared,float phase) {
        if (level<=0 || age<=FRESH) return 0;
        float old=Math.min(1,(age-FRESH)/200), far=(float)Math.min(1,distanceSquared/(64*64));
        float order=1-.45f*old-.35f*far-.2f*Mth.frac(phase*.618f);
        float f=Mth.clamp((level*1.15f-order)/.15f,0,1);
        // Ease in with the age, or a whole cloud would change on its sixtieth tick.
        return f*f*(3-2*f)*Math.min(1,(age-FRESH)/20);
    }
}
