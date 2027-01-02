package dev.kvn.client;

import dev.kvn.Hornet;
import dev.kvn.WingVariant;
import dev.kvn.FlightControl.LensPose;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Per-link laptop state. The cursor, camera and flight command are independent. */
final class WingControls {
    enum Mode { SEARCH, ACQUIRE, LOCKED, ATTACK, LOST }
    private Mode mode = Mode.SEARCH;
    private HornetHud.Aim mark;
    private int pending, lostTicks;
    private int optics, sentOptics;
    private boolean cancel, bodyView;
    private float elevator, bank;
    private final WingCamera camera = new WingCamera();
    private final DartsStick stick;
    final boolean geran;
    /** The left button marks straight from manual flight, without a separate look mode. */
    private final boolean direct;
    private boolean dragging;
    private float originX, originY;
    private int boxWidth=24, boxHeight=18;
    // The mouse turns the view, and the Geran follows it round. World heading in degrees.
    private static final float MAX_LEAD = 55;
    private double course = Double.NaN, heading = Double.NaN;
    private float turnRate;

    WingControls() { this(false); }
    WingControls(boolean fpvWing) { this(fpvWing,false); }
    WingControls(boolean fpvWing, boolean geran) { this(fpvWing,geran,false); }
    WingControls(WingVariant variant) { this(variant.fpvWing(),variant.geran(),variant == WingVariant.GERAN_4); }
    WingControls(boolean fpvWing, boolean geran, boolean direct) {
        stick = fpvWing ? new DartsStick() : null;
        this.geran = geran;
        this.direct = direct;
    }

    void beginBox(float x,float y) {
        // Stop the slew on the displayed ray before starting a selection.
        if (geran && (freeLook() || !cursor())) camera.beginLook();
        originX=x;
        originY=y;
        dragging=true;
    }

    boolean dragging() { return dragging; }
    void cancelBox() { dragging=false; }
    float selectionX(float x) { return (originX+x)*.5f; }
    float selectionY(float y) { return (originY+y)*.5f; }
    int boxX() { return Math.round((originX+1)*HornetHud.W*.5f); }
    int boxY() { return Math.round((originY+1)*HornetHud.H*.5f); }
    int boxWidth() { return boxWidth; }
    int boxHeight() { return boxHeight; }

    void releaseBox(Hornet craft,float x,float y,boolean live) {
        if (!dragging) return;
        dragging=false;
        if (!live || !canSelect()) return;
        var aim=HornetHud.aimAt(craft,selectionX(x),selectionY(y));
        if (aim == null || !aim.valid(craft)) return;
        Vec3 point = aim.focus(craft, 1);
        if (point == null || !craft.canMark(point)) return;
        int w=Math.round(Math.abs(x-originX)*HornetHud.W*.5f);
        int h=Math.round(Math.abs(y-originY)*HornetHud.H*.5f);
        boxWidth=Math.clamp(w<4 ? 24 : w,6,240);
        boxHeight=Math.clamp(h<4 ? 18 : h,6,180);
        select(aim);
        confirm(craft);
    }
    boolean manualFpv() { return stick != null && mode == Mode.SEARCH; }
    void sampleFpv(boolean flying, int pitch, int roll, boolean level) {
        if (flying) stick.step(pitch, roll, level);
        else stick.reset();
    }

    Mode mode() { return mode; }
    HornetHud.Aim marked() { return mark; }
    boolean observing() { return mode == Mode.ACQUIRE || mode == Mode.LOCKED; }
    boolean cursor() { return observing() || mode == Mode.ATTACK || direct && dragging; }
    boolean canSelect() { return direct || cursor(); }
    boolean direct() { return direct; }
    boolean freeLook() { return mode == Mode.ACQUIRE && !bodyView; }
    void changeCamera() { bodyView = !bodyView; }

    // X on a direct-marking aircraft only returns it to manual flight.
    // A course kept from an earlier link has no local mark, so ask the server to drop it.
    void clearMark(boolean course) {
        if (mode != Mode.SEARCH || dragging) observe(false);
        cancel |= course;
    }

    void toggleLook() {
        if (geran) {
            observe(!cursor());
            return;
        }
        if (freeLook() && camera.atStop()) return;
        observe(mode != Mode.ACQUIRE);
    }

    void observe(boolean enabled) {
        cancelBox();
        cancel |= mode == Mode.ATTACK;
        mode = enabled ? Mode.ACQUIRE : Mode.SEARCH;
        mark = null;
        pending = lostTicks = 0;
        bodyView = false;
        if (enabled) camera.beginLook();
        elevator = bank = 0;
        if (stick != null) stick.reset();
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
            // Z can also commit the direction under the moving cursor.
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

    // Undefined when the nose points straight up or down.
    private static double headingOf(Quaternionf attitude) {
        var front = attitude.transformPositiveZ(new org.joml.Vector3f());
        if (Math.hypot(front.x, front.z) < .12) return Double.NaN;
        return Math.toDegrees(Math.atan2(front.x, front.z));
    }

    private float lead(double from) {
        return Double.isNaN(course) || Double.isNaN(from) ? 0 : (float)Math.clamp(Math.IEEEremainder(course - from, 360), -MAX_LEAD, MAX_LEAD);
    }

    // Once per tick. A positive bank is a turn to the right.
    void follow(double now, boolean flying) {
        turnRate = Double.isNaN(heading) ? 0 : (float)Math.IEEEremainder(now - heading, 360);
        heading = now;
        if (!flying || mode != Mode.SEARCH) course = Double.NaN;
        float offset = lead(now);
        // Ease off in time for the momentum of the turn. The Geran-4 is faster and carries more of it.
        float demand = Math.clamp((turnRate * (direct ? 9 : 7) - offset) / (direct ? 18 : 11), -1f, 1f);
        // Fly straight while a box is being drawn, then resume the turn if it marked nothing.
        if (Double.isNaN(course) || dragging) demand = 0;
        else if (Math.abs(offset) < .3f && Math.abs(turnRate) < .08f) course = Double.NaN;
        bank = flying ? bank + (demand - bank) * .4f : 0;
        if (Math.abs(bank) < .004f) bank = 0;
    }

    void update(Hornet craft) {
        if (geran) follow(headingOf(craft.orientation(1)), craft.flightTicks() >= 7);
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
                if (mode == Mode.ATTACK) {
                    if (geran) pending = 20;
                    mark.send(craft);
                }
            }
        }
        if (mode == Mode.ATTACK) {
            // Keep the same world-space focus across the server round trip.
            Vec3 point = craft.waypoint();
            if (geran && pending > 0) {
                // The previous waypoint can still be replicated for several ticks
                // after a second click. It cannot acknowledge the replacement.
                var vehicle = craft.lockedTarget();
                boolean accepted = mark.target() == -1
                        ? vehicle == null && point != null && point.distanceToSqr(mark.point()) < .0001
                        : vehicle != null && vehicle.getId() == mark.target();
                if (accepted) pending = 0;
                else if (--pending == 0) {
                    if (point == null) lost();
                    else mark = new HornetHud.Aim(point, vehicle == null ? -1 : vehicle.getId());
                }
            } else if (point != null) pending = 0;
            else if (pending == 0 || --pending == 0) lost();
        }
    }

    boolean holdHeading() {
        boolean hold = observing() || cancel;
        cancel = false;
        return hold;
    }

    void mouse(float[] look, float dx, float dy, float zoom) {
        if (geran && freeLook() && !dragging) {
            look[DroneInput.CURSOR_X] = look[DroneInput.CURSOR_Y] = 0;
            camera.pan(dx, dy, zoom);
            return;
        }
        if (cursor()) {
            // The pointer consumes mouse travel first. Only the remainder at
            // the edge pans the lens, so reversing immediately moves the pointer.
            float x = look[DroneInput.CURSOR_X], y = look[DroneInput.CURSOR_Y];
            NativeClient.routeLook(look, dx, dy, zoom, true);
            if (stick != null) look[DroneInput.CURSOR_X] = Math.clamp(look[DroneInput.CURSOR_X],
                    -DartsHud.CURSOR_LIMIT, DartsHud.CURSOR_LIMIT);
            if (geran || !freeLook()) return;
            dx -= (look[DroneInput.CURSOR_X] - x) * 58f;
            dy -= (look[DroneInput.CURSOR_Y] - y) * 35f;
            if (Math.abs(dx) < .00001f && Math.abs(dy) < .00001f) return;
        }
        // The next box starts at the reticle again.
        if (direct) look[DroneInput.CURSOR_X] = look[DroneInput.CURSOR_Y] = 0;
        move(dx, dy, zoom);
    }

    void move(float dx, float dy, float zoom) {
        if (freeLook()) camera.pan(dx,dy,zoom);
        if (cursor()) return;
        if (manualFpv()) {
            stick.move(dx, dy, zoom);
            return;
        }
        if (!geran) bank = Math.clamp(bank + dx / (18 * zoom), -1f, 1f);
        else if (!Double.isNaN(heading) && dx != 0) {
            if (Double.isNaN(course)) course = heading;
            course = heading + Math.clamp(lead(heading) - .5f * dx / zoom, -MAX_LEAD, MAX_LEAD);
        }
        elevator = Math.clamp(elevator + dy / (24 * zoom), -1f, 1f);
    }

    void tick() {
        if (!geran) bank = decay(bank, .8f);
        elevator = decay(elevator, geran ? .9f : .8f);
    }

    private static float decay(float value, float rate) {
        return Math.abs(value) < .01f ? 0 : value * rate;
    }

    float bank() { return manualFpv() ? stick.roll() : bank; }
    float elevator() { return manualFpv() ? stick.pitch() : elevator; }

    float orient(Quaternionf attitude, Hornet craft, Vec3 eye, float partial, float zoom) {
        Vec3 point = mark == null ? null : mark.focus(craft, partial);
        double now = (craft.tickCount + (double)partial) / 20.;
        if (geran) camera.lead(mode == Mode.SEARCH ? lead(headingOf(attitude)) : 0);
        // Hold the picture still under a box drawn in manual flight.
        var view = mode == Mode.SEARCH && dragging ? Mode.ACQUIRE : mode;
        float result = camera.mount(attitude, eye, point, view, bodyView, zoom, now);
        // Use the filtered view (including tracking) and undo the bank of the rendered body.
        if (geran) optics = Hornet.packOptics(craft.modelPose(partial).rotation().conjugate().mul(attitude));
        return result;
    }

    void syncOptics(ClientPacketListener connection, int id) {
        if (optics == sentOptics || connection == null || !NetworkRegistry.hasChannel(connection, LensPose.TYPE.id())) return;
        PacketDistributor.sendToServer(new LensPose(id, optics));
        sentOptics = optics;
    }

    static Quaternionf lensPose(Hornet craft, float partial) {
        var controls = DroneInput.wingControls(craft);
        return controls == null ? craft.optics(partial) : Hornet.unpackOptics(controls.optics);
    }
}
