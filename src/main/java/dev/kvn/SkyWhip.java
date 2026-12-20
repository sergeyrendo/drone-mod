package dev.kvn;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Client-only angular springs in the turret's local X/Z plane. */
final class SkyWhip {
    private Vec3 last, velocity = Vec3.ZERO;
    private float x, z, oldX, oldZ, dx, dz;

    void step(Vec3 root, Quaternionf frame, int side) {
        oldX = x;
        oldZ = z;
        if (last != null && last.distanceToSqr(root)<4) {
            var movement = root.subtract(last);
            var impulse = frame.transformInverse(movement.subtract(velocity).toVector3f());
            velocity = movement;
            // Tilt, braking, traverse and asymmetric bumps all move the mount.
            // Slightly different spring rates prevent both whips moving in unison.
            float k = side == 0 ? 0.205f : 0.235f;
            float kick = Mth.clamp(impulse.y,-0.12f,0.12f);
            dx = 0.82f*dx - k*x - Mth.clamp(impulse.z*1.6f + kick*0.38f,-0.12f,0.12f);
            dz = 0.82f*dz - k*z + Mth.clamp(impulse.x*1.6f + (side==0 ? kick : -kick)*0.2f,-0.12f,0.12f);
            x = Mth.clamp(x+dx,-0.27f,0.27f);
            z = Mth.clamp(z+dz,-0.27f,0.27f);
        } else {
            velocity = Vec3.ZERO;
            oldX = oldZ = x = z = dx = dz = 0;
        }
        last = root;
    }

    Quaternionf bend(float partial, float scale) {
        return new Quaternionf().rotationX(Mth.lerp(partial,oldX,x)*scale).rotateZ(Mth.lerp(partial,oldZ,z)*scale);
    }
}
