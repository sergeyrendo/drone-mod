package dev.kvn;

import com.mojang.brigadier.arguments.FloatArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/** /kvn spawn hangs an aircraft in the air for target practice, /kvn fall shoots them down, /kvn clear removes them. */
@EventBusSubscriber(modid = KvnMod.ID)
public final class TargetCommand {
    private TargetCommand() {}

    static Map<String, Function<Level, Drone>> models() {
        var models = new LinkedHashMap<String, Function<Level, Drone>>();
        for (var wing : WingVariant.values()) models.put(wing.id(), level -> wing.aircraftType().create(level));
        models.put("kvn", level -> KvnMod.FLYING_DRONE.get().create(level));
        models.put("swift", level -> {
            var swift = KvnMod.SWIFT_ENTITY.get().create(level);
            swift.arm(new ItemStack(KvnMod.SWIFT_PODS.getFirst().get()));
            return swift;
        });
        models.put("mavic", level -> KvnMod.MAVIC_ENTITY.get().create(level));
        models.put("mavic_promo", level -> {
            var mavic = KvnMod.MAVIC_ENTITY.get().create(level);
            for (int i = 0; i < Drum.SIZE; i++) mavic.drum.setItem(i, new ItemStack(KvnMod.VOG.get()));
            return mavic;
        });
        return models;
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var spawn = Commands.literal("spawn");
        models().forEach((id, model) -> spawn.then(Commands.literal(id)
                .executes(c -> spawn(c.getSource(), model, null, c.getSource().getRotation().y))
                .then(Commands.argument("pos", Vec3Argument.vec3())
                        .executes(c -> spawn(c.getSource(), model, Vec3Argument.getVec3(c, "pos"),
                                c.getSource().getRotation().y))
                        .then(Commands.argument("yaw", FloatArgumentType.floatArg(-360, 360))
                                .executes(c -> spawn(c.getSource(), model, Vec3Argument.getVec3(c, "pos"),
                                        FloatArgumentType.getFloat(c, "yaw")))))));
        var fall = Commands.literal("fall").executes(c -> fall(c.getSource(), null, false))
                .then(Commands.literal("dud").executes(c -> fall(c.getSource(), null, true)));
        for (var pattern : FallPattern.values())
            fall.then(Commands.literal(pattern.name().toLowerCase(Locale.ROOT)).executes(c -> fall(c.getSource(), pattern, false)));
        event.getDispatcher().register(Commands.literal("kvn").requires(source -> source.hasPermission(2))
                .then(spawn).then(fall).then(Commands.literal("clear").executes(c -> clear(c.getSource()))));
    }

    private static int spawn(CommandSourceStack source, Function<Level, Drone> model, Vec3 pos, float yaw) {
        var level = source.getLevel();
        var drone = model.apply(level);
        if (pos == null) {
            // Put the hull on the line of sight, far enough away to see all of it.
            var eye = source.getEntity() == null ? source.getPosition() : source.getEntity().getEyePosition();
            double middle = drone instanceof Hornet wing ? wing.variant().pivot() : drone.getBbHeight() / 2;
            pos = eye.add(Vec3.directionFromRotation(source.getRotation()).scale(4 + 2 * drone.getBbWidth()))
                    .subtract(0, middle, 0);
        }
        drone.hang(pos, yaw);
        if (!level.isLoaded(BlockPos.containing(pos)) || !drone.fits() || !level.addFreshEntity(drone)) {
            drone.discard();
            source.sendFailure(Component.translatable("kvn.target.blocked"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("kvn.target.spawned", drone.getDisplayName()), true);
        return 1;
    }

    /** With a dud the charge is sure to fail on the ground, to practise on the wreck. */
    private static int fall(CommandSourceStack source, FallPattern pattern, boolean dud) {
        var targets = new ArrayList<Hornet>();
        for (var entity : source.getLevel().getAllEntities())
            if (entity instanceof Hornet wing && wing.hanging() && !wing.shotDown()) targets.add(wing);
        for (var wing : targets) {
            if (dud) wing.setDud(true);
            wing.shootDown(pattern);
        }
        source.sendSuccess(() -> Component.translatable("kvn.target.falling", targets.size()), true);
        return targets.size();
    }

    private static int clear(CommandSourceStack source) {
        var targets = new ArrayList<Entity>();
        for (var entity : source.getLevel().getAllEntities())
            if ((entity instanceof Drone || entity instanceof GeranWreck) && entity.getTags().contains(Drone.TARGET_TAG)) targets.add(entity);
        targets.forEach(Entity::discard);
        source.sendSuccess(() -> Component.translatable("kvn.target.cleared", targets.size()), true);
        return targets.size();
    }
}
