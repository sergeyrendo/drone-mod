package dev.kvn.client;

import net.minecraft.client.model.HumanoidModel.ArmPose;
import net.neoforged.fml.common.asm.enumextension.EnumProxy;
import net.neoforged.neoforge.client.IArmPoseTransformer;

/** Parameters for NeoForge's client-side ArmPose enum extensions. */
public final class ArmPoses {
    public static final EnumProxy<ArmPose> HOLD = twoHanded(Grip::poseArms);
    public static final EnumProxy<ArmPose> CHIPA = twoHanded(ChipaModel::poseArms);
    public static final EnumProxy<ArmPose> IGLA = twoHanded(IglaModel::poseArms);

    private static EnumProxy<ArmPose> twoHanded(IArmPoseTransformer transform) {
        return new EnumProxy<>(ArmPose.class, true, transform);
    }

    private ArmPoses() {}
}
