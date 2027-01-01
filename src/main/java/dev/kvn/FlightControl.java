package dev.kvn;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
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
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class FlightControl {
    private static final Type<Instruments> INSTRUMENTS = payload("instruments");
    private static final Type<Keys> KEYS = payload("keys");
    private static final Type<StartWing> START_WING = payload("start_wing");
    public record StartWing(int id) implements CustomPacketPayload {
        @Override public Type<StartWing> type() { return START_WING; }
        public void send() { PacketDistributor.sendToServer(this); }

        void handle(ServerPlayer player) {
            if (!player.isAlive() || player.isSpectator()) return;
            var laptop = VideoDevice.controls(player);
            if (laptop.is(KvnMod.LAPTOP.get()) && find(player.serverLevel(), laptop) instanceof Hornet craft
                    && craft.getId() == id) craft.ignite(player);
        }
    }
    public record LensPose(int id, int angles) implements CustomPacketPayload {
        public static final Type<LensPose> TYPE = payload("lens_pose");
        @Override public Type<LensPose> type() { return TYPE; }

        void handle(ServerPlayer player) {
            if (!player.isAlive() || player.isSpectator()) return;
            var laptop = VideoDevice.controls(player);
            if (laptop.is(KvnMod.LAPTOP.get()) && find(player.serverLevel(), laptop) instanceof Hornet craft
                    && craft.getId() == id) craft.setOptics(player, angles);
        }
    }
    private static final Type<Crew> CREW = payload("crew");
    private static final Type<Window> WINDOW = payload("window");
    public record DistantView(boolean enabled) implements CustomPacketPayload {
        public static final Type<DistantView> TYPE=payload("distant_view");
        @Override public Type<DistantView> type() { return TYPE; }
    }
    private static final Type<Designation> DESIGNATION = payload("designation");
    static final Type<Chipa.Action> CHIPA = payload("chipa");
    static final Type<Chuyka.Tuning> TUNING = payload("tuning");
    static final Type<Chuyka.Reading> READING = payload("reading");
    static final Type<Igla.Fire> IGLA = payload("igla");
    static final Type<SkyRadar.Sweep> SWEEP = payload("sweep");
    static final Type<SkyBurst> SKY_BURST = payload("sky_burst");
    static final Type<GrenadeBurst> GRENADE_BURST = payload("grenade_burst");
    static final Type<HornetBurst> HORNET_BURST = payload("hornet_burst");
    static final Type<GroundBurst> GROUND_BURST = payload("ground_burst");
    static final Type<FlightNoise.Engine> ENGINE = payload("flight_noise");
    static final Type<FlightNoise.Report> REPORT = payload("distant_blast");
    private static final Type<IglaFlash> IGLA_FLASH = payload("igla_flash");

    // A destroyed wing already sent its own breakup and sound. Add only the missile particles.
    private record IglaFlash(Vec3 point) implements CustomPacketPayload {
        @Override public Type<IglaFlash> type() { return IGLA_FLASH; }
    }

    static void iglaFlash(ServerLevel level,Vec3 point) {
        var flash=new IglaFlash(point);
        for (var player:level.players())
            if ((player.distanceToSqr(point)<=96*96 || DroneView.sees(player,point))
                    && supports(player,IGLA_FLASH))
                PacketDistributor.sendToPlayer(player,flash);
    }

    static boolean supports(ServerPlayer player,Type<?> type) {
        // A local server-side player can have a listener without a Netty channel.
        return player.connection!=null && player.connection.getConnection().isConnected()
                && net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(player.connection,type.id());
    }

    private static <T extends CustomPacketPayload> Type<T> payload(String name) {
        return new Type<>(ResourceLocation.fromNamespaceAndPath(KvnMod.ID, name));
    }

    public static boolean powered(ItemStack stack) {
        return (Handheld.isRadio(stack) || stack.is(KvnMod.FPV_GOGGLES.get()))
                && StackData.contains(stack, "PoweredAt");
    }

    public static boolean paired(ItemStack stack, Drone drone) {
        var tag = StackData.read(stack);
        return tag.hasUUID("Drone") && drone.getUUID().equals(tag.getUUID("Drone"));
    }

    // Creative mode keeps a copy in hand after equipping the goggles.
    public static boolean previewHand(ItemStack hand, ItemStack goggles) {
        if (!goggles.is(KvnMod.FPV_GOGGLES.get())) return false;
        var worn = StackData.read(goggles);
        if (!worn.hasUUID("Drone")) return false;
        if (hand.isEmpty()) return true;
        if (!hand.is(KvnMod.FPV_GOGGLES.get())) return false;
        var held = StackData.read(hand);
        return held.hasUUID("Drone") && held.getUUID("Drone").equals(worn.getUUID("Drone"));
    }

    static Drone saved(ServerPlayer player, ItemStack stack) {
        var tag = StackData.read(stack);
        return tag.hasUUID("Drone")
                && player.serverLevel().getEntity(tag.getUUID("Drone")) instanceof Drone drone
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
        int id = StackData.read(stack).getInt("DroneId");
        Entity entity = level.getEntity(id);
        if (entity == null && level instanceof ServerLevel server) entity = DroneView.inTransit(server, id);
        return entity instanceof Drone drone && linked(stack, drone) ? drone : null;
    }

    public static boolean lost(ItemStack stack) {
        return StackData.contains(stack, "LostAt");
    }

    static void crashed(ServerLevel level, Drone drone) {
        for (var player : level.players()) {
            for (var receiver : java.util.List.of(player.getMainHandItem(), player.getItemBySlot(EquipmentSlot.HEAD))) {
                if (linked(receiver, drone)) StackData.update(receiver, tag -> tag.putLong("LostAt", level.getGameTime()));
            }
        }
    }

    static void stop(ItemStack stack, Level level) {
        StackData.update(stack, tag -> {
            if (stack.is(KvnMod.LAPTOP.get()) && tag.contains("PoweredAt")) {
                // Reverse from the current hinge angle if the pilot cancels during opening.
                tag.putInt("OpenTicks", (int)Math.min(Hornet.START_TICKS, level.getGameTime()-tag.getLong("PoweredAt")));
            }
            tag.remove("LostAt");
            tag.remove("PoweredAt");
            tag.remove("Screen");
            tag.remove("DroneId");
            if (Handheld.isRadio(stack)) tag.putLong("PressedAt", level.getGameTime());
        });
    }

    public record Keys(boolean toggle, boolean channel, int power, int yaw, float pitch, float roll, int lift, boolean drop,
                       int mode, float throttleStick, float yawStick, float pitchStick, float rollStick,
                       float deadzone, float expo, float ratePitch, float rateYaw, float rateRoll)
            implements CustomPacketPayload {
        @Override public Type<Keys> type() { return KEYS; }

        public Keys(boolean toggle, boolean channel, int power, int yaw, float pitch, float roll, int lift, boolean drop) {
            this(toggle, channel, power, yaw, pitch, roll, lift, drop, 0, -2, 0, 0, 0, 0, 0, 1, 1, 1);
        }

        boolean analog() { return throttleStick >= -1; }

        private boolean valid() {
            return Math.abs(power) <= 1 && Math.abs(yaw) <= 1 && Math.abs(lift) <= 1
                    && Math.abs(pitch) <= 720 && Math.abs(roll) <= 720 && mode >= 0 && mode <= 5
                    && (throttleStick == -2 || Math.abs(throttleStick) <= 1)
                    && Math.abs(yawStick) <= 1 && Math.abs(pitchStick) <= 1 && Math.abs(rollStick) <= 1
                    && deadzone >= 0 && deadzone <= .4f && expo >= 0 && expo <= .95f
                    && ratePitch >= .1f && ratePitch <= 2 && rateYaw >= .1f && rateYaw <= 2
                    && rateRoll >= .1f && rateRoll <= 2;
        }

        private static float axis(FriendlyByteBuf b) { return b.readShort() / 10000f; }
        private void axis(FriendlyByteBuf b, float value) { b.writeShort(Math.round(value * 10000)); }

        Keys(FriendlyByteBuf b) {
            this(b.readBoolean(), b.readBoolean(), b.readByte(), b.readByte(), b.readFloat(), b.readFloat(), b.readByte(), b.readBoolean(),
                    b.readByte(), axis(b), axis(b), axis(b), axis(b), axis(b), axis(b), axis(b), axis(b), axis(b));
        }

        void write(FriendlyByteBuf b) {
            b.writeBoolean(toggle).writeBoolean(channel).writeByte(power).writeByte(yaw)
                    .writeFloat(pitch).writeFloat(roll).writeByte(lift).writeBoolean(drop).writeByte(mode);
            axis(b, throttleStick); axis(b, yawStick); axis(b, pitchStick); axis(b, rollStick);
            axis(b, deadzone); axis(b, expo); axis(b, ratePitch); axis(b, rateYaw); axis(b, rateRoll);
        }

        public void send() {
            PacketDistributor.sendToServer(this);
        }

        void handle(ServerPlayer player) {
            if (!valid() || player == null || !player.isAlive() || player.isSpectator()) return;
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
                if (drone != null && drone.controlledBy(player)) drone.controls(this);
                if (drone instanceof Mavic craft) craft.input(player, this);
                else if (drone != null) drone.steer(player, power, yaw, pitch, roll);
                return;
            }

            if (powered(stack)) {
                if (channel && stack.is(KvnMod.CONTROLLER.get()) && !lost(stack))
                    StackData.update(stack, tag -> tag.putInt("Screen", (tag.getInt("Screen") + 1) % 4));
                else stop(stack, level);
                return;
            }

            HitResult hit = player.pick(player.blockInteractionRange(), 1, false);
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
                if (!StackData.read(stack).hasUUID("Drone") && goggles.is(KvnMod.FPV_GOGGLES.get())) drone = saved(player, goggles);
                if (drone == null && DroneView.wake(player, stack)) return;
            }
            if (drone == null || !compatible(stack, drone)) {
                player.displayClientMessage(Component.translatable("kvn.link.failed"), true);
                return;
            }
            var droneId = drone.getUUID();
            StackData.update(stack, tag -> tag.putUUID("Drone", droneId));
            if (channel) {
                DroneView.remember(player, drone);
                player.displayClientMessage(Component.translatable("kvn.link.paired"), true);
                return;
            }
            activate(player, stack, drone);
        }
    }

    static void activate(ServerPlayer player, ItemStack stack, Drone drone) {
        if (!drone.checkSignal(player)) return;
        var goggles = player.getItemBySlot(EquipmentSlot.HEAD);
        player.displayClientMessage(Component.translatable("kvn.link.active"), true);
        drone.connect(player);
        if (!(drone instanceof Hornet) && goggles.is(KvnMod.FPV_GOGGLES.get()) && !paired(goggles, drone)) {
            player.displayClientMessage(Component.translatable("kvn.goggles.mismatch"), true);
        }
        StackData.update(stack, tag -> {
            if (stack.is(KvnMod.LAPTOP.get())) tag.remove("OpenTicks");
            tag.putInt("DroneId", drone.getId());
            tag.putLong("PoweredAt", player.level().getGameTime());
            tag.putLong("PressedAt", player.level().getGameTime());
        });
    }

    static void broadcast(ServerLevel level, GrenadeBurst burst) {
        var pos = burst.center();
        int radius=burst.iglaImpact() ? 96 : SkyBurst.VIEW_RANGE;
        FlightNoise.Report audio=null;
        for (var player : level.players()) {
            if (player.distanceToSqr(pos) <= radius * radius || DroneView.cameraSees(player,pos,radius)
                    || burst.iglaImpact() && DroneView.distant(player,pos)) {
                PacketDistributor.sendToPlayer(player, burst);
            } else {
                if (audio==null) {
                    var type=FlightNoise.Blast.of(burst);
                    if (burst.iglaImpact() && !level.noCollision(new net.minecraft.world.phys.AABB(pos,pos).inflate(.45)))
                        type=FlightNoise.Blast.DROP;
                    float scale=burst.impact()==null ? burst.kind().particleSize()/Grenade.Kind.OFSP_25.particleSize() : 1;
                    audio=new FlightNoise.Report(pos,type,scale);
                }
                audio.send(player);
            }
        }
    }

    static void broadcast(ServerLevel level, SkyRanger sky, SkyBurst burst) {
        final int radius = SkyBurst.VIEW_RANGE;
        for (var player : level.players()) {
            if (player.getVehicle()==sky || player.distanceToSqr(burst.point())<=radius*radius
                    || DroneView.cameraSees(player,burst.point(),radius)) {
                PacketDistributor.sendToPlayer(player, burst);
            }
        }
    }

    private record Window(ChunkPos center) implements CustomPacketPayload {
        @Override public Type<Window> type() { return WINDOW; }
    }

    private record Designation(int id, int target, Vec3 point) implements CustomPacketPayload {
        @Override public Type<Designation> type() { return DESIGNATION; }

        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(id).writeVarInt(target);
            if (target == -1) buf.writeDouble(point.x).writeDouble(point.y).writeDouble(point.z);
        }

        static Designation read(FriendlyByteBuf buf) {
            int id = buf.readVarInt(), target = buf.readVarInt();
            return new Designation(id, target, target == -1
                    ? new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()) : Vec3.ZERO);
        }

        void handle(ServerPlayer player) {
            if (player != null && player.isAlive() && !player.isSpectator()
                    && find(player.level(), VideoDevice.controls(player)) instanceof Hornet hornet && hornet.getId() == id) {
                if (target == -1) hornet.designate(player, point);
                else if (player.level().getEntity(target) instanceof SkyRanger sky) hornet.lock(player, sky);
            }
        }
    }

    public static void designate(Hornet hornet, Vec3 point) {
        PacketDistributor.sendToServer(new Designation(hornet.getId(), -1, point));
    }

    public static void lock(Hornet hornet, SkyRanger sky) {
        PacketDistributor.sendToServer(new Designation(hornet.getId(), sky.getId(), Vec3.ZERO));
    }

    static void window(ServerPlayer player, ChunkPos center) {
        PacketDistributor.sendToPlayer(player, new Window(center));
    }

    static void sweep(ServerPlayer player, SkyRadar.Sweep report) {
        PacketDistributor.sendToPlayer(player, report);
    }

    static void reading(ServerPlayer player, Chuyka.Reading reading) {
        PacketDistributor.sendToPlayer(player, reading);
    }

    public static void tune(Chuyka.Tuning action) { PacketDistributor.sendToServer(action); }

    public record Crew(int seat, int throttle, int steer, boolean action, boolean reload,
                       boolean hatch, boolean radar, boolean lock, int selection, boolean interior, boolean belt,
                       boolean missile,boolean parking) implements CustomPacketPayload {
        public Crew(int seat,int throttle,int steer,boolean action,boolean reload,boolean hatch,
                    boolean radar,boolean lock,int selection,boolean interior,boolean belt) {
            this(seat,throttle,steer,action,reload,hatch,radar,lock,selection,interior,belt,false,false);
        }

        @Override public Type<Crew> type() { return CREW; }

        public void send() { PacketDistributor.sendToServer(this); }

        private void handle(ServerPlayer player) {
            if (player != null && player.getVehicle() instanceof SkyRanger sky) sky.controls(player, this);
        }
    }

    public static void chipa(Chipa.Action action) { PacketDistributor.sendToServer(action); }

    // Only the active pilot needs full precision rates and motor feedback.
    // Other observers use tracked body rotation and packed rotor phases.
    private record Instruments(int id, float[] values) implements CustomPacketPayload {
        @Override public Type<Instruments> type() { return INSTRUMENTS; }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(id);
            for (float value : values) buf.writeFloat(value);
        }

        private static Instruments read(FriendlyByteBuf buf) {
            int id = buf.readVarInt();
            float[] values = new float[33];
            for (int i = 0; i < values.length; i++) values[i] = buf.readFloat();
            return new Instruments(id, values);
        }
    }

    static void instruments(ServerPlayer pilot, Drone drone) {
        if (pilot.connection == null) return;
        float[] values = new float[33];
        for (int i = 0; i < 31; i++) values[i] = (float)drone.telemetry()[i];
        values[31] = (float)drone.telemetry()[60];
        values[32] = (float)drone.telemetry()[61];
        PacketDistributor.sendToPlayer(pilot, new Instruments(drone.getId(), values));
    }

    static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("32");
        registrar.playToServer(START_WING, StreamCodec.of((buf, message) -> buf.writeVarInt(message.id()),
                buf -> new StartWing(buf.readVarInt())), (message, ctx) -> message.handle((ServerPlayer)ctx.player()));
        registrar.optional().playToServer(LensPose.TYPE, StreamCodec.of(
                (buf, msg) -> { buf.writeVarInt(msg.id()); buf.writeInt(msg.angles()); },
                buf -> new LensPose(buf.readVarInt(), buf.readInt())), (message, ctx) -> message.handle((ServerPlayer)ctx.player()));
        registrar.optional().playToClient(TerrainUpdate.TYPE,StreamCodec.ofMember(TerrainUpdate::write,TerrainUpdate::read),
                (section,ctx)->dev.kvn.client.VoxyTerrain.receive(section));
        registrar.optional().playToClient(IGLA_FLASH,StreamCodec.of(
                (buf,flash)->buf.writeVec3(flash.point()),buf->new IglaFlash(buf.readVec3())),
                (flash,ctx)->dev.kvn.client.GrenadeParticles.iglaFlash(flash.point()));
        registrar.optional().playToClient(ENGINE,StreamCodec.ofMember(FlightNoise.Engine::write,FlightNoise.Engine::read),
                (sample,ctx)->dev.kvn.client.DroneAudio.receive(sample));
        registrar.optional().playToClient(REPORT,StreamCodec.ofMember(FlightNoise.Report::write,FlightNoise.Report::read),
                (report,ctx)->dev.kvn.client.DroneAudio.receive(report));
        registrar.optional().playToClient(GROUND_BURST,StreamCodec.ofMember(GroundBurst::write,GroundBurst::read),
                (burst,ctx)->dev.kvn.client.SkyParticles.ground(burst));
        registrar.optional().playToServer(DistantView.TYPE, StreamCodec.of(
                (buf,view)->buf.writeBoolean(view.enabled()),buf->new DistantView(buf.readBoolean())),
                (view,ctx)->DroneView.distantView((ServerPlayer)ctx.player(),view.enabled()));
        registrar.playToClient(HORNET_BURST, StreamCodec.ofMember(HornetBurst::write, HornetBurst::read),
                (burst, ctx) -> dev.kvn.client.HornetDebris.play(burst));
        registrar.playToClient(INSTRUMENTS, StreamCodec.ofMember(Instruments::write, Instruments::read), (packet, ctx) -> {
            if (ctx.player().level().getEntity(packet.id()) instanceof Drone drone) drone.receive(packet.values());
        });
        registrar.playToServer(KEYS, StreamCodec.ofMember(Keys::write, Keys::new),
                (keys, ctx) -> keys.handle((ServerPlayer) ctx.player()));
        registrar.playToServer(CREW, StreamCodec.of(
                (buf, c) -> buf.writeByte(c.seat).writeByte(c.throttle).writeByte(c.steer)
                        .writeBoolean(c.action).writeBoolean(c.reload).writeBoolean(c.hatch)
                        .writeBoolean(c.radar).writeBoolean(c.lock).writeInt(c.selection).writeBoolean(c.interior).writeBoolean(c.belt)
                        .writeBoolean(c.missile).writeBoolean(c.parking),
                buf -> new Crew(buf.readByte(), buf.readByte(), buf.readByte(), buf.readBoolean(), buf.readBoolean(),
                        buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readInt(), buf.readBoolean(), buf.readBoolean(),
                        buf.readBoolean(),buf.readBoolean())),
                (crew, ctx) -> crew.handle((ServerPlayer) ctx.player()));
        registrar.playToServer(DESIGNATION, StreamCodec.ofMember(Designation::write, Designation::read),
                (d, ctx) -> d.handle((ServerPlayer) ctx.player()));
        registrar.playToServer(IGLA, StreamCodec.of(
                (buf, fire) -> buf.writeVarInt(fire.targetId()), buf -> new Igla.Fire(buf.readVarInt())),
                (fire, ctx) -> fire.handle((ServerPlayer) ctx.player()));
        registrar.playToServer(CHIPA, StreamCodec.of(
                (buf, action) -> buf.writeEnum(action), buf -> buf.readEnum(Chipa.Action.class)),
                (action, ctx) -> Chipa.handle((ServerPlayer) ctx.player(), action));
        registrar.playToServer(TUNING, StreamCodec.of(
                (buf, action) -> buf.writeEnum(action), buf -> buf.readEnum(Chuyka.Tuning.class)),
                (action, ctx) -> DroneView.tune((ServerPlayer) ctx.player(), action));

        registrar.playToClient(WINDOW, StreamCodec.of(
                (buf, window) -> buf.writeNullable(window.center(), FriendlyByteBuf::writeChunkPos),
                buf -> new Window(buf.readNullable(FriendlyByteBuf::readChunkPos))),
                (window, ctx) -> dev.kvn.client.Display.window(window.center()));
        registrar.playToClient(READING, StreamCodec.ofMember(Chuyka.Reading::write, Chuyka.Reading::read),
                (reading, ctx) -> dev.kvn.client.ChuykaModel.receive(reading));
        registrar.playToClient(SWEEP, StreamCodec.ofMember(SkyRadar.Sweep::write, SkyRadar.Sweep::read),
                (sweep, ctx) -> dev.kvn.client.SkyRangerClient.sweep(sweep));
        registrar.playToClient(SKY_BURST, StreamCodec.ofMember(SkyBurst::write, SkyBurst::read),
                (burst, ctx) -> dev.kvn.client.SkyParticles.play(burst));
        registrar.playToClient(GRENADE_BURST, StreamCodec.ofMember(GrenadeBurst::write, GrenadeBurst::read),
                (burst, ctx) -> dev.kvn.client.GrenadeParticles.play(burst));
    }

    public static void fireIgla(int targetId) {
        PacketDistributor.sendToServer(new Igla.Fire(targetId));
    }
}
