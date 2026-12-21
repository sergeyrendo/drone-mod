package dev.kvn;

import net.minecraft.world.phys.Vec3;

/** Exercise the packaged JNI symbols and array contracts from the JVM. */
public final class FlightPhysicsTest {
    public static void main(String[] args) {
        double[] input = {0, 0, 0, 0, 0, 0, 1, 50, 0, 50, 0, 0, 0, 0, 0, 0, 0, 1.5};
        double[] step = new double[16];
        FlightPhysics.fpv(input, step);
        assert FlightPhysics.velocity(step).lengthSqr() == 0;
        assert step[6] == 1 && step[7] == 50;
        input[12] = 90;
        FlightPhysics.fpv(input, step);
        assert step[2] > 0 && step[1] < 0 && step[10] < 90;
        double kvn = step[2];
        input[17] = 1.17;
        FlightPhysics.fpv(input, step);
        double loaded = step[2];
        input[17] = Swift.EMPTY_MASS;
        FlightPhysics.fpv(input, step);
        assert step[2] > loaded && loaded > kvn;
        input[12] = 0;
        FlightPhysics.fpv(input, step);
        assert FlightPhysics.velocity(step).lengthSqr() == 0;
        assert FlightPhysics.fall(Vec3.ZERO, false, 1.5).y < 0;

        double[] mavic = new double[8];
        FlightPhysics.mavic(new double[]{1, 2, 3, 0, 0, 0, 1, 0, 1, 1, 0, 0, 120, 0, 0, 0, 0}, mavic);
        assert FlightPhysics.velocity(mavic).lengthSqr() == 0;
        assert mavic[5] == 45 && mavic[6] == 22.5;
        double[] hornet = new double[7];
        FlightPhysics.hornet(new double[]{0, 0, 65, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, hornet);
        assert Math.abs(hornet[0] - 1.05 * 0.17) < 1E-10;

        double[] impact = new double[6];
        FlightPhysics.catchNet(new double[]{0,0,0, 0,0,5, 1,0,0}, impact);
        assert Math.abs(FlightPhysics.spin(impact).length() - 0.32) < 1E-10;
        FlightPhysics.damaged(new double[]{0,0,0, 0,0,0,1, 0,0, 1,1,1, 1,0}, mavic);
        assert Math.abs(FlightPhysics.rotation(mavic).lengthSquared() - 1) < 1E-6;
        assert mavic[1] < 0 && mavic[7] > 0;

        var rotor = new float[2];
        FlightPhysics.motor(rotor, 0, 100, true);
        assert rotor[0] > 0 && rotor[1] == 18;
        FlightPhysics.interpolateRotor(rotor, 0.1f);
        assert Float.isFinite(rotor[0]) && Float.isFinite(rotor[1]);
        var offsets = new int[578];
        FlightPhysics.viewRings(offsets);
        assert offsets[576] == 8 && offsets[577] == 8;
        var columns = new int[10];
        assert FlightPhysics.route(columns, -0.5, 0, -1, 0, 56) == 5 && columns[0] == -4;

        double[] body = new double[4];
        FlightPhysics.body(new double[]{0, 0, 90}, body);
        double root = Math.sqrt(0.5);
        assert Math.abs(body[1] + root) < 1E-6 && Math.abs(body[3] - root) < 1E-6;
        assert Math.abs(FlightPhysics.pan(0, (float) -root, 0, (float) root) + Math.PI / 2) < 1E-6;
        double[] lens = new double[3];
        FlightPhysics.lens(new double[]{0,0,0,1, 0,0,0,1, 0.1,0.2,0.3,0.4,0.5,0.6}, lens);
        assert Math.abs(lens[1] - 0.9) < 1E-6 && Math.abs(lens[2] - 0.9) < 1E-6;

        try {
            FlightPhysics.fpv(input, new double[15]);
            throw new AssertionError("Invalid native output length accepted");
        } catch (IllegalArgumentException expected) {
            // JNI rejects incompatible layouts before writing through the JVM.
        }
    }
}
