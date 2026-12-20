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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class FlightControl {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
<<<<<<< Updated upstream
            ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "flight"), () -> "14", "14"::equals, "14"::equals);
=======
            ResourceLocation.fromNamespaceAndPath(KvnMod.ID, "flight"), () -> "15", "15"::equals, "15"::equals);
>>>>>>> Stashed changes

    public static boolean powered(ItemStack stack) {
        return (Handheld.isRadio(stack) || stack.is(KvnMod.FPV_GOGGLES.get()))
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
                && compatible(stack, drone) && drone.available(player) ? drone : null;
    }

    static boolean compatible(ItemStack stack, Drone drone) {
        if (drone instanceof Hornet) return stack.is(KvnMod.LAPTOP.get());
        return stack.is(KvnMod.FPV_GOGGLES.get())
                || stack.is(drone instanceof Mavic ? KvnMod.RC_PRO.get() : KvnMod.CONTROLLER.get());
    }

    public static boolean linked(ItemStack stack, Drone drone) {
        return powered(stack) && paired(stack, drone) && compatible(stack, drone);
    }

    public static Drone find(Level level, ItemStack stack) {
        if (!powered(stack) || lost(stack)) return null;
        int id = stack.getTag().getInt("DroneId");
        Entity entity = level.getEntity(id);
        if (entity == null && level instanceof ServerLevel server) entity = DroneView.inTransit(server, id);
        return entity instanceof Drone drone && linked(stack, drone) ? drone : null;
    }

    public static boolean lost(ItemStack stack) {
        return stack.hasTag() && stack.getTag().contains("LostAt");
    }

    static void crashed(ServerLevel level, Drone drone) {
        for (var player : level.players()) {
            for (var receiver : java.util.List.of(player.getMainHandItem(), player.getItemBySlot(EquipmentSlot.HEAD))) {
                if (linked(receiver, drone)) receiver.getOrCreateTag().putLong("LostAt",level.getGameTime());
            }
        }
    }

    static void stop(ItemStack stack, Level level) {
        CompoundTag tag = stack.getOrCreateTag();
        if (stack.is(KvnMod.LAPTOP.get()) && powered(stack)) {
            // Reverse from the current hinge angle if the pilot cancels during opening.
            tag.putInt("OpenTicks", (int)Math.min(Hornet.START_TICKS, level.getGameTime()-tag.getLong("PoweredAt")));
        }
        tag.remove("LostAt");
        tag.remove("PoweredAt");
        tag.remove("Screen");
        tag.remove("DroneId");
        if (Handheld.isRadio(stack)) tag.putLong("PressedAt", level.getGameTime());
    }

    public record Keys(boolean toggle, boolean channel, int power, int yaw, float pitch, float roll, int lift, boolean drop) {
        private Keys(FriendlyByteBuf b) {
            this(b.readBoolean(), b.readBoolean(), b.readByte(), b.readByte(), b.readFloat(), b.readFloat(), b.readByte(), b.readBoolean());
        }

        private void write(FriendlyByteBuf b) {
            b.writeBoolean(toggle).writeBoolean(channel).writeByte(power).writeByte(yaw)
                    .writeFloat(pitch).writeFloat(roll).writeByte(lift).writeBoolean(drop);
        }

        public void send() {
            CHANNEL.sendToServer(this);
        }

        private void handle(ServerPlayer player) {
            if (player == null || !player.isAlive() || player.isSpectator()) return;
            ItemStack stack = VideoDevice.controls(player);
            ItemStack goggles = player.getItemBySlot(EquipmentSlot.HEAD);
            if (previewHand(stack, goggles)) {
                if (toggle) FpvGoggles.togglePreview(player, goggles);
                else if (find(player.level(), goggles) instanceof Mavic craft && craft.canService(player)
                        && craft.available(player)) craft.look(pitch, roll);
                return;
            }
            if (!Handheld.isRadio(stack)) return;
            boolean mavic = stack.is(KvnMod.RC_PRO.get());
            ServerLevel level = player.serverLevel();
            if (!toggle) {
                Drone drone = find(level, stack);
                if (drone instanceof Mavic craft) craft.input(player, this);
                else if (drone != null) drone.steer(player, power, yaw, pitch, roll);
                return;
            }

            CompoundTag tag = stack.getOrCreateTag();
            if (powered(stack)) {
                if (channel && stack.is(KvnMod.CONTROLLER.get()) && !lost(stack)) tag.putInt("Screen", (tag.getInt("Screen") + 1) % 4);
                else stop(stack, level);
                return;
            }

            HitResult hit = player.pick(player.getBlockReach(), 1, false);
            if (stack.is(KvnMod.LAPTOP.get())) {
                var frame = Launcher.pick(player, hit.getLocation());
                if (frame != null && frame.loaded()) {
                    frame.launch(player, stack);
                } else if (saved(player, stack) instanceof Hornet hornet) {
                    activate(player, stack, hornet);
                } else if (!DroneView.wake(player, stack)) {
                    player.displayClientMessage(Component.translatable("kvn.hornet.unavailable"), true);
                }
                return;
            }
            var target = Airframe.pick(player, 1);
            Drone drone = target == null ? null : target.drone();
            if (drone != null && !drone.available(player)) {
                player.displayClientMessage(Component.translatable("kvn.link.failed"), true);
                return;
            }
            if (!mavic && drone == null && hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult block) {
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
                if (drone == null && DroneView.wake(player, stack)) return;
            }
            if (drone == null || !compatible(stack, drone)) {
                player.displayClientMessage(Component.translatable("kvn.link.failed"), true);
                return;
            }
            tag.putUUID("Drone", drone.getUUID());
            if (channel) {
                DroneView.remember(player, drone);
                player.displayClientMessage(Component.translatable("kvn.link.paired"), true);
                return;
            }
            activate(player, stack, drone);
        }
    }

    static void activate(ServerPlayer player, ItemStack stack, Drone drone) {
        var tag = stack.getOrCreateTag();
        if (stack.is(KvnMod.LAPTOP.get())) tag.remove("OpenTicks");
        var goggles = player.getItemBySlot(EquipmentSlot.HEAD);
        player.displayClientMessage(Component.translatable("kvn.link.active"), true);
        drone.connect(player);
        if (!(drone instanceof Hornet) && goggles.is(KvnMod.FPV_GOGGLES.get()) && !paired(goggles, drone)) {
            player.displayClientMessage(Component.translatable("kvn.goggles.mismatch"), true);
        }
        tag.putInt("DroneId", drone.getId());
        tag.putLong("PoweredAt", player.level().getGameTime());
        tag.putLong("PressedAt", player.level().getGameTime());
    }

    static void broadcast(ServerLevel level, GrenadeBurst burst) {
        var pos = burst.center();
        for (var player : level.players()) {
            if (player.distanceToSqr(pos) <= 96 * 96 || DroneView.sees(player, pos)) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), burst);
            }
        }
    }

    static void broadcast(ServerLevel level, SkyRanger sky, SkyBurst burst) {
        for (var player : level.players()) {
            if (player.getVehicle()==sky || player.distanceToSqr(burst.point())<=208*208
                    || DroneView.sees(player,burst.point())) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),burst);
            }
        }
    }

    private record Window(ChunkPos center) {}

    private record Designation(int id, Vec3 point) {
        void handle(ServerPlayer player) {
            if (player != null && player.isAlive() && !player.isSpectator()
                    && find(player.level(), VideoDevice.controls(player)) instanceof Hornet hornet && hornet.getId() == id) {
                hornet.designate(player, point);
            }
        }
    }

    public static void designate(Hornet hornet, Vec3 point) {
        CHANNEL.sendToServer(new Designation(hornet.getId(), point));
    }

    static void window(ServerPlayer player, ChunkPos center) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Window(center));
    }

    static void sweep(ServerPlayer player, SkyRadar.Sweep report) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),report);
    }

    static void reading(ServerPlayer player, Chuyka.Reading reading) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), reading);
    }

    public static void tune(Chuyka.Tuning action) { CHANNEL.sendToServer(action); }

    public record Crew(int seat, int throttle, int steer, boolean action, boolean reload,
                       boolean hatch, boolean radar, boolean lock, int selection) {
        public void send() { CHANNEL.sendToServer(this); }

        private void handle(ServerPlayer player) {
            if (player != null && player.getVehicle() instanceof SkyRanger sky) sky.controls(player, this);
        }
    }

    public static void chipa(Chipa.Action action) { CHANNEL.sendToServer(action); }

    static void register() {
<<<<<<< Updated upstream
        CHANNEL.messageBuilder(SkyBurst.class, 7, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SkyBurst::write).decoder(SkyBurst::read)
                .consumerMainThread((burst,ctx) -> dev.kvn.client.SkyParticles.play(burst)).add();
=======
        CHANNEL.messageBuilder(Chipa.Action.class, 9, NetworkDirection.PLAY_TO_SERVER)
                .encoder((action, buf) -> buf.writeEnum(action)).decoder(buf -> buf.readEnum(Chipa.Action.class))
                .consumerMainThread((action, ctx) -> Chipa.handle(ctx.get().getSender(), action)).add();
        CHANNEL.messageBuilder(Chuyka.Reading.class, 7, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Chuyka.Reading::write).decoder(Chuyka.Reading::read)
                .consumerMainThread((reading, ctx) -> dev.kvn.client.ChuykaModel.receive(reading)).add();
        CHANNEL.messageBuilder(Chuyka.Tuning.class, 8, NetworkDirection.PLAY_TO_SERVER)
                .encoder((action, buf) -> buf.writeEnum(action)).decoder(buf -> buf.readEnum(Chuyka.Tuning.class))
                .consumerMainThread((action, ctx) -> DroneView.tune(ctx.get().getSender(), action)).add();
>>>>>>> Stashed changes
        CHANNEL.messageBuilder(SkyRadar.Sweep.class, 6, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SkyRadar.Sweep::write).decoder(SkyRadar.Sweep::read)
                .consumerMainThread((sweep, ctx) -> dev.kvn.client.SkyRangerClient.sweep(sweep)).add();
        CHANNEL.messageBuilder(Crew.class, 5, NetworkDirection.PLAY_TO_SERVER)
                .encoder((c, buf) -> buf.writeByte(c.seat).writeByte(c.throttle).writeByte(c.steer)
                        .writeBoolean(c.action).writeBoolean(c.reload).writeBoolean(c.hatch)
                        .writeBoolean(c.radar).writeBoolean(c.lock).writeInt(c.selection))
                .decoder(buf -> new Crew(buf.readByte(), buf.readByte(), buf.readByte(), buf.readBoolean(), buf.readBoolean(),
                        buf.readBoolean(), buf.readBoolean(), buf.readBoolean(),buf.readInt()))
                .consumerMainThread((crew, ctx) -> crew.handle(ctx.get().getSender())).add();
        CHANNEL.messageBuilder(Designation.class, 4, NetworkDirection.PLAY_TO_SERVER)
                .encoder((d, buf) -> buf.writeVarInt(d.id).writeDouble(d.point.x).writeDouble(d.point.y).writeDouble(d.point.z))
                .decoder(buf -> new Designation(buf.readVarInt(), new Vec3(buf.readDouble(),buf.readDouble(),buf.readDouble())))
                .consumerMainThread((d, ctx) -> d.handle(ctx.get().getSender())).add();
        CHANNEL.messageBuilder(Window.class, 3, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((window, buf) -> buf.writeNullable(window.center(), FriendlyByteBuf::writeChunkPos))
                .decoder(buf -> new Window(buf.readNullable(FriendlyByteBuf::readChunkPos)))
                .consumerMainThread((window, ctx) -> dev.kvn.client.Display.window(window.center())).add();
        CHANNEL.messageBuilder(Keys.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Keys::write).decoder(Keys::new)
                .consumerMainThread((keys, ctx) -> keys.handle(ctx.get().getSender())).add();
        CHANNEL.messageBuilder(GrenadeBurst.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(GrenadeBurst::write).decoder(GrenadeBurst::read)
                .consumerMainThread((burst, ctx) -> dev.kvn.client.GrenadeParticles.play(burst)).add();
        CHANNEL.messageBuilder(Igla.Fire.class, 2, NetworkDirection.PLAY_TO_SERVER)
                .encoder((fire, buf) -> buf.writeVarInt(fire.targetId()))
                .decoder(buf -> new Igla.Fire(buf.readVarInt()))
                .consumerMainThread((fire, ctx) -> fire.handle(ctx.get().getSender())).add();
    }

    public static void fireIgla(int targetId) {
        CHANNEL.sendToServer(new Igla.Fire(targetId));
    }
}
