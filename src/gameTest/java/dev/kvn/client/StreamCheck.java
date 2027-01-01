package dev.kvn.client;

import dev.kvn.FlightControl;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;

/** Count the chunks the remote camera has received and meshed along its course. */
public final class StreamCheck {
    private static final java.util.ArrayList<Double> steps=new java.util.ArrayList<>(), frames=new java.util.ArrayList<>();
    private static final java.util.ArrayList<String> slow=new java.util.ArrayList<>();
    private static net.minecraft.world.phys.Vec3 last;
    private static long frameStart;
    private static int lastTick;

    // What the render thread was doing in frames longer than 50 ms.
    private static final java.util.concurrent.ConcurrentLinkedQueue<String> samples=new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final java.util.HashMap<String,Integer> busy=new java.util.HashMap<>();
    private static Thread sampler;
    private static final StringBuilder trace=new StringBuilder();
    private static long collected;

    private static long collecting() {
        return java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream()
                .filter(b->!b.getName().contains("Concurrent")).mapToLong(b->b.getCollectionTime()).sum();
    }

    private static void sampler(Thread render) {
        sampler=new Thread(()->{
            while (true) {
                try { Thread.sleep(3); } catch (InterruptedException e) { return; }
                var line=new StringBuilder();
                int kept=0;
                for (var f:render.getStackTrace()) {
                    var name=f.getClassName();
                    if (name.startsWith("java.") || name.startsWith("jdk.")) continue;
                    line.append(name.substring(name.lastIndexOf('.')+1)).append('.').append(f.getMethodName()).append(" < ");
                    if (++kept==6) break;
                }
                samples.add(line.toString());
            }
        },"stream-sampler");
        sampler.setDaemon(true);
        sampler.start();
    }

    /** Every frame at full speed: how even the aircraft's travel is, and which frames take long. */
    public static void frame(Minecraft mc,int tick) {
        long now=System.nanoTime();
        boolean live=tick>=450 && tick<650;
        if (live && frameStart!=0) {
            double ms=(now-frameStart)/1e6;
            frames.add(ms);
            long gc=collecting();
            if (ms>25) slow.add(tick+":"+Math.round(ms)+(gc>collected ? "(gc "+(gc-collected)+")" : ""));
            collected=gc;
            if (ms>50) for (var s:samples) busy.merge(s,1,Integer::sum);
        }
        if (live && sampler==null) { sampler(Thread.currentThread()); collected=collecting(); }
        samples.clear();
        frameStart=live ? now : 0;
        if (live) {
            var craft=FlightControl.find(mc.level,mc.player.getMainHandItem());
            if (craft==null || craft.tickCount==lastTick) return;
            if (last!=null && craft.tickCount==lastTick+1) steps.add(craft.position().distanceTo(last));
            if (last!=null) trace.append(String.format(java.util.Locale.ROOT," %d%s:%.1f",tick,
                    craft.tickCount==lastTick+1 ? "" : "x"+(craft.tickCount-lastTick),craft.position().distanceTo(last)));
            last=craft.position();
            lastTick=craft.tickCount;
        } else if (tick>=650 && !steps.isEmpty()) {
            double mean=steps.stream().mapToDouble(v->v).average().orElse(1);
            double spread=Math.sqrt(steps.stream().mapToDouble(v->(v-mean)*(v-mean)).average().orElse(0));
            steps.sort(null);
            frames.sort(null);
            System.out.printf(java.util.Locale.ROOT,"STREAM_MOTION ticks=%d step=%.2f spread=%.1f%% least=%.0f%% most=%.0f%% uneven=%d%n",
                    steps.size(),mean,100*spread/mean,100*steps.getFirst()/mean,100*steps.getLast()/mean,
                    steps.stream().filter(v->Math.abs(v-mean)>.15*mean).count());
            System.out.printf(java.util.Locale.ROOT,"STREAM_FRAMES %d median=%.1f p99=%.1f p99.9=%.1f max=%.1f ms, over 25 ms: %s%n",
                    frames.size(),frames.get(frames.size()/2),frames.get(frames.size()*99/100),
                    frames.get(frames.size()*999/1000),frames.getLast(),slow);
            System.out.println("STREAM_TRACE"+trace);
            busy.entrySet().stream().sorted((a,b)->b.getValue()-a.getValue()).limit(22)
                    .forEach(e->System.out.println("STREAM_BUSY "+e.getValue()+" "+e.getKey()));
            steps.clear();
            sampler.interrupt();
        }
    }

    public static void sample(Minecraft mc,int tick) {
        var craft=FlightControl.find(mc.level,mc.player.getMainHandItem());
        if (craft==null) {
            System.out.println("STREAM "+tick+" no aircraft");
            return;
        }
        int x=craft.getBlockX()>>4, z=craft.getBlockZ()>>4, ahead=0, meshed=0;
        while (ahead<40 && row(mc,x,z+ahead+1)) ahead++;
        while (meshed<40 && compiled(mc,x,z+meshed+1)) meshed++;
        boolean remote=(z<<4)-mc.player.getZ()>(mc.options.getEffectiveRenderDistance()+1)*16;
        System.out.println("STREAM "+tick+" remote="+remote+" ahead="+ahead+" meshed="+meshed+" fps="+mc.getFps());
    }

    private static boolean row(Minecraft mc,int x,int z) {
        for (int i=-3;i<=3;i++) if (!mc.level.getChunkSource().hasChunk(x+i,z)) return false;
        return true;
    }

    private static boolean compiled(Minecraft mc,int x,int z) {
        if (!mc.level.getChunkSource().hasChunk(x,z)) return false;
        int px=(x<<4)+8, pz=(z<<4)+8;
        return mc.levelRenderer.isSectionCompiled(new BlockPos(px,mc.level.getHeight(Heightmap.Types.WORLD_SURFACE,px,pz)-1,pz));
    }
}