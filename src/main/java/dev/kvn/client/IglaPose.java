package dev.kvn.client;

import dev.kvn.Igla;
import dev.kvn.IglaMissile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** All grip and moving-part targets share the same launcher transform. X points aft in the OBJ. */
final class IglaPose {
    private static final float DEG = Mth.DEG_TO_RAD;
    final Matrix4f launcher, round;
    final Vector3f trigger, support;
    final float shot, prepare, cover, idle, recoil;
    final boolean loaded;

    private static float smooth(float start, float end, float tick) {
        float t = Mth.clamp((tick - start) / (end - start), 0, 1);
        return t * t * (3 - 2 * t);
    }

    IglaPose(Player player, float partial, boolean first, float yaw, float pitch) {
        var stack = player.getMainHandItem();
        shot = Igla.shotTicks(stack, player.level(), partial);
        float t = Igla.reloadTicks(stack, player.level(), partial);
        boolean empty = Igla.emptyTube(stack);
        float lift = smooth(Igla.RELOAD_START, 24, t) * (1 - smooth(52, Igla.RELOAD_TICKS, t));
        float aim = first ? IglaView.raise(partial) : player.isUsingItem() && lift == 0 ? 1 : 0;
        idle = (player.tickCount % 80 + partial) / 20;
        // A short impulse drives the stock back and down into the shoulder, then settles.
        float kick = smooth(IglaMissile.LAUNCH_TICKS, 10, shot) - smooth(10, 15, shot);
        float rebound = smooth(12, 15, shot) - smooth(15, 19, shot);
        recoil = kick - 0.18f * rebound;

        Quaternionf rotation;
        Vector3f center;
        if (first) {
            // Keep the open sight ring centred while aiming.
            rotation = new Quaternionf().rotateZ(-5 * DEG * (1 - aim))
                    .rotateX((4 * (1 - aim) + 4.5f * recoil) * DEG)
                    .rotateY((16 * (1 - aim) - 90) * DEG);
            center = rotation.transform(new Vector3f(0.402f, -0.0806f, -0.2064f))
                    .add(0.19f * (1 - aim), -0.12f * (1 - aim) - 0.016f * recoil,
                            Mth.lerp(aim, -0.54f, -0.21f) + 0.047f * recoil);
        } else {
            // Pivot on the top of the shoulder instead of rotating the tube around the head.
            rotation = new Quaternionf().rotateY(-yaw * DEG)
                    .rotateX((-pitch - 6 * (1 - aim) + 5 * recoil) * DEG).rotateY(-Mth.HALF_PI);
            center = new Vector3f(0.355f, 0.07f - 0.022f * recoil, 0.014f + 0.052f * recoil);
        }

        // Bring the mouth down into reach as the tube turns upright. Keep the cap on the left.
        var upright = new Quaternionf().rotateZ((first ? 9 : 21) * DEG).rotateX((first ? 78 : 85) * DEG)
                .rotateZ(-68 * DEG).rotateY(-Mth.HALF_PI);
        Vector3f mouth = first ? new Vector3f(0.11f, -0.045f, -0.98f) : new Vector3f(0.04f, 0.37f, -0.41f);
        var normalMouth = rotation.transform(new Vector3f(-1, 0, 0)).add(center);
        launcher = new Matrix4f().translation(normalMouth.lerp(mouth, lift))
                .rotate(rotation.slerp(upright, lift)).translate(1, 0, 0);

        // Aiming continuously through a reload must still let the cover seat before opening again.
        float use = player.isUsingItem() ? player.getTicksUsingItem() + partial : 0;
        prepare = (stack.hasTag() && stack.getTag().contains("IglaFired")
                ? Math.min(use, Math.max(0, t - Igla.RELOAD_TICKS)) : use) / 20;
        cover = empty || t < 43 ? 0.6f : t < Igla.RELOAD_TICKS ? 0.6f * (1 - smooth(44, 53, t)) : prepare;
        trigger = launcher.transformPosition(new Vector3f(-0.499f, -0.177f, -0.033f));
        support = launcher.transformPosition(new Vector3f(-0.6452f, -0.174f, 0.062f));

        // Use the folded round from Igla-Loaded. Its tail sits 0.92 blocks behind the origin.
        float carry = smooth(22, 30, t);
        float push = smooth(30, 42, t);
        float insertion = 1.99f * (1 - push);
        loaded = shot < IglaMissile.EXIT_TICKS || (!empty && t >= 22
                && (player != Minecraft.getInstance().player || Igla.hasAmmo(player)));
        round = new Matrix4f(launcher);
        if (t > 17 && t < 43) {
            round.translate(-insertion, 0, 0).rotateAround(new Quaternionf().rotationZ(0.42f * (1 - carry)), 0.92f, 0, 0);
            round.translateLocal(-0.75f * (1 - carry), (first ? -1.32f : -1.12f) * (1 - carry), 0.12f * (1 - carry));
        }
        if (t > 17 && t < Igla.RELOAD_TICKS) {
            // Feed the long body through the palm. Release the round before catching the hanging cover.
            float palm = -1.12f - (first ? 0.34f : 0.15f) * (1 - push) + insertion;
            var feed = round.transformPosition(new Vector3f(palm, -0.071f, 0.055f));
            var lid = IglaModel.capCenter(cover);
            launcher.transformPosition(lid).add(-0.102f, 0.024f, 0);
            var hand = feed.lerp(lid, smooth(41, 45, t));
            support.lerp(hand, smooth(17, 23, t) * (1 - smooth(53, 59, t)));
        }
        if (!first) {
            // Vanilla's crouch moves the shoulder line down by 3.2 model units.
            float y = player.isCrouching() ? -0.2f : 0;
            launcher.translateLocal(0, y, 0);
            round.translateLocal(0, y, 0);
            trigger.y += y;
            support.y += y;
        }
    }

    static void arms(HumanoidModel<?> model, Player player, HumanoidArm arm) {
        float partial = Minecraft.getInstance().getFrameTime();
        float side = arm == HumanoidArm.RIGHT ? 1 : -1;
        var frame = new IglaPose(player, partial, false, model.head.yRot * Mth.RAD_TO_DEG * side,
                model.head.xRot * Mth.RAD_TO_DEG);
        reach(model, model.rightArm, side > 0 ? frame.trigger : frame.support, side, 1);
        reach(model, model.leftArm, side > 0 ? frame.support : frame.trigger, side, -1);
    }

    private static void reach(HumanoidModel<?> model, ModelPart arm, Vector3f hand, float side, int right) {
        // Player model axes are reversed in X and Y. Aim the centre of the palm at the target.
        float x = -side * hand.x + right * 5f / 16;
        float y = -hand.y - (model.crouching ? 5.2f : 2f) / 16;
        float z = hand.z;
        float horizontal = (float)Math.hypot(x, z);
        float yaw = (float)Math.atan2(-x, -z) - right * (float)Math.atan2(0.05, horizontal);
        float pitch = (float)Math.atan2(-horizontal, y);
        arm.setRotation(pitch - (model.crouching ? 0.4f : 0), yaw, 0);
        arm.yScale = Mth.clamp((float)Math.hypot(horizontal, y) / 0.54f, 0.78f, 1.55f);
    }
}
