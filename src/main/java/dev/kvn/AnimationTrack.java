package dev.kvn;

import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Linear Blockbench channels. Time is in seconds and positions are in model units. */
public record AnimationTrack(float[][] position, float[][] rotation, float[][] scale) {
    private static float value(float[][] keys, float time, int axis) {
        int lo = 0, hi = keys.length - 1;
        if (time <= keys[lo][0]) return keys[lo][axis];
        if (time >= keys[hi][0]) return keys[hi][axis];
        while (hi - lo > 1) {
            int mid = (lo + hi) / 2;
            if (keys[mid][0] <= time) lo = mid;
            else hi = mid;
        }
        float t = (time - keys[lo][0]) / (keys[hi][0] - keys[lo][0]);
        return Mth.lerp(t, keys[lo][axis], keys[hi][axis]);
    }

    private static Vector3f sample(float[][] keys, float time) {
        return new Vector3f(value(keys, time, 1), value(keys, time, 2), value(keys, time, 3));
    }

    public Vector3f size(float time) {
        return sample(scale, time);
    }

    public Quaternionf orientation(float time) {
        return new Quaternionf().rotationZYX(value(rotation, time, 3) * Mth.DEG_TO_RAD,
                value(rotation, time, 2) * Mth.DEG_TO_RAD, value(rotation, time, 1) * Mth.DEG_TO_RAD);
    }

    public void apply(Matrix4f pose, float time) {
        if (position != null) pose.translate(sample(position, time).div(16));
        if (rotation != null) pose.rotate(orientation(time));
        if (scale != null) pose.scale(size(time));
    }
}
