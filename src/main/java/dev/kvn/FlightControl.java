package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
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
            ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "flight"), () -> "2", "2"::equals, "2"::equals);

    public static boolean powered(ItemStack stack) {
        return stack.is(KvnMod.CONTROLLER.get()) && stack.hasTag() && stack.getTag().contains("PoweredAt");
    }

    public static boolean linked(ItemStack stack, Drone drone) {
        return powered(stack) && stack.getTag().hasUUID("Drone") && drone.getUUID().equals(stack.getTag().getUUID("Drone"));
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
        tag.putLong("PressedAt", level.getGameTime());
    }

    public record Keys(boolean toggle, boolean channel, int forward, int left, int lift, float yaw, float pitch) {
        private Keys(FriendlyByteBuf b) {
            this(b.readBoolean(), b.readBoolean(), b.readByte(), b.readByte(), b.readByte(), b.readFloat(), b.readFloat());
        }

        private void write(FriendlyByteBuf b) {
            b.writeBoolean(toggle).writeBoolean(channel).writeByte(forward).writeByte(left).writeByte(lift)
                    .writeFloat(yaw).writeFloat(pitch);
        }

        public void send() {
            CHANNEL.sendToServer(this);
        }

        private void handle(ServerPlayer player) {
            if (player == null || !player.isAlive() || player.isSpectator()) return;
            ItemStack stack = player.getMainHandItem();
            if (!stack.is(KvnMod.CONTROLLER.get())) return;
            ServerLevel level = player.serverLevel();
            if (!toggle) {
                Drone drone = find(level, stack);
                if (drone != null) drone.steer(player, forward, left, lift, yaw, pitch);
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
                    entity -> entity instanceof Drone, 0.0f);
            Drone drone = target == null ? null : (Drone) target.getEntity();
            if (drone != null && !drone.available(player)) return;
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
            if (drone == null && tag.hasUUID("Drone") && level.getEntity(tag.getUUID("Drone")) instanceof Drone saved
                    && saved.available(player)) drone = saved;
            if (drone != null) {
                drone.connect(player);
                tag.putUUID("Drone", drone.getUUID());
                tag.putInt("DroneId", drone.getId());
            }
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
