package dev.kvn.client;

import dev.kvn.Hornet;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Lancet and Bulava laptop state. The cursor, camera and flight command are independent. */
final class WingControls {
    enum Mode { SEARCH, ACQUIRE, LOCKED, ATTACK, LOST }
    private Mode mode = Mode.SEARCH;
    private HornetHud.Aim mark;
    private int pending, lostTicks;
    private boolean cancel, bodyView;
    private float elevator, bank;
    private final WingCamera camera = new WingCamera();

    Mode mode() { return mode; }
    HornetHud.Aim marked() { return mark; }
    boolean observing() { return mode == Mode.ACQUIRE || mode == Mode.LOCKED; }
    boolean cursor() { return observing() || mode == Mode.ATTACK; }
    boolean freeLook() { return mode == Mode.ACQUIRE && !bodyView; }
    void changeCamera() { bodyView = !bodyView; }

    void toggleLook() {
        if (freeLook() && camera.atStop()) return;
        observe(mode != Mode.ACQUIRE);
    }

    void observe(boolean enabled) {
        cancel |= mode == Mode.ATTACK;
        mode = enabled ? Mode.ACQUIRE : Mode.SEARCH;
        mark = null;
        pending = lostTicks = 0;
        bodyView = false;
        if (enabled) camera.beginLook();
        elevator = bank = 0;
    }

    void select(HornetHud.Aim aim) {
        // Clicking outside the gimbal's sector must not drop an existing lock.
        if (aim == null) return;
        observe(true);
        mark = aim;
        mode = Mode.LOCKED;
    }

    void confirm(Hornet craft) {
        if (mode == Mode.ATTACK) {
            mode = Mode.LOCKED;
            pending = 0;
            return;
        }
        if (mode == Mode.ACQUIRE) {
            // Z may commit a distant direction directly from the centre of X.
            var aim = HornetHud.aim(craft);
            if (aim != null && aim.origin() != null) select(aim);
        }
        if (mode != Mode.LOCKED) return;
        if (!mark.valid(craft)) {
            lost();
            return;
        }
        Vec3 focus = mark.focus(craft,1);
        if (focus == null || !craft.canMark(focus)) return;
        mode = Mode.ATTACK;
        cancel = false;
        pending = 20;
        mark.send(craft);
    }

    private void lost() {
        observe(false);
        mode = Mode.LOST;
        lostTicks = 20;
    }

    void update(Hornet craft) {
        if (mode == Mode.LOST && --lostTicks <= 0) mode = Mode.SEARCH;
        if (mark == null) return;
        if (!mark.valid(craft)) {
            lost();
            return;
        }
        if (mark.origin() != null && craft.tickCount % 4 == 0) {
            var resolved = mark.resolve(craft);
            if (resolved != mark) {
                mark = resolved;
                if (mode == Mode.ATTACK) mark.send(craft);
            }
        }
        if (mode == Mode.ATTACK) {
            // Keep the same world-space focus across the server round trip.
            if (craft.waypoint() != null) pending = 0;
            else if (pending == 0 || --pending == 0) lost();
        }
    }

    boolean holdHeading() {
        boolean hold = observing() || cancel;
        cancel = false;
        return hold;
    }

    void move(float dx, float dy, float zoom) {
        if (freeLook()) camera.pan(dx,dy,zoom);
        if (cursor()) return;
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

    float orient(Quaternionf attitude, Hornet craft, Vec3 eye, float partial, float zoom) {
        Vec3 point = mark == null ? null : mark.focus(craft, partial);
        double now = (craft.tickCount + (double)partial) / 20.;
        return camera.mount(attitude, eye, point, mode, bodyView, zoom, now);
    }
}
