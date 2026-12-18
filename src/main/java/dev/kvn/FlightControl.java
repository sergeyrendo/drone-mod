package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

public final class FlightControl {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "flight"), () -> "3", "3"::equals, "3"::equals);

    public static boolean powered(ItemStack stack) {
        return (stack.is(KvnMod.CONTROLLER.get()) || stack.is(KvnMod.FPV_GOGGLES.get()))
                && stack.hasTag() && stack.getTag().contains("PoweredAt");
    }

    public static boolean paired(ItemStack stack, Drone drone) {
        return stack.hasTag() && stack.getTag().hasUUID("Drone") && drone.getUUID().equals(stack.getTag().getUUID("Drone"));
    }

    // Creative mode keeps a copy in hand after equipping the goggles.
    public static boolean previewHand(ItemStack hand, ItemStack goggles) {
        if (!goggles.is(KvnMod.FPV_GOGGLES.get()) || !goggles.hasTag() || !goggles.getTag().hasUUID("Drone")) return false;
        return hand.isEmpty() || (hand.is(KvnMod.FPV_GOGGLES.get()) && hand.hasTag() && hand.getTag().hasUUID("Drone")
                && hand.getTag().getUUID("Drone").equals(goggles.getTag().getUUID("Drone")));
    }

    static Drone saved(ServerPlayer player, ItemStack stack) {
        return stack.hasTag() && stack.getTag().hasUUID("Drone")
                && player.serverLevel().getEntity(stack.getTag().getUUID("Drone")) instanceof Drone drone
                && drone.available(player) ? drone : null;
    }

    public static boolean linked(ItemStack stack, Drone drone) {
        return powered(stack) && paired(stack, drone);
    }

    public static Drone find(Level level, ItemStack stack) {
        if (!powered(stack)) return null;
        Entity entity = level.getEntity(stack.getTag().getInt("DroneId"));
        return entity instanceof Drone drone && linked(stack, drone) ? drone : null;
    }

    static void stop(ItemStack stack, Level level) {
        CompoundTag tag = stack.getOrCreateTag();
        tag.remove("PoweredAt");
        tag.remove("Screen");
        tag.remove("DroneId");
        if (stack.is(KvnMod.CONTROLLER.get())) tag.putLong("PressedAt", level.getGameTime());
    }

    public record Keys(boolean toggle, boolean channel, int power, int yaw, float pitch, float roll) {
        private Keys(FriendlyByteBuf b) {
            this(b.readBoolean(), b.readBoolean(), b.readByte(), b.readByte(), b.readFloat(), b.readFloat());
        }

        private void write(FriendlyByteBuf b) {
            b.writeBoolean(toggle).writeBoolean(channel).writeByte(power).writeByte(yaw)
                    .writeFloat(pitch).writeFloat(roll);
        }

        public void send() {
            CHANNEL.sendToServer(this);
        }

        private void handle(ServerPlayer player) {
            if (player == null || !player.isAlive() || player.isSpectator()) return;
            ItemStack stack = player.getMainHandItem();
            ItemStack goggles = player.getItemBySlot(EquipmentSlot.HEAD);
            if (toggle && previewHand(stack, goggles)) {
                FpvGoggles.togglePreview(player, goggles);
                return;
            }
            if (!stack.is(KvnMod.CONTROLLER.get())) return;
            ServerLevel level = player.serverLevel();
            if (!toggle) {
                Drone drone = find(level, stack);
                if (drone != null) drone.steer(player, power, yaw, pitch, roll);
                return;
            }

            CompoundTag tag = stack.getOrCreateTag();
            if (powered(stack)) {
                if (channel) tag.putInt("Screen", (tag.getInt("Screen") + 1) % 4);
                else stop(stack, level);
                return;
            }

            HitResult hit = player.pick(player.getBlockReach(), 1, false);
            var eye = player.getEyePosition();
            var end = hit.getLocation();
            var target = ProjectileUtil.getEntityHitResult(level, player, eye, end,
                    player.getBoundingBox().expandTowards(end.subtract(eye)).inflate(0.5),
                    entity -> entity instanceof Drone, 0.15f);
            Drone drone = target == null ? null : (Drone) target.getEntity();
            if (drone != null && !drone.available(player)) {
                player.displayClientMessage(Component.translatable("kvn.link.failed"), true);
                return;
            }
            if (drone == null && hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult block) {
                BlockPos pos = block.getBlockPos();
                if (level.getBlockState(pos).is(KvnMod.DRONE.get()) && player.mayBuild()
                        && level.mayInteract(player, pos)) {
                    drone = KvnMod.FLYING_DRONE.get().create(level);
                    if (drone == null) return;
                    drone.place(player, net.minecraft.world.phys.Vec3.atBottomCenterOf(pos));
                    if (!level.addFreshEntity(drone)) return;
                    if (!level.removeBlock(pos, false)) {
                        drone.discard();
                        return;
                    }
                }
            }
            if (!channel && drone == null) {
                drone = saved(player, stack);
                if (!tag.hasUUID("Drone") && goggles.is(KvnMod.FPV_GOGGLES.get())) drone = saved(player, goggles);
            }
            if (drone == null) {
                player.displayClientMessage(Component.translatable("kvn.link.failed"), true);
                return;
            }
            tag.putUUID("Drone", drone.getUUID());
            player.displayClientMessage(Component.translatable(channel ? "kvn.link.paired" : "kvn.link.active"), true);
            if (channel) return;
            drone.connect(player);
            if (goggles.is(KvnMod.FPV_GOGGLES.get()) && !paired(goggles, drone)) {
                player.displayClientMessage(Component.translatable("kvn.goggles.mismatch"), true);
            }
            tag.putInt("DroneId", drone.getId());
            tag.putLong("PoweredAt", level.getGameTime());
            tag.putLong("PressedAt", level.getGameTime());
        }
    }

    static void register() {
        CHANNEL.messageBuilder(Keys.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Keys::write).decoder(Keys::new)
                .consumerMainThread((keys, ctx) -> keys.handle(ctx.get().getSender())).add();
    }
}
