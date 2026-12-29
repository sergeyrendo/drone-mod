package dev.kvn.client;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Render-time gimbal. Each laptop link owns its filter, including optical zoom. */
final class WingCamera {
    private static final float YAW_LIMIT = 90;
    private final Quaternionf lens = new Quaternionf();
    private double lastTime = Double.NaN;
    private float magnification = 1;
    private float yaw, pitch, lastHeading;

    // Start X at the displayed direction, even when leaving a previous lock.
    void beginLook() {
        var front = lens.transformPositiveZ(new Vector3f());
        double offset = Math.atan2(front.x,front.z) - lastHeading;
        yaw = (float)Math.clamp(Math.IEEEremainder(Math.toDegrees(offset),360), -YAW_LIMIT,YAW_LIMIT);
        pitch = (float)-Math.toDegrees(Math.asin(Math.clamp(front.y,-1f,1f)));
    }

    void pan(float dx, float dy, float zoom) {
        yaw = Math.clamp(yaw - .5f * dx / zoom, -YAW_LIMIT, YAW_LIMIT);
        pitch = Math.clamp(pitch + dy / zoom, -89f, 89f);
    }

    boolean atStop() { return Math.abs(yaw) >= YAW_LIMIT - .001f; }

    float mount(Quaternionf attitude, Vec3 eye, Vec3 point, WingControls.Mode mode,
                boolean body, float zoom, double now) {
        boolean first = Double.isNaN(lastTime) || now < lastTime || now-lastTime > 1;
        if (first) {
            lens.set(attitude);
            magnification = zoom;
        }
        double dt = first ? 0 : Math.min(now-lastTime, .08);
        lastTime = now;
        var forward = attitude.transformPositiveZ(new Vector3f());
        lastHeading = (float)Math.atan2(forward.x,forward.z);
        if (!body && point != null) {
            Vec3 d = point.subtract(eye);
            // Show the airframe's bank during a turn, keeping the selected point
            // in the centre. Stay level when only the camera is moving.
            float roll = mode == WingControls.Mode.ATTACK
                    ? .5f * attitude.getEulerAnglesYXZ(new Vector3f()).z : 0;
            if (d.lengthSqr() > .01) {
                attitude.rotationY((float)Math.atan2(d.x,d.z))
                        .rotateX((float)-Math.atan2(d.y,d.horizontalDistance())).rotateZ(roll);
            }
        } else if (!body && mode == WingControls.Mode.ACQUIRE) {
            attitude.rotationY(lastHeading + (float)Math.toRadians(yaw))
                    .rotateX((float)Math.toRadians(pitch));
        }

        // Use the shorter quaternion arc. A duplicate pass at the same instant
        // must never move the lens twice (thermal, monitor and main display).
        if (dt > 0) {
            double angle = 2 * Math.acos(Math.min(1,Math.abs(lens.dot(attitude))));
            double weight = -Math.expm1(-dt / .072);
            if (angle > 1.e-5) weight = Math.min(weight, dt * Math.toRadians(120) / angle);
            lens.slerp(attitude,(float)weight).normalize();
            double f = -Math.expm1(-dt / .075);
            magnification *= (float)Math.exp(Math.log(zoom / magnification) * f);
            if (Math.abs(zoom-magnification)<.001f) magnification=zoom;
        }
        attitude.set(lens);
        return magnification;
    }
}
