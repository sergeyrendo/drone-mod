package dev.kvn;

import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public final class FlightNoiseTests {
    @GameTest(template="flight")
    public static void soundOnlyPackets(GameTestHelper test) {
        var data=new FriendlyByteBuf(Unpooled.buffer());
        var pos=new Vec3(-1337.125,120.25,3465.75);
        try {
            var hit=new SkyBurst(1,SkyBurst.Kind.SOIL,pos,new Vec3(0,1,0));
            var swift=new java.util.HashSet<FlightNoise.Blast>();
            for (var item:KvnMod.SWIFT_PODS) {
                var pod=(Swift.Pod)item.get();
                var burst=new GrenadeBurst(pos,pod.kind,java.util.List.of(),hit,GrenadeBurst.Origin.FPV);
                swift.add(FlightNoise.Blast.of(burst));
            }
            test.assertTrue(swift.size()==4 && KvnMod.SWIFT_PODS.size()==8,"Swift groups");
            var standard=new GrenadeBurst(pos,Grenade.Kind.OFSP_25,java.util.List.of(),hit,GrenadeBurst.Origin.KVN);
            test.assertTrue(FlightNoise.Blast.of(standard)==FlightNoise.Blast.KVN,"KVN fallback");
            var drop=new GrenadeBurst(pos,Grenade.Kind.OFSP_25,java.util.List.of(pos));
            test.assertTrue(FlightNoise.Blast.of(drop)==FlightNoise.Blast.MAVIC_OFSP,"Mavic drop");
            test.assertTrue(java.util.Arrays.stream(WingVariant.values()).map(FlightNoise.Blast::wing)
                    .distinct().count()==3,"Wing variants");
            for (var kind:FlightNoise.Source.values()) {
                var sample=new FlightNoise.Engine(352,kind,pos,18225);
                sample.write(data);
                test.assertTrue(data.readableBytes()<=32,"Engine snapshot grew");
                test.assertTrue(sample.equals(FlightNoise.Engine.read(data)) && !data.isReadable(),"Engine packet "+kind);
                test.assertTrue(kind.radius()==switch (kind) {
                    case IGLA -> 768;
                    case GERAN_2 -> 5500;
                    case GERAN_4 -> 4400;
                    default -> 1536;
                },"Engine range "+kind);
                data.clear();
            }
            for (var kind:FlightNoise.Blast.values()) {
                var report=new FlightNoise.Report(pos,kind,.85f);
                report.write(data);
                test.assertTrue(report.equals(FlightNoise.Report.read(data)) && !data.isReadable(),"Blast packet "+kind);
                test.assertTrue(report.sound().radius()==switch (kind) {
                    case AIR,DROP,VOG,VOG17,MAVIC_OFSP -> 2048;
                    default -> 3072;
                },"Blast range "+kind);
                data.clear();
            }
        } finally {
            data.release();
        }
        test.succeed();
    }
}
