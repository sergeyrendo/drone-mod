package dev.kvn.client;

import dev.kvn.KvnMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import ru.player.firesystem.client.BlockFireClient;
import ru.player.firesystem.fire.FireMaterials;

/** Mix the listener's fire bed and material layers from the positions AFS already visits. */
public final class FireAudio {
    private static final Layer BASE=new Layer(), WOOD=new Layer(), LEAVES=new Layer();
    private static final RandomSource RNG=RandomSource.create();
    private static Vec3 listener;
    private static int tick, nextPop;
    private static boolean sampling;
    private static int checked;

    private FireAudio() {}

    public static void begin(Minecraft mc) {
        sampling=false;
        if (mc.level==null || mc.isPaused()) return;
        tick++;
        if (tick%4!=0) return;
        BASE.reset(); WOOD.reset(); LEAVES.reset();
        listener=mc.gameRenderer.getMainCamera().getPosition();
        checked=0;
        sampling=mc.options.getSoundSourceVolume(SoundSource.MASTER)>0
                && mc.options.getSoundSourceVolume(SoundSource.BLOCKS)>0;
        if (!sampling) clear();
    }

    public static void visit(BlockPos pos) {
        if (!sampling) return;
        double d=pos.distToCenterSqr(listener);
        if (d>=40*40) return;
        float heat=BlockFireClient.intensity(pos.asLong());
        if (heat<0.05f) return;
        BASE.add(pos,d,heat,40);
        if (d>30*30 || (checked++>=96 && d>12*12)) return;
        var level=Minecraft.getInstance().level;
        if (level==null || !level.hasChunkAt(pos)) return;
        var state=level.getBlockState(pos);
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.FLOWERS) || state.is(BlockTags.SAPLINGS)
                || (!state.isAir() && state.canBeReplaced())) LEAVES.add(pos,d,heat,20);
        else if (state.is(BlockTags.LOGS) || state.is(BlockTags.PLANKS) || state.is(BlockTags.WOODEN_STAIRS)
                || state.is(BlockTags.WOODEN_SLABS) || state.is(BlockTags.WOODEN_FENCES)
                || state.is(BlockTags.WOODEN_DOORS) || state.is(BlockTags.WOODEN_TRAPDOORS)
                || state.getSoundType()==net.minecraft.world.level.block.SoundType.WOOD || FireMaterials.charred(state))
            WOOD.add(pos,d,heat,30);
    }

    public static void end() {
        if (!sampling) return;
        sampling=false;
        BASE.mix(KvnMod.FIRE_BURN.get(),0.52f,0.89f);
        WOOD.mix(KvnMod.FIRE_LOGS.get(),0.84f,1);
        LEAVES.mix(KvnMod.FIRE_SIZZLE.get(),0.34f,1.04f);
        if (WOOD.best!=null && WOOD.sum>0.25 && tick>=nextPop) {
            var p=WOOD.best;
            float gain=Math.min(0.82f,0.34f+0.12f*(float)Math.sqrt(WOOD.sum));
            Minecraft.getInstance().getSoundManager().play(new SimpleSoundInstance(KvnMod.FIRE_SPLIT.get(),
                    SoundSource.BLOCKS,gain,0.84f+RNG.nextFloat()*0.32f,SoundInstance.createUnseededRandom(),p));
            nextPop=tick+(WOOD.sum>3 ? 13 : 30)+RNG.nextInt(45);
        }
    }

    public static void clear() {
        BASE.stop(); WOOD.stop(); LEAVES.stop();
        nextPop=tick+14;
        sampling=false;
    }

    private static final class Layer {
        double sum, score;
        BlockPos best;
        Loop loop;
        void reset() { sum=score=0; best=null; }
        void add(BlockPos pos,double distance,float heat,int range) {
            if (distance>=range*range) return;
            double weight=heat*FireDetail.fade(distance,range)/(1+distance/80);
            sum+=weight;
            if (score<weight) { best=pos; score=weight; }
        }
        void mix(SoundEvent sound,float volume,float pitch) {
            if (best==null || sum<0.002) {
                if (loop!=null) loop.target=0;
                return;
            }
            float gain=volume*FireDetail.soundGain(sum);
            var manager=Minecraft.getInstance().getSoundManager();
            if (loop==null || loop.isStopped() || (tick%20==0 && !manager.isActive(loop))) {
                loop=new Loop(sound,best,pitch);
                loop.target=gain;
                manager.play(loop);
            } else {
                loop.anchor=best;
                loop.target=gain;
            }
        }
        void stop() {
            if (loop!=null) Minecraft.getInstance().getSoundManager().stop(loop);
            loop=null;
            reset();
        }
    }

    private static final class Loop extends AbstractTickableSoundInstance {
        BlockPos anchor;
        float target;
        Loop(SoundEvent event,BlockPos pos,float rate) {
            super(event,SoundSource.BLOCKS,SoundInstance.createUnseededRandom());
            anchor=pos; looping=true; volume=0.006f; pitch=rate;
            x=pos.getX()+0.5; y=pos.getY()+0.5; z=pos.getZ()+0.5;
        }
        @Override public void tick() {
            x=Mth.lerp(0.23,x,anchor.getX()+0.5);
            y=Mth.lerp(0.23,y,anchor.getY()+0.5);
            z=Mth.lerp(0.23,z,anchor.getZ()+0.5);
            volume=Mth.lerp(target>volume ? 0.17f : 0.12f,volume,target);
            if (target==0 && volume<0.003f) stop();
        }
    }
}
