package dev.kvn.client;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.minecraft.util.RandomSource;
import net.minecraft.client.ParticleStatus;
import net.minecraft.world.phys.Vec3;
import dev.kvn.SkyBurst.Kind;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

/** JNI checks use the shipped library and mesh without starting a game or an OpenGL context. */
public final class NativeClientTest {
    public static void main(String[] args) throws IOException {
        camera();
        tracks();
        meshAndSling();
        fiber();
        controlsAndRadar();
        soundAndTerrain();
        blastSmoke();
        dustAndPowder();
        fires();
    }

    private static void fires() throws IOException {
        assert FireDetail.fade(0, 0) == 0;
        for (int range : new int[]{8, 24, 32, 64, 144}) {
            assert FireDetail.fade(0, range) == 1;
            float last = 1;
            for (int d = 0; d <= range + 1; d++) {
                float fade = FireDetail.fade(d*d, range);
                assert fade >= 0 && fade <= last;
                assert (fade > 0) == (d < range);
                last = fade;
            }
        }
        assert FireDetail.tongues(7, 0) == 4;
        assert FireDetail.tongues(7, 32*32) == 2;
        assert FireDetail.tongues(7, 80*80) == 1;
        assert FireDetail.tongues(1, 0) == 1;
        assert FireDetail.budget(ParticleStatus.ALL, 240) == 240;
        assert FireDetail.budget(ParticleStatus.DECREASED, 240) == 120;
        assert FireDetail.budget(ParticleStatus.MINIMAL, 240) == 60;

        for (String tile : new String[]{"log_%da", "log_%db", "log_top_%d", "planks_%da", "planks_%db"}) {
            int previous = Integer.MAX_VALUE;
            for (int stage = 0; stage < 3; stage++) {
                String path = "/assets/firesystem/textures/block/charred_" + tile.formatted(stage) + ".png";
                try (var stream = NativeClientTest.class.getResourceAsStream(path)) {
                    assert stream != null : path;
                    var png = javax.imageio.ImageIO.read(stream);
                    assert png.getWidth() == 16 && png.getHeight() == 16 : path;
                    int amount = 0;
                    int ash = 0, charred = 0;
                    for (int i = 0; i < 256; i++) {
                        int rgb = png.getRGB(i & 15, i >> 4);
                        assert rgb >>> 24 == 255;
                        amount += (rgb >>> 8) & 255;
                        if ((rgb & 255) >= 100) ash++;
                        if ((rgb >>> 16 & 255) < 30) charred++;
                    }
                    if (stage == 2) {
                        assert ash > 0 && ash < 40 : path;
                        if (tile.equals("log_%da") || tile.equals("planks_%db")) assert charred >= 4 : path;
                    }
                    assert amount < previous && amount > 32 * 256 : path;
                    previous = amount;
                }
            }
        }
    }

    private static void dustAndPowder() {
        assert SkyDust.DURATION==20*10;
        assert SkyDust.tint(Kind.STONE)>SkyDust.tint(Kind.SOIL);
        assert SkyDust.tint(Kind.SOIL)>SkyDust.tint(Kind.WOOD);
        assert SkyDust.tint(Kind.WOOD)>SkyDust.tint(Kind.METAL);
        assert SkyDust.tint(Kind.AIRBURST)==0 && SkyDust.tint(Kind.SOFT)==0;
        var normal=new Vec3(0,1,0);
        assert SkyDust.sameSurface(new Vec3(1.2,0,0),normal,normal);
        assert !SkyDust.sameSurface(new Vec3(0,1,0),normal,normal);
        assert !SkyDust.sameSurface(Vec3.ZERO,normal,normal.reverse());
        assert SkyDust.detail(1024,ParticleStatus.ALL)==2;
        assert SkyDust.detail(1,ParticleStatus.MINIMAL)==2;
        assert SkyDust.detail(1,ParticleStatus.ALL)==6;
        float previous=1;
        for (int remaining=SkyDust.DURATION;remaining>=0;remaining--) {
            float alpha=SkyDust.density(remaining);
            assert alpha<=previous;
            if (remaining>=10) assert alpha>0.1f;
            previous=alpha;
        }
        assert previous==0;
        assert SkyParticles.residualSmoke(2)==0;
        assert SkyParticles.residualSmoke(5)>SkyParticles.residualSmoke(48);
        assert SkyParticles.residualSmoke(48)>0 && SkyParticles.residualSmoke(80)==0;
        assert SkyParticles.powderFade(80/94f)*0.31f>0.1f;
        assert SkyParticles.powderFade(1)==0;
    }

    private static void blastSmoke() {
        var rng=RandomSource.create(35L);
        var look=new Vector3f(0,0,1);
        var right=new Vector3f(1,0,0);
        var up=new Vector3f(0,1,0);
        for (int sample=0;sample<48;sample++) {
            var fire=new SkyBlast.Cell(Vec3.ZERO,0.63f,true,rng);
            fire.advance(8,1,look,right,up,0);
            assert fire.opacity==0 : "The flash must stay short";
            var smoke=new SkyBlast.Cell(Vec3.ZERO,0.78f,false,rng);
            assert smoke.life>=84 && smoke.life<=100;
            float previous=1;
            for (int tick=8;tick<=100;tick++) {
                smoke.advance(tick,1,look,right,up,0);
                assert smoke.opacity<=previous : "Smoke became opaque again";
                if (tick==60) assert smoke.opacity>0.2f && smoke.y>1 && Math.abs(smoke.depth)<smoke.r;
                previous=smoke.opacity;
            }
            assert smoke.opacity==0;
        }
    }

    private static void fiber() {
        double[] points = new double[6 * NativeClient.FIBER_NODES];
        double[] floors = new double[NativeClient.FIBER_NODES];
        points[1] = points[7] = points[10] = points[13] = 2;
        points[6] = points[9] = 0.45;
        points[12] = 0.9;
        NativeClient.fiber(points, floors, 3, 0.5);
        assert points[1] == 2 && points[13] == 2 && points[7] < 2;
        assert points[10] == 2 && points[12] == 0.9;
        try {
            NativeClient.fiber(points, new double[1], 3, 0.5);
            throw new AssertionError("short floor array accepted");
        } catch (IllegalArgumentException expected) { }
    }

    private static void soundAndTerrain() {
        float[] engine = new float[13];
        int mode = NativeClient.engine(engine, false, true, false, 0, 0, 0);
        assert mode == 0;
        mode = NativeClient.engine(engine, true, true, false, 1, 0.4, -0.4);
        assert mode == 2;
        for (int i = 0; i < 50; i++) NativeClient.engine(engine, true, true, false, 1, 0.4, -0.4);
        assert engine[7] > 0 && engine[9] > 0 && engine[11] > 0;
        float[] cue = new float[4];
        NativeClient.cue(17.15, false, false, cue);
        assert Arrays.equals(cue, new float[]{1, 0, 0.86f, 0.66f});
        for (boolean shot : new boolean[]{true, false}) {
            NativeClient.cue(600, shot, false, cue);
            assert cue[0] == 35 && cue[1] == 1 && cue[2] > 0.7f && cue[3] == 0;
            NativeClient.cue(shot ? 768 : 1152, shot, false, cue);
            assert Arrays.equals(cue, new float[4]);
        }
        NativeClient.cue(1024, false, true, cue);
        assert cue[0] == 60 && cue[1] == 1 && cue[2] > 0 && cue[3] == 0;
        int size = NativeClient.MAP_WIDTH;
        int[] row = new int[3 * size];
        row[size] = 35;
        row[2 * size + 1] = -1;
        NativeClient.shade(row, 0, 0, 0.5, 192);
        assert row[0] == 35 && row[2 * size] == 0xff0d0c0a && row[2 * size + 1] == 0xff211912;
    }

    private static void camera() {
        float[] lens = new float[4];
        float rad = (float) Math.PI / 180;
        for (int yaw = -180; yaw <= 180; yaw += 30) {
            for (int pitch = -180; pitch <= 180; pitch += 15) {
                for (int roll = -180; roll <= 180; roll += 30) {
                    var craft = new Quaternionf().rotationYXZ(yaw * rad, pitch * rad, roll * rad);
                    NativeClient.lens(craft.x, craft.y, craft.z, craft.w, 1, lens);
                    // Camera.setRotation in 1.21 looks along -Z. Drone models face +Z.
                    var actual = new Quaternionf().rotationYXZ((float) Math.PI - lens[0] * rad,
                            -lens[1] * rad, -lens[2] * rad);
                    var expected = craft.rotateY((float) Math.PI);
                    assert Math.abs(actual.dot(expected)) > 0.99999f : Arrays.toString(lens);
                    assert Math.abs(lens[3] - 70 * rad) < 1e-5f;
                }
            }
        }
    }

    private static void tracks() throws IOException {
        try (var stream = NativeClientTest.class.getResourceAsStream("/assets/kvn/models/skyranger_35.mesh.gz");
             var input = new DataInputStream(new GZIPInputStream(stream))) {
            var path = new float[input.readInt() * 2];
            for (int i = 0; i < path.length; i++) path[i] = input.readFloat();
            var frame = new float[3 + NativeClient.SHOES * 3];
            NativeClient.belt(path, 0, 0, 0, 0, frame);
            assert frame[3] == path[0] && frame[4] == path[1];
            NativeClient.belt(path, 0, 0x050403020100ffL, 0.7f, -84000.75, frame);
            for (float value : frame) assert Float.isFinite(value);
        }
    }

    private static void meshAndSling() {
        float[] quad = new float[20];
        quad[5] = quad[11] = 1;
        assert Arrays.equals(NativeClient.normals(quad), new float[]{0, 0, 1});
        assert NativeClient.normals(new float[0]).length == 0;
        float[] rest = new float[42], points = new float[84];
        for (int i = 0; i < rest.length; i += 3) {
            rest[i] = i / 90f;
            rest[i + 1] = -0.1f;
        }
        System.arraycopy(rest, 0, points, 0, rest.length);
        System.arraycopy(rest, 0, points, rest.length, rest.length);
        NativeClient.sling(points, rest, 0, -0.01f, 0, 0, 0, 0, 1);
        assert points[1] == rest[1] && points[40] == rest[40];
        assert points[4] < rest[4];
    }

    private static void controlsAndRadar() {
        float[] look = new float[4];
        NativeClient.routeLook(look, -16, 8, 4, false);
        NativeClient.routeLook(look, 29, -70, 4, true);
        assert Arrays.equals(look, new float[]{-2, -4, 0.5f, -0.95f});
        double[] contacts = {0, 0, 1, 0, 0, 0, 0, 2, 1, 3, 0, -4, 0, 1, 0, 1, 3, 0};
        int visible = NativeClient.radar(contacts, 0, 0, 0, 1, 5, true);
        assert visible == 1;
        assert contacts[1] == 37 && contacts[2] == 5 && contacts[4] == 20 && contacts[8] == 1;
    }
}
