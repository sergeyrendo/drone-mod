package dev.kvn;

import org.joml.Quaternionf;
import org.joml.Vector3f;

// The gimbal moves independently of the airframe and its drum.
public final class MavicCamera {
    private MavicCamera() {}

    // Blockbench pivots measured from the exported frame origin at (0, 4.9, 0).
    public static final float PAN_Y = (6.12f - 4.9f) / 40, PAN_Z = 7.72f / 40;
    public static final float TILT_Y = (3.903f - 4.9f) / 40, TILT_Z = 9.014f / 40;

    // The logical server and the renderer can be active on separate threads.
    private static final ThreadLocal<Buffers> BUFFERS = ThreadLocal.withInitial(Buffers::new);

    private static final class Buffers {
        final double[] target = new double[6], pair = new double[8], rotation = new double[4], origin = new double[3];
        final double[] lens = {0, 0, 0, 1, 0, 0, 0, 1, PAN_Y, PAN_Z, TILT_Y, TILT_Z, (10.85 - 9.014) / 40, 0};

        Quaternionf result() {
            return new Quaternionf((float) rotation[0], (float) rotation[1], (float) rotation[2], (float) rotation[3]);
        }
    }

    private static void put(double[] dest, int offset, Quaternionf q) {
        dest[offset] = q.x;
        dest[offset + 1] = q.y;
        dest[offset + 2] = q.z;
        dest[offset + 3] = q.w;
    }

    public static Quaternionf body(Mavic entity, float yaw, float partial) {
        return entity.orientation(partial);
    }

    public static Quaternionf stabilize(Quaternionf body, float cameraYaw, float cameraPitch) {
        var buffers = BUFFERS.get();
        put(buffers.target, 0, body);
        buffers.target[4] = cameraYaw;
        buffers.target[5] = cameraPitch;
        FlightPhysics.gimbal(buffers.target, buffers.rotation);
        return buffers.result();
    }

    public static Quaternionf joint(Quaternionf body, Quaternionf camera) {
        var buffers = BUFFERS.get();
        put(buffers.pair, 0, body);
        put(buffers.pair, 4, camera);
        FlightPhysics.joint(buffers.pair, buffers.rotation);
        return buffers.result();
    }

    public static Vector3f lens(Mavic drone, float partial, Quaternionf camera) {
        var buffers = BUFFERS.get();
        put(buffers.lens, 0, drone.orientation(partial));
        put(buffers.lens, 4, camera);
        buffers.lens[13] = drone.bodyOffset() + 4.9 / 40;
        var origin = buffers.origin;
        FlightPhysics.lens(buffers.lens, origin);
        return new Vector3f((float) origin[0], (float) origin[1], (float) origin[2]);
    }
}
