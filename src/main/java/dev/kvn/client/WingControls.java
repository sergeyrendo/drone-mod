package dev.kvn.client;

import dev.kvn.Hornet;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Per-link flight sticks and independent search camera on the laptop. */
final class WingControls {
    private boolean observing;
    private float elevator, bank;

    boolean observing() { return observing; }

    void observe(boolean enabled) {
        observing = enabled;
        elevator = bank = 0;
    }

    void move(float dx, float dy, float zoom) {
        if (observing) return;
        // Accumulate render-frame deltas before sampling the virtual stick at 20 Hz.
        bank = Math.clamp(bank + dx / (18 * zoom), -1f, 1f);
        elevator = Math.clamp(elevator + dy / (24 * zoom), -1f, 1f);
    }

    void tick() {
        bank = decay(bank);
        elevator = decay(elevator);
    }

    private static float decay(float value) {
        return Math.abs(value) < .01f ? 0 : value * .8f;
    }

    float bank() { return bank; }
    float elevator() { return elevator; }

    void orient(Quaternionf attitude, Hornet craft, Vec3 eye, float partial) {
        var mark = DroneInput.markedPoint(craft);
        Vec3 point = observing ? (mark == null ? null : mark.focus(craft, partial)) : craft.waypoint();
        var vehicle = observing ? null : craft.lockedTarget();
        if (vehicle != null) {
            point = point.add(vehicle.getPosition(partial).subtract(vehicle.position()));
        }
        orient(attitude, eye, point);
    }

    void orient(Quaternionf attitude, Vec3 eye, Vec3 point) {
        if (point != null) {
            // Recompute from the moving lens, never from the pilot's yaw or the cursor.
            Vec3 delta = point.subtract(eye);
            attitude.rotationY((float) Math.atan2(delta.x, delta.z))
                    .rotateX((float) -Math.atan2(delta.y, delta.horizontalDistance()));
        } else if (observing) {
            Vector3f forward = attitude.transformPositiveZ(new Vector3f());
            attitude.rotationY((float) Math.atan2(forward.x, forward.z));
        }
    }
}
