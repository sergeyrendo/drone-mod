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
    private static final int POSITIONS = 3 * (LINKS + 1);
    private static final float[] rest = new float[POSITIONS];

    static void bind(int link, float[] pivot) {
        states.clear();
        // The last bone is authored backwards from the rear mounting pin.
        System.arraycopy(pivot, 0, rest, 3 * (link == LINKS ? LINKS : link - 1), 3);
        if (link == LINKS) {
            int i = 3 * (LINKS - 1);
            rest[i] = 9.2864f / 16;
            rest[i + 1] = (3.1072f - 4.8f) / 16;
            rest[i + 2] = 0.96f / 16;
        }
    }

    private final float[] points = new float[POSITIONS * 2];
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
            System.arraycopy(rest, 0, points, 0, POSITIONS);
            System.arraycopy(rest, 0, points, POSITIONS, POSITIONS);
        } else {
            // Integrate in tube coordinates, rotating gravity, movement and angular inertia into that space.
            var inverse = new Quaternionf(rotation).conjugate();
            var impulse = inverse.transform(new Vector3f(lastMotion).sub(motion)).mul(0.16f);
            impulse.x -= (pose.recoil - recoil) * 0.055f;
            impulse.add(inverse.transform(new Vector3f(0, -0.014f, 0)));
            var delta = inverse.mul(lastRotation).normalize();
            NativeClient.sling(points, rest, impulse.x, impulse.y, impulse.z, delta.x, delta.y, delta.z, delta.w);
        }
        lastMotion.set(motion);
        lastRotation.set(rotation);
        recoil = pose.recoil;
        firstPerson = first;
        tick = player.tickCount;
    }

    private Vector3f samplePoint(int offset, float partial) {
        return new Vector3f(Mth.lerp(partial, points[offset + POSITIONS], points[offset]),
                Mth.lerp(partial, points[offset + POSITIONS + 1], points[offset + 1]),
                Mth.lerp(partial, points[offset + POSITIONS + 2], points[offset + 2]));
    }

    void transform(Matrix4f matrix, int link, float partial) {
        int i = 3 * (link - 1);
        var a = samplePoint(i, partial);
        var direction = samplePoint(i + 3, partial).sub(a);
        if (direction.lengthSquared() < 1e-8f) return;
        var axis = new Vector3f(rest[i + 3] - rest[i], rest[i + 4] - rest[i + 1], rest[i + 5] - rest[i + 2]);
        matrix.translate(a).rotate(new Quaternionf().rotationTo(axis, direction))
                .translate(-rest[i], -rest[i + 1], -rest[i + 2]);
    }
}
