package dev.kvn.client;

import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Per-link mouse state for the Lancet and Bulava laptop. */
final class WingControls {
    private boolean observing;
    private float yaw, pitch;
    private float elevator, bank;

    boolean observing() { return observing; }

    void observe(boolean enabled) {
        observing = enabled;
        yaw = pitch = elevator = bank = 0;
    }

    void move(float dx, float dy, float zoom) {
        if (observing) {
            yaw = Math.clamp(yaw + dx / zoom, -90f, 90f);
            pitch = Math.clamp(pitch + dy / zoom, -90f, 90f);
        } else {
            // Accumulate all render-frame deltas before sampling the virtual stick at 20 Hz.
            bank = Math.clamp(bank + dx / (18 * zoom), -1f, 1f);
            elevator = Math.clamp(elevator + dy / (24 * zoom), -1f, 1f);
        }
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

    void orient(Quaternionf attitude) {
        if (!observing) return;
        // Stabilize the horizon during the transition out of a bank. Only rotate the lens.
        Vector3f forward = attitude.transformPositiveZ(new Vector3f());
        attitude.rotationY((float) (Math.atan2(forward.x, forward.z) - Math.toRadians(yaw)))
                .rotateX((float) Math.toRadians(pitch));
    }
}
