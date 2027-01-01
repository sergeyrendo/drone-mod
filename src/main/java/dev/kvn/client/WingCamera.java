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
    private float yaw, pitch, lastHeading, lead;

    /** Degrees the manual view runs ahead of the nose, positive to the left. */
    void lead(float degrees) { lead = degrees; }

    // Start X at the displayed direction, even when leaving a previous lock.
    void beginLook() {
        var front = lens.transformPositiveZ(new Vector3f());
        yaw = Math.clamp(relativeYaw(front.x, front.z), -YAW_LIMIT, YAW_LIMIT);
        pitch = (float)-Math.toDegrees(Math.asin(Math.clamp(front.y,-1f,1f)));
    }

    private float relativeYaw(double x, double z) {
        return (float)Math.IEEEremainder(Math.toDegrees(Math.atan2(x,z) - lastHeading),360);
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
        boolean limited = !body && (point != null || mode == WingControls.Mode.ACQUIRE);
        if (!limited && lead != 0) attitude.rotateLocalY((float)Math.toRadians(lead));
        if (limited) {
            float roll = 0;
            if (point != null) {
                Vec3 d = point.subtract(eye);
                if (mode == WingControls.Mode.ATTACK)
                    roll = .5f * attitude.getEulerAnglesYXZ(new Vector3f()).z;
                if (d.lengthSqr() > .01) {
                    float offset = relativeYaw(d.x,d.z);
                    // A passed point must not flip the lens to the opposite
                    // stop as its bearing wraps from +180 to -180.
                    if (Math.abs(offset) <= YAW_LIMIT) yaw = offset;
                    else if (!atStop()) yaw = Math.copySign(YAW_LIMIT,offset);
                    pitch = (float)-Math.toDegrees(Math.atan2(d.y,d.horizontalDistance()));
                }
            }
            // Between opposite stops the shorter quaternion arc can go via
            // the tail. Aim the interpolation through the front instead.
            var current = lens.transformPositiveZ(new Vector3f());
            float from = relativeYaw(current.x,current.z);
            float next = from + Math.clamp(yaw-from,-120f,120f);
            attitude.rotationY(lastHeading + (float)Math.toRadians(next))
                    .rotateX((float)Math.toRadians(pitch)).rotateZ(roll);
        }

        // Use the shorter quaternion arc. A duplicate pass at the same instant
        // must never move the lens twice (thermal, monitor and main display).
        if (dt > 0) {
            double angle = 2 * Math.acos(Math.min(1,Math.abs(lens.dot(attitude))));
            // At high zoom even a small angular lag moves a clicked point
            // across the display. Tighten tracking, retaining the slew limit.
            double tracking = point != null && !body ? Math.sqrt(zoom) : 1;
            double weight = -Math.expm1(-dt * tracking / .072);
            if (angle > 1.e-5) weight = Math.min(weight, dt * Math.toRadians(120) / angle);
            lens.slerp(attitude,(float)weight).normalize();
            double f = -Math.expm1(-dt / .075);
            magnification *= (float)Math.exp(Math.log(zoom / magnification) * f);
            if (Math.abs(zoom-magnification)<.001f) magnification=zoom;
        }
        if (limited) {
            // The airframe itself may rotate between two rendered frames.
            var current = lens.transformPositiveZ(new Vector3f());
            float offset = relativeYaw(current.x,current.z);
            float excess = offset - Math.clamp(offset,-YAW_LIMIT,YAW_LIMIT);
            if (excess != 0) lens.rotateLocalY((float)-Math.toRadians(excess)).normalize();
        }
        attitude.set(lens);
        return magnification;
    }
}
