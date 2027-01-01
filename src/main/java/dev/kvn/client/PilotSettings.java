package dev.kvn.client;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWGamepadState;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Properties;

/** Client preferences. Stick curves and flight limits are evaluated by the native controller. */
final class PilotSettings {
    private static final String DEFAULTS = """
            # FPV optics in degrees. Positive tilt looks up. FOV is vertical.
            kvnTilt=15
            swiftTilt=20
            kvnFov=75
            swiftFov=80
            invertPitch=false
            # Multipliers of the airframe rates, then stick response.
            ratePitch=1
            rateYaw=1
            rateRoll=1
            deadzone=0.05
            expo=0.25
            # 0 disables analog input. Use 1..16 for the GLFW device number.
            joystick=0
            # true uses standard gamepad mapping. Set false for a raw USB transmitter.
            gamepad=true
            # Raw axes are numbered from 1. Negative numbers invert direction.
            throttleAxis=-2
            yawAxis=1
            pitchAxis=-4
            rollAxis=3
            """;

    final float kvnTilt, swiftTilt, kvnFov, swiftFov;
    final float ratePitch, rateYaw, rateRoll, deadzone, expo;
    private final int joystick;
    private final boolean gamepad;
    private final int[] axes;
    private boolean invertPitch;

    private static Path path() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config/kvn-controls.properties");
    }

    int pitchSign() { return invertPitch ? -1 : 1; }

    boolean togglePitch() {
        try {
            togglePitch(path());
            return true;
        } catch (IOException e) {
            LogUtils.getLogger().warn("Could not save KVN pitch inversion", e);
            return false;
        }
    }

    void togglePitch(Path target) throws IOException {
        // Keep user comments, controller calibration and unrelated properties intact.
        String old = Files.exists(target) ? Files.readString(target) : DEFAULTS;
        String value = "invertPitch=" + !invertPitch;
        var line = java.util.regex.Pattern.compile("(?m)^[ \\t]*invertPitch[ \\t]*[=:].*$").matcher(old);
        String next = line.find() ? line.replaceAll(value) : old + "\n" + value + "\n";
        Path pending = Files.createTempFile(target.getParent(), "kvn-controls-", ".tmp");
        try {
            Files.writeString(pending, next);
            Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            invertPitch = !invertPitch;
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    static PilotSettings load() {
        var path = path();
        var values = new Properties();
        try {
            if (Files.notExists(path)) {
                Files.createDirectories(path.getParent());
                Files.writeString(path, DEFAULTS, StandardOpenOption.CREATE_NEW);
            }
            try (var reader = Files.newBufferedReader(path)) {
                values.load(reader);
            }
        } catch (IOException | IllegalArgumentException e) {
            LogUtils.getLogger().warn("Using default KVN controls, could not read {}", path, e);
            values.clear();
        }
        return new PilotSettings(values);
    }

    PilotSettings(Properties values) {
        invertPitch = Boolean.parseBoolean(values.getProperty("invertPitch", "false"));
        kvnTilt = radians(values, "kvnTilt", 15, -45, 80);
        swiftTilt = radians(values, "swiftTilt", 20, -45, 80);
        kvnFov = radians(values, "kvnFov", 75, 35, 130);
        swiftFov = radians(values, "swiftFov", 80, 35, 130);
        ratePitch = number(values, "ratePitch", 1, 0.1f, 2);
        rateYaw = number(values, "rateYaw", 1, 0.1f, 2);
        rateRoll = number(values, "rateRoll", 1, 0.1f, 2);
        deadzone = number(values, "deadzone", 0.05f, 0, 0.4f);
        expo = number(values, "expo", 0.25f, 0, 0.95f);
        joystick = (int) number(values, "joystick", 0, 0, 16) - 1;
        gamepad = Boolean.parseBoolean(values.getProperty("gamepad", "true"));
        axes = gamepad ? new int[]{-2, 1, -4, 3} : new int[]{
                (int) number(values, "throttleAxis", -2, -64, 64),
                (int) number(values, "yawAxis", 1, -64, 64),
                (int) number(values, "pitchAxis", -4, -64, 64),
                (int) number(values, "rollAxis", 3, -64, 64)};
    }

    private static float radians(Properties p, String name, float fallback, float low, float high) {
        return (float) Math.toRadians(number(p, name, fallback, low, high));
    }

    private static float number(Properties p, String name, float fallback, float low, float high) {
        try {
            float value = Float.parseFloat(p.getProperty(name, ""));
            return Float.isFinite(value) && value >= low && value <= high ? value : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    // GLFW joystick functions must run on the client thread. Copy only four
    // scalars before returning, as GLFW owns and may invalidate the raw buffer.
    boolean poll(GLFWGamepadState pad, float[] channels) {
        if (joystick < 0 || !GLFW.glfwJoystickPresent(joystick)) return false;
        if (!gamepad) return read(GLFW.glfwGetJoystickAxes(joystick), channels);
        return GLFW.glfwGetGamepadState(joystick, pad) && read(pad.axes(), channels);
    }

    boolean read(FloatBuffer raw, float[] channels) {
        if (raw == null) return false;
        for (int i = 0; i < axes.length; i++) {
            int index = Math.abs(axes[i]) - 1;
            if (index < 0 || index >= raw.limit()) return false;
            float value = raw.get(index);
            if (!Float.isFinite(value)) return false;
            channels[i] = Math.clamp(value, -1f, 1f) * Integer.signum(axes[i]);
        }
        return true;
    }
}
