package dev.kvn;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.ArrayList;

/** Positions are in the same local coordinates as the baked OBJ groups in HornetModels. */
final class EquipmentBounds {
    private final ArrayList<OrientedBox> parts = new ArrayList<>();
    private final Quaternionf yaw;
    private final Vec3 origin;
    private final double scale;

    private EquipmentBounds(Entity entity) {
        yaw=new Quaternionf().rotationY((float)-Math.toRadians(entity.getYRot()));
        origin=entity.position();
        scale = entity instanceof Launcher frame ? frame.frameScale() : 1;
    }

    private Vec3 world(Vec3 local) { return origin.add(OrientedBox.rotate(yaw,local)); }

    private void box(Vec3 center,Vec3 size,Quaternionf rotation) {
        parts.add(new OrientedBox(OrientedBox.Part.BODY,parts.size(),world(center.scale(scale)),size.scale(.5 * scale),
                new Quaternionf(yaw).mul(rotation)));
    }

    private void strut(Vec3 a,Vec3 b,double width) {
        Vec3 d=b.subtract(a);
        var q=new Quaternionf().rotationTo(0,0,1,(float)d.x,(float)d.y,(float)d.z);
        box(a.lerp(b,.5),new Vec3(width,width,d.length()),q);
    }

    static ModelBounds launcher(Launcher frame,double travel,WingVariant loaded) {
        var h=new EquipmentBounds(frame);
        if (frame.geran()) {
            var pitch = new Quaternionf().rotationX((float)Math.toRadians(Launcher.GERAN_PITCH));
            // Platform-Cut, centred between the end caps. Feet rest at y=0.
            for (int side : new int[]{-1,1}) {
                h.box(new Vec3(.214*side,1.096,0),new Vec3(.157,.195,4.55),pitch);
                h.box(new Vec3(.39*side,.047,1.42),new Vec3(.51,.094,.39),new Quaternionf());
                h.box(new Vec3(.37*side,.047,-1.59),new Vec3(.49,.094,.31),new Quaternionf());
                h.strut(new Vec3(.39*side,.07,1.42),new Vec3(.244*side,1.49,1.34),.155);
                h.strut(new Vec3(.37*side,.07,-1.59),new Vec3(.244*side,.56,-1.56),.15);
            }
            // Crossmembers are expressed along the inclined rails in unscaled model units.
            for (double along : new double[]{-1.81,-1.455,-.816,-.182,.454,1.089,1.724,2.369}) {
                boolean channel = along > -1.65 && along < .83;
                double normal = 1.092 - (channel ? .465 : 0);
                h.box(OrientedBox.rotate(pitch,new Vec3(0,normal,along)),new Vec3(.27,.082,.108),pitch);
                if (channel) for (int side : new int[]{-1,1})
                    h.strut(OrientedBox.rotate(pitch,new Vec3(.11*side,normal,along)),
                            OrientedBox.rotate(pitch,new Vec3(.166*side,1.09,along)),.065);
            }
            if (loaded != null) Airframe.mounted(h.parts,loaded,h.world(loaded.mount()),new Quaternionf(h.yaw).mul(pitch));
            return new ModelBounds(h.parts);
        }
        var pitch=new Quaternionf().rotationX((float)Math.toRadians(Launcher.PITCH));
        h.box(new Vec3(0,1.545,.02),new Vec3(.27,.19,4.85),pitch);
        // Seat the tilted struts inside the feet. A lower endpoint at .025
        // lets the back struts' bottom corners protrude into a flat floor.
        double footHalfHeight=.04;
        for (int side:new int[]{-1,1}) {
            h.strut(new Vec3(.59*side,footHalfHeight,2.51),new Vec3(.21*side,2.045,2.218),.127);
            h.strut(new Vec3(.48*side,footHalfHeight,-2.296),new Vec3(.23*side,.913,-2.11),.127);
            h.strut(new Vec3(.404*side,.966,2.361),new Vec3(.112*side,1.67,.939),.062);
            h.strut(new Vec3(.346*side,.477,-2.186),new Vec3(.112*side,1.047,-1.425),.062);
        }
        h.box(new Vec3(0,footHalfHeight,2.51),new Vec3(1.3,2*footHalfHeight,.14),new Quaternionf());
        h.box(new Vec3(0,footHalfHeight,-2.3),new Vec3(1.1,2*footHalfHeight,.14),new Quaternionf());
        var shift=OrientedBox.rotate(pitch,new Vec3(0,0,travel));
        h.box(shift.add(0,1.46,-.75),new Vec3(.28,.13,1.3),pitch);
        for (double z:new double[]{-1.25,-.34})
            h.box(shift.add(0,1.77+.265*z,z),new Vec3(.2,.36,.1),pitch);
        if (loaded!=null) Airframe.mounted(h.parts,loaded,h.world(loaded.mount()),new Quaternionf(h.yaw).mul(pitch));
        return new ModelBounds(h.parts);
    }

    static ModelBounds device(VideoDevice unit) {
        var h=new EquipmentBounds(unit);
        double s=VideoDevice.SCALE;
        if (unit.monitor()) {
            h.box(new Vec3(0,.78,0).scale(s),new Vec3(1.719,1.02,.09).scale(s),new Quaternionf());
            h.box(new Vec3(0,.17,-.04).scale(s),new Vec3(.16,.3,.12).scale(s),new Quaternionf());
            h.box(new Vec3(0,.035,0).scale(s),new Vec3(.67,.07,.42).scale(s),new Quaternionf());
        } else {
            h.box(new Vec3(0,.872,0).scale(s/16),new Vec3(16.01,1.744,11.6).scale(s/16),new Quaternionf());
            h.box(new Vec3(0,.808,6.074).scale(s/16),new Vec3(9.152,1.137,1.206).scale(s/16),new Quaternionf());
            var lid=new Quaternionf().rotationX((float)Math.toRadians(VideoDevice.LID_OPEN));
            var center=OrientedBox.rotate(lid,new Vec3(0,5.655,-.32).scale(1./16))
                    .add(0,VideoDevice.HINGE_Y,VideoDevice.HINGE_Z);
            h.box(center.scale(s),new Vec3(16.012,10.94,1.086).scale(s/16),lid);
        }
        return new ModelBounds(h.parts);
    }
}
