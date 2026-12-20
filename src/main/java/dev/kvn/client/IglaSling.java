package dev.kvn.client;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.WeakHashMap;

/** Thirteen inextensible links, with the two original mounting pins fixed to the launcher. */
final class IglaSling {
    private static final int LINKS = 13;
    private static final WeakHashMap<Player, IglaSling> states = new WeakHashMap<>();
    private static final Vector3f[] rest = new Vector3f[LINKS + 1];
    private static final float[] lengths = new float[LINKS];

    static void bind(int link, float[] pivot) {
        states.clear();
        // The last bone is authored backwards from the rear mounting pin.
        rest[link == LINKS ? LINKS : link - 1] = new Vector3f(pivot);
        if (link == LINKS) {
            rest[LINKS - 1] = new Vector3f(9.2864f, 3.1072f - 4.8f, 0.96f).div(16);
            for (int i = 0; i < LINKS; i++) lengths[i] = rest[i].distance(rest[i + 1]);
        }
    }

    private final Vector3f[] points = new Vector3f[LINKS + 1], previous = new Vector3f[LINKS + 1];
    private final Quaternionf lastRotation = new Quaternionf();
    private final Vector3f lastMotion = new Vector3f();
    private int tick = Integer.MIN_VALUE;
    private boolean firstPerson;
    private float recoil;

    static IglaSling sample(Player player, IglaPose pose, boolean first) {
        var sling = states.computeIfAbsent(player, p -> new IglaSling());
        if (sling.tick != player.tickCount || first != sling.firstPerson) sling.advance(player, pose, first);
        return sling;
    }

    private void advance(Player player, IglaPose pose, boolean first) {
        float side = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        float yaw = first ? player.getYRot() : player.yBodyRot;
        var rotation = new Quaternionf().rotationY(-yaw * Mth.DEG_TO_RAD * side);
        if (first) rotation.rotateX(-player.getXRot() * Mth.DEG_TO_RAD);
        rotation.mul(pose.launcher.getNormalizedRotation(new Quaternionf()));
        var motion = new Vector3f((float)(player.getX() - player.xo) * side,
                (float)(player.getY() - player.yo), (float)(player.getZ() - player.zo));
        if (tick != player.tickCount - 1 || firstPerson != first || motion.lengthSquared() > 2) {
            for (int i = 0; i <= LINKS; i++) {
                points[i] = new Vector3f(rest[i]);
                previous[i] = new Vector3f(rest[i]);
            }
        } else {
            // Integrate in tube coordinates, rotating gravity, movement and angular inertia into that space.
            var inverse = new Quaternionf(rotation).conjugate();
            var impulse = inverse.transform(new Vector3f(lastMotion).sub(motion)).mul(0.16f);
            impulse.x -= (pose.recoil - recoil) * 0.055f;
            var gravity = inverse.transform(new Vector3f(0, -0.014f, 0));
            var delta = inverse.mul(lastRotation);
            for (int i = 1; i < LINKS; i++) {
                var point = points[i];
                var velocity = new Vector3f(point).sub(previous[i]).mul(0.83f);
                var turn = delta.transform(new Vector3f(point)).sub(point).mul(0.28f);
                velocity.add(impulse).add(gravity).add(turn);
                if (velocity.lengthSquared() > 0.0036f) velocity.normalize(0.06f);
                previous[i].set(point);
                point.add(velocity).lerp(rest[i], 0.055f);
            }
            // Alternate sweep direction to avoid favouring one pin. Keep the webbing outside the tube.
            var correction = new Vector3f();
            for (int pass = 0; pass < 12; pass++) {
                for (int k = 0; k < LINKS; k++) {
                    int i = (pass & 1) == 0 ? k : LINKS - 1 - k;
                    var a = points[i];
                    var b = points[i + 1];
                    correction.set(b).sub(a);
                    float length = Math.max(0.00001f, correction.length());
                    correction.mul((1 - lengths[i] / length) * (i == 0 || i == LINKS - 1 ? 1 : 0.5f));
                    if (i > 0) a.add(correction);
                    if (i + 1 < LINKS) b.sub(correction);
                }
                for (int i = 1; i < LINKS; i++) points[i].y = Math.min(points[i].y, -0.075f);
            }
        }
        lastMotion.set(motion);
        lastRotation.set(rotation);
        recoil = pose.recoil;
        firstPerson = first;
        tick = player.tickCount;
    }

    void transform(Matrix4f matrix, int link, float partial) {
        int i = link - 1;
        var a = previous[i].lerp(points[i], partial, new Vector3f());
        var b = previous[i + 1].lerp(points[i + 1], partial, new Vector3f());
        var axis = new Vector3f(rest[i + 1]).sub(rest[i]);
        var direction = b.sub(a);
        if (direction.lengthSquared() < 1e-8f) return;
        matrix.translate(a).rotate(new Quaternionf().rotationTo(axis, direction))
                .translate(-rest[i].x, -rest[i].y, -rest[i].z);
    }
}
