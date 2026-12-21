package dev.kvn.client;

import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;

final class FpvAttitude {
    private FpvAttitude() {}

    static int remainingMah(double remaining) {
        // Keep the original KVN OSD scale from fpv.png, driven by live charge.
        return (int) Math.round(Mth.clamp(remaining, 0., 1.) * 22_118);
    }

    static float pitch(Quaternionf body) {
        // Aircraft pitch is positive nose-up, independent of the camera mount.
        return (float) Math.toDegrees(Math.asin(Mth.clamp(body.transformPositiveZ(new Vector3f()).y, -1f, 1f)));
    }

    // Screen rotation in radians and signed pitch as a fraction of 90 degrees.
    record Horizon(float rotation, float offset) {}

    static Horizon horizon(Quaternionfc body) {
        // World up in body axes excludes heading, lens tilt and field of view.
        var up = body.transformInverse(new Vector3f(0, 1, 0));
        double horizontal = Math.hypot(up.x, up.y);
        // Roll is undefined with the nose exactly vertical. Keep the line visible.
        float rotation = horizontal < 1e-5 ? 0 : (float) -Math.atan2(up.x, up.y);
        float offset = (float) (Math.atan2(up.z, horizontal) / (Math.PI / 2));
        return new Horizon(rotation, offset);
    }
}
