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
            for (var kind:FlightNoise.Source.values()) {
                var sample=new FlightNoise.Engine(352,kind,pos,18225);
                sample.write(data);
                test.assertTrue(data.readableBytes()<=32,"Engine snapshot grew");
                test.assertTrue(sample.equals(FlightNoise.Engine.read(data)) && !data.isReadable(),"Engine packet "+kind);
                test.assertTrue(kind.radius()>=384 && kind.radius()<=1024,"Engine range "+kind);
                data.clear();
            }
            for (var kind:FlightNoise.Blast.values()) {
                var report=new FlightNoise.Report(pos,kind,.85f);
                report.write(data);
                test.assertTrue(report.equals(FlightNoise.Report.read(data)) && !data.isReadable(),"Blast packet "+kind);
                test.assertTrue(report.sound().radius()==switch (kind) {
                    case AIR,DROP -> 2048;
                    case KVN,SWIFT,WING -> 3072;
                },"Blast range "+kind);
                data.clear();
            }
        } finally {
            data.release();
        }
        test.succeed();
    }
}
