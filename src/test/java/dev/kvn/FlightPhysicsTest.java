package dev.kvn;


/** Exercise the packaged JNI symbols and array contracts from the JVM. */
public final class FlightPhysicsTest {
    public static void main(String[] args) {
        double[] input = new double[48], step = new double[64], world = new double[0];
        input[1] = 200;
        input[14] = input[36] = 1;
        input[33] = input[34] = input[35] = 1;
        input[22] = -1;
        long handle = NativeFlight.create();
        assert handle > 0;
        assert NativeFlight.advance(handle, input, world, step);
        assert Math.abs(step[1] + .4905) < .001;
        input[3] = 1;
        input[15] = .65;
        for (int model = 0; model < 6; model++) {
            input[0] = model;
            long other = NativeFlight.create();
            assert NativeFlight.advance(other, input, world, step);
            assert step[12] > 0 && step[16] > 0 && step[27] < 1;
            assert Math.abs(NativeFlight.attitude(step).lengthSquared() - 1) < 1e-5;
            NativeFlight.release(other);
            assert !NativeFlight.advance(other, input, world, step);
        }
        input[0] = 0;
        input[16] = Double.NaN;
        assert !NativeFlight.advance(handle, input, world, step);
        input[16] = 0;
        double[] impact = new double[6];
        FlightPhysics.catchNet(new double[]{0,0,0, 0,0,5, 1,0,0, 0,0,-1, 0,0,0,1, 0,0,0}, impact);
        assert FlightPhysics.spin(impact).y < 0 && Math.abs(impact[2] - 5 * .12 / (1.65 + .12)) < 1E-10;
        var offsets = new int[578];
        FlightPhysics.viewRings(offsets);
        assert offsets[576] == 8 && offsets[577] == 8;
        var columns = new int[10];
        assert FlightPhysics.route(columns, -0.5, 0, -1, 0, 56) == 5 && columns[0] == -4;

        double[] lens = new double[3];
        FlightPhysics.lens(new double[]{0,0,0,1, 0,0,0,1, 0.1,0.2,0.3,0.4,0.5,0.6}, lens);
        assert Math.abs(lens[1] - 0.9) < 1E-6 && Math.abs(lens[2] - 0.9) < 1E-6;

        try {
            NativeFlight.advance(handle, input, world, new double[63]);
            throw new AssertionError("Invalid native output length accepted");
        } catch (IllegalArgumentException expected) {
            // JNI rejects incompatible layouts before writing through the JVM.
        }
        try {
            NativeFlight.advance(handle, null, world, step);
            throw new AssertionError("Null array accepted");
        } catch (NullPointerException expected) {
            // The JVM must report the argument error and remain usable.
        }
        NativeFlight.release(handle);
        NativeFlight.release(handle);
        for (int i = 0; i < 10000; i++) {
            long next = NativeFlight.create();
            assert next > handle;
            NativeFlight.release(next);
        }
        long id = NativeFlight.create();
        input[3] = 0;
        for (int i = 0; i < 10000; i++) NativeFlight.advance(id, input, world, step);
        long start = System.nanoTime();
        double core = 0;
        for (int i = 0; i < 50000; i++) {
            assert NativeFlight.advance(id, input, world, step);
            core += step[26];
        }
        double elapsed = (System.nanoTime() - start) / 50000000.;
        System.out.printf(java.util.Locale.ROOT, "Flight JNI us/tick total %.3f, inside solver %.3f, bridge %.3f%n",
                elapsed, core/50000, elapsed-core/50000);
        NativeFlight.release(id);
    }
}
