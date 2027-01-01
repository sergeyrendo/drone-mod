package dev.kvn.client;

/** Virtual stick for the laptop. The native wing still applies expo, rates, wind and lift. */
final class DartsStick {
    private float dx, dy, bank, trim, roll, pitch;

    void move(float x, float y, float zoom) {
        dx += x / zoom;
        dy += y / zoom;
    }

    void reset() {
        dx = dy = bank = trim = roll = pitch = 0;
    }

    // Sample accumulated mouse travel once per game tick. A small nose correction
    // stays set, but a turn eases out when the mouse stops moving.
    void step(int elevator, int aileron, boolean level) {
        if (level) {
            bank = trim = 0;
            elevator = aileron = 0;
        } else {
            bank = Math.clamp(bank * .82f + dx / 32f, -.78f, .78f);
            trim = Math.clamp(trim + dy / 58f, -.85f, .85f);
            if (aileron != 0) bank = 0;
            if (elevator != 0) trim = 0;
        }
        dx = dy = 0;
        roll = approach(roll, aileron != 0 ? aileron : bank);
        pitch = approach(pitch, elevator != 0 ? elevator : trim);
    }

    private static float approach(float current, float demand) {
        float next = current + .37f * (demand - current);
        return Math.abs(next) < .0005f ? 0 : next;
    }

    float roll() { return roll; }
    float pitch() { return pitch; }
}
