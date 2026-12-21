package dev.kvn;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.minecraft.world.phys.Vec3;
import net.minecraft.util.Mth;

// Keep the server's block pick and the rendered gimbal on the same axis.
public final class MavicCamera {
    private MavicCamera() {}

    // Blockbench pivots measured from the exported frame origin at (0, 4.9, 0).
    public static final float PAN_Y = (6.12f - 4.9f) / 40, PAN_Z = 7.72f / 40;
    public static final float TILT_Y = (3.903f - 4.9f) / 40, TILT_Z = 9.014f / 40;

    public static Quaternionf body(Mavic entity, float yaw, float partial) {
        if (entity.lostControl()) return entity.orientation(partial);
        var velocity = entity.getDeltaMovement();
        var q = new double[4];
        FlightPhysics.body(new double[]{velocity.x, velocity.z, yaw}, q);
        var frame = new Quaternionf((float) q[0], (float) q[1], (float) q[2], (float) q[3]);
        return tilt(frame, entity.lean(), 15);
    }

    static Quaternionf tilt(Quaternionf frame, Vec3 lean, float degrees) {
        float angle = degrees * Mth.DEG_TO_RAD;
        return lean == Vec3.ZERO ? frame : frame.rotateX((float) lean.z * angle).rotateZ((float) -lean.x * angle);
    }

    public static Quaternionf pan(Quaternionf camera) {
        return new Quaternionf().rotationY(FlightPhysics.pan(camera.x, camera.y, camera.z, camera.w));
    }

    public static Vector3f lens(Mavic drone, float partial, Quaternionf camera) {
        var frame = body(drone, drone.getViewYRot(partial), partial);
        var origin = new double[3];
        FlightPhysics.lens(new double[]{
                frame.x, frame.y, frame.z, frame.w, camera.x, camera.y, camera.z, camera.w,
                PAN_Y, PAN_Z, TILT_Y, TILT_Z, (10.85 - 9.014) / 40, drone.bodyOffset() + 4.9 / 40
        }, origin);
        return new Vector3f((float) origin[0], (float) origin[1], (float) origin[2]);
    }
}
