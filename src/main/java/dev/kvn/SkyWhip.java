package dev.kvn;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Project mount motion into local axes and interpolate spring angles for rendering. */
final class SkyWhip {
    private Vec3 last, velocity = Vec3.ZERO;
    private final float[] spring = new float[4];
    private float oldX, oldZ;

    void step(Vec3 root, Quaternionf frame, int side) {
        if (last != null && last.distanceToSqr(root) < 4) {
            oldX = spring[0];
            oldZ = spring[1];
            Vec3 movement = root.subtract(last);
            var impulse = frame.transformInverse(movement.subtract(velocity).toVector3f());
            velocity = movement;
            NativeCore.whip(spring, side, impulse.x, impulse.y, impulse.z);
        } else {
            velocity = Vec3.ZERO;
            oldX = oldZ = 0;
            java.util.Arrays.fill(spring, 0);
        }
        last = root;
    }

    Quaternionf bend(float partial, float scale) {
        return new Quaternionf().rotationX(Mth.lerp(partial, oldX, spring[0]) * scale)
                .rotateZ(Mth.lerp(partial, oldZ, spring[1]) * scale);
    }
}
