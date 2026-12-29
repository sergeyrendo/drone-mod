package dev.kvn.client;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Render-time gimbal. Each laptop link owns its filter, including optical zoom. */
final class WingCamera {
    private final Quaternionf lens = new Quaternionf();
    private double lastTime = Double.NaN;
    private float magnification = 1;
    private float yaw, pitch;

    void centre() { yaw = pitch = 0; }

    void pan(float dx, float dy, float zoom) {
        yaw = Math.clamp(yaw - dx / zoom, -180f, 180f);
        pitch = Math.clamp(pitch + dy / zoom, -89f, 89f);
    }

    float mount(Quaternionf attitude, Vec3 eye, Vec3 point, WingControls.Mode mode,
                boolean body, float zoom, double now) {
        boolean first = Double.isNaN(lastTime) || now < lastTime || now-lastTime > 1;
        if (first) {
            lens.set(attitude);
            magnification = zoom;
        }
        double dt = first ? 0 : Math.min(now-lastTime, .08);
        lastTime = now;
        if (!body && point != null) {
            Vec3 d = point.subtract(eye);
            // Show the airframe's bank during a turn, keeping the selected point
            // in the centre. Stay level when only the camera is moving.
            float roll = mode == WingControls.Mode.ATTACK
                    ? attitude.getEulerAnglesYXZ(new Vector3f()).z : 0;
            if (d.lengthSqr() > .01) {
                attitude.rotationY((float)Math.atan2(d.x,d.z))
                        .rotateX((float)-Math.atan2(d.y,d.horizontalDistance())).rotateZ(roll);
            }
        } else if (!body && mode == WingControls.Mode.ACQUIRE) {
            var forward = attitude.transformPositiveZ(new Vector3f());
            attitude.rotationY((float)(Math.atan2(forward.x,forward.z) + Math.toRadians(yaw)))
                    .rotateX((float)Math.toRadians(pitch));
        }

        // Use the shorter quaternion arc. A duplicate pass at the same instant
        // must never move the lens twice (thermal, monitor and main display).
        if (dt > 0) {
            double angle = 2 * Math.acos(Math.min(1,Math.abs(lens.dot(attitude))));
            double weight = -Math.expm1(-dt / .072);
            if (angle > 1.e-5) weight = Math.min(weight, dt * Math.toRadians(185) / angle);
            lens.slerp(attitude,(float)weight).normalize();
            double f = -Math.expm1(-dt / .075);
            magnification *= (float)Math.exp(Math.log(zoom / magnification) * f);
            if (Math.abs(zoom-magnification)<.001f) magnification=zoom;
        }
        attitude.set(lens);
        return magnification;
    }
}
