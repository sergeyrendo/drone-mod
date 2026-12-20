package dev.kvn;

import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;

// Keep the server's block pick and the rendered gimbal on the same axis.
public final class MavicCamera {
    private MavicCamera() {}

    // Blockbench pivots measured from the exported frame origin at (0, 4.9, 0).
    public static final float PAN_Y = (6.12f - 4.9f) / 40, PAN_Z = 7.72f / 40;
    public static final float TILT_Y = (3.903f - 4.9f) / 40, TILT_Z = 9.014f / 40;

    public static Quaternionf body(Mavic entity, float yaw, float partial) {
        if (entity.damaged()) return entity.orientation(partial);
        var velocity = entity.getDeltaMovement().yRot(yaw * Mth.DEG_TO_RAD);
        return new Quaternionf().rotationY(-yaw * Mth.DEG_TO_RAD)
                .rotateX((float) velocity.z * 22 * Mth.DEG_TO_RAD)
                .rotateZ((float) -velocity.x * 22 * Mth.DEG_TO_RAD);
    }

    public static Quaternionf pan(Quaternionf camera) {
        var right = camera.transform(new Vector3f(1, 0, 0));
        return new Quaternionf().rotationY((float) Math.atan2(-right.z, right.x));
    }

    public static Vector3f lens(Mavic drone, float partial, Quaternionf camera) {
        var pivot = body(drone, drone.getViewYRot(partial), partial).transform(new Vector3f(0, PAN_Y, PAN_Z));
        pivot.add(pan(camera).transform(new Vector3f(0, TILT_Y - PAN_Y, TILT_Z - PAN_Z)));
        pivot.add(camera.transform(new Vector3f(0, 0, (10.85f - 9.014f) / 40)));
        return pivot.add(0, (float) drone.bodyOffset() + 4.9f / 40, 0);
    }
}
