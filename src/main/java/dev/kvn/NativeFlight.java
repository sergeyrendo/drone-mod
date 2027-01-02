package dev.kvn;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import java.lang.ref.Cleaner;
import java.lang.ref.Reference;

/** Reusable transfer buffers for a single aircraft on one logical side.
 * JNI uses SI units and xyzw quaternions. Only Minecraft uses blocks/tick. */
final class NativeFlight implements AutoCloseable {
    static { NativeLoader.load(); }
    private static final Cleaner CLEANER = Cleaner.create();
    private static final double[] EMPTY = {};
    private static final int HZ = switch (Integer.getInteger("kvn.flight.hz", 200)) {
        case 100,400,500,1000 -> Integer.getInteger("kvn.flight.hz");
        default -> 200;
    };
    private static final double WIND = wind();
    private static double wind() {
        try {
            double speed = Double.parseDouble(System.getProperty("kvn.flight.wind", "2.2"));
            if (Double.isFinite(speed)) return Mth.clamp(speed, 0, 25);
        } catch (NumberFormatException ignored) {}
        return 2.2;
    }
    // controller.rs: bit above the four rotors. The wing dives instead of gliding.
    private long id;
    private Cleaner.Cleanable cleanup;
    final FlightContacts contacts = new FlightContacts();
    final double[] in = new double[48], out = new double[64];
    private final double[] prediction = new double[64];
    double battery = 1;
    boolean restore;
    static native long create();
    static native void release(long id);
    static native boolean advance(long id, double[] input, double[] geometry, double[] output);

    @Override public void close() {
        if (cleanup != null) {
            cleanup.clean();
            cleanup = null;
            id = 0;
        }
    }

    private boolean run(double[] geometry, double[] dest) {
        if (id == 0) {
            long handle = create();
            if (handle == 0) throw new IllegalStateException("Cannot allocate KVN flight state");
            id = handle;
            cleanup = CLEANER.register(this, () -> release(handle));
        }
        try {
            return advance(id, in, geometry, dest);
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    void prepare(Drone d, Vec3 pos, Vec3 velocity, Quaternionf q, boolean powered, FlightControl.Keys keys) {
        in[0] = d.flightModel();
        in[1] = HZ;
        in[2] = keys == null ? d.defaultFlightMode() : keys.mode();
        in[3] = powered ? 1 : 0;
        in[4] = d.level().getGameTime() * .05;
        in[5] = pos.x; in[6] = pos.y; in[7] = pos.z;
        in[8] = velocity.x * 20; in[9] = velocity.y * 20; in[10] = velocity.z * 20;
        in[11] = q.x; in[12] = q.y; in[13] = q.z; in[14] = q.w;
        in[15] = d.power() * .01;
        in[16] = keys == null ? 0 : keys.pitchStick();
        in[17] = keys == null ? 0 : keys.yawStick();
        in[18] = keys == null ? 0 : keys.rollStick();
        in[19] = 0;
        in[20] = d.brokenRotors() | (d.tangled() ? 1 << d.cableRotor() : 0)
                | (d instanceof Hornet h ? h.fallMask() : 0);
        in[21] = d instanceof Swift s && s.payload().getItem() instanceof Swift.Pod pod ? pod.mass : 0;
        // Fixed wings share flight presets but use distinct in-game speed ranges.
        in[22] = d instanceof Mavic m ? m.layout() : d instanceof Hornet h ? h.variant().geometry() : -1;
        in[23] = d.getYRot();
        in[24] = d instanceof Hornet h ? h.flightTicks() : 0;
        course(d, pos);
        in[29] = d.onGround() ? 1 : 0;
        in[30] = WIND;
        in[31] = keys != null && keys.analog() ? keys.deadzone() : 0;
        in[32] = keys == null ? 0 : keys.expo();
        in[33] = keys == null ? 1 : keys.ratePitch();
        in[34] = keys == null ? 1 : keys.rateYaw();
        in[35] = keys == null ? 1 : keys.rateRoll();
        in[36] = battery;
        System.arraycopy(out, 6, in, 37, 3);
        in[40] = restore ? 1 : 0;
        in[41] = d.level().getRainLevel(1) + d.level().getThunderLevel(1);
        System.arraycopy(out, 12, in, 42, 4);
        in[46] = d.netted() ? 1 : 0;
        // Identical launch envelope for server simulation and client prediction.
        in[47] = d instanceof Hornet h && h.flightTicks() >= 0 ? h.boostPower(.5f) : 0;
    }

    private void course(Drone d, Vec3 position) {
        in[25] = 0;
        if (!(d instanceof Hornet wing)) return;
        Vec3 point = wing.flightPoint();
        if (point == null) return;
        in[25] = wing.lockedTarget() == null ? 1 : 2;
        in[26] = point.x - position.x;
        in[27] = point.y - position.y - wing.variant().pivot();
        in[28] = point.z - position.z;
    }

    boolean tick(double[] geometry) {
        if (!run(geometry == null ? EMPTY : geometry, out)) return false;
        restore = false;
        battery = out[27];
        return true;
    }

    /** Runs the jet up on the rail. The same engine then flies the aircraft, so the revs carry over. */
    boolean spool(Hornet wing) {
        prepare(wing, wing.position(), Vec3.ZERO, wing.orientation(1), true, null);
        return tick(null);
    }

    double[] predict(Drone d, FlightControl.Keys k, Quaternionf q, Vec3 pos) {
        prepare(d, pos, vector(out, 0).scale(.05), q, true, k);
        in[40] = 1;
        in[36] = out[27];
        in[1] = out[29];
        in[30] = out[32];
        if (d instanceof Mavic) {
            in[16] += k.power(); in[18] += k.yaw();
            in[19] = k.analog() ? k.throttleStick() : k.lift();
            in[23] = out[31] + Mth.clamp(k.roll(), -90, 90);
        } else {
            if (d instanceof Hornet wing) in[15] = wing.pilotSetting(k.power(), k);
            else in[15] = d.fpvThrottle(k.power(), k);
            double scale = d instanceof Hornet ? 1 : 1. / 18.;
            in[16] += k.pitch() * scale; in[17] += k.yaw(); in[18] += k.roll() * scale;
        }
        contacts.capture(d, vector(out, 0).scale(.05), pos, false);
        return run(contacts.geometry(), prediction) ? prediction : null;
    }

    static Vec3 vector(double[] a, int i) { return new Vec3(a[i], a[i + 1], a[i + 2]); }
    static Quaternionf attitude(double[] a) {
        return new Quaternionf((float)a[34], (float)a[35], (float)a[36], (float)a[37]).normalize();
    }
}
