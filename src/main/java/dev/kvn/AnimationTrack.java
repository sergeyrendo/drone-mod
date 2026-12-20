package dev.kvn;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.JsonAdapter;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.lang.reflect.Type;

/** Blockbench channels packed once during resource loading, then sampled in Rust. */
@JsonAdapter(AnimationTrack.Adapter.class)
public final class AnimationTrack {
    private final float[] position, rotation, scale;

    public AnimationTrack(float[][] position, float[][] rotation, float[][] scale) {
        this.position = pack(position);
        this.rotation = pack(rotation);
        this.scale = pack(scale);
    }

    private static float[] pack(float[][] keys) {
        if (keys == null) return null;
        if (keys.length == 0) throw new JsonParseException("Empty animation channel");
        float[] packed = new float[Math.multiplyExact(keys.length, 4)];
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] == null || keys[i].length != 4) throw new JsonParseException("Expected time and XYZ");
            System.arraycopy(keys[i], 0, packed, 4 * i, 4);
        }
        return packed;
    }

    static final class Adapter implements JsonDeserializer<AnimationTrack> {
        private record Channels(float[][] position, float[][] rotation, float[][] scale) {}

        @Override public AnimationTrack deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
            Channels channels = context.deserialize(json, Channels.class);
            return new AnimationTrack(channels.position, channels.rotation, channels.scale);
        }
    }

    private static Vector3f sample(float[] keys, float time) {
        float[] result = new float[3];
        NativeCore.sample(keys, time, result);
        return new Vector3f(result[0], result[1], result[2]);
    }

    public Vector3f size(float time) { return sample(scale, time); }

    public Quaternionf orientation(float time) {
        Vector3f angles = sample(rotation, time).mul(Mth.DEG_TO_RAD);
        return new Quaternionf().rotationZYX(angles.z, angles.y, angles.x);
    }

    public void apply(Matrix4f pose, float time) {
        if (position != null) pose.translate(sample(position, time).div(16));
        if (rotation != null) pose.rotate(orientation(time));
        if (scale != null) pose.scale(size(time));
    }
}
