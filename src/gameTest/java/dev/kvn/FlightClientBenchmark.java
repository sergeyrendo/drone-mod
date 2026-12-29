package dev.kvn;

import com.mojang.blaze3d.platform.InputConstants;
import dev.kvn.client.DroneInput;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import org.lwjgl.glfw.GLFW;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** Optional integrated-server measurement, excluded from the release JAR. */
@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class FlightClientBenchmark {
    private static final boolean ENABLED = Boolean.getBoolean("kvn.flight.benchmark");
    private static final boolean VOXY_FPV = Boolean.getBoolean("kvn.flight.voxyFpv");
    private static final int[] SIZES = {0, 1, 10, 25, 50, 100, 200, 1};
    private static final AtomicLong FRAMES = new AtomicLong();
    private static final ArrayList<Mavic> FLEET = new ArrayList<>();
    private static int stage, ticks, x, z;
    private static long start, frames, deadline;
    private static volatile int visible;
    private static volatile boolean telemetry, done;
    private static volatile String capture;
    private static volatile boolean checkKeys, sport;
    private static Drone fpv;
    private static volatile int targetId = -1;
    private static volatile int wingInput;
    private static Launcher rail;
    private static SkyRanger vehicle;

    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if (!ENABLED) return;
        var mc = Minecraft.getInstance();
        if (deadline == 0) deadline = System.nanoTime() + 210_000_000_000L;
        if (done || System.nanoTime() > deadline) {
            mc.stop();
            return;
        }
        if (mc.level == null || mc.player == null) return;
        if (wingInput != 0) {
            int step = wingInput;
            wingInput = 0;
            checkWingInput(mc, step);
        }
        if (targetId != -1 && mc.level.getEntity(targetId) instanceof SkyRanger sky
                && FlightControl.find(mc.level, mc.player.getMainHandItem()) instanceof Hornet wing) {
            targetId = -1;
            FlightControl.lock(wing, sky);
        }
        if (checkKeys) {
            checkKeys = false;
            KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(org.lwjgl.glfw.GLFW.GLFW_KEY_F6));
            KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(org.lwjgl.glfw.GLFW.GLFW_KEY_F7));
        }
        if (capture != null) {
            if (VOXY_FPV && (capture.equals("fpv-130.png") || capture.equals("fpv-230.png")
                    || capture.equals("fpv-290.png") || capture.equals("fpv-333.png"))) {
                Drone craft=FlightControl.find(mc.level,mc.player.getMainHandItem());
                if (craft==null || !dev.kvn.client.VoxyView.active() || mc.player.distanceTo(craft)<=32)
                    throw new AssertionError("Expected a live Voxy FPV feed beyond 32 blocks at "+capture);
                if (capture.equals("fpv-333.png") && mc.player.distanceTo(craft)<1100)
                    throw new AssertionError("Missing long-distance feed");
                System.out.println("DISTANT_FPV "+capture+" "+mc.player.distanceTo(craft));
            }
            net.minecraft.client.Screenshot.grab(mc.gameDirectory, capture, mc.getMainRenderTarget(),
                    message -> com.mojang.logging.LogUtils.getLogger().info("KVN benchmark {}", message.getString()));
            capture = null;
        }
        if (FRAMES.incrementAndGet() % 15 == 0) {
            int count = 0;
            for (var e : mc.level.entitiesForRendering()) if (e instanceof Mavic m) {
                count++;
                if (m.telemetry()[29] > 0) telemetry = true;
                if (m.telemetry()[30] == 5) sport = true;
            }
            visible = count;
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (!ENABLED || done || server.isDedicatedServer() || server.getPlayerCount() != 1
                || !server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString().equals("FlightBench")) return;
        var level = server.overworld();
        var pilot = server.getPlayerList().getPlayers().getFirst();
        if (Boolean.getBoolean("kvn.flight.wingCheck")) {
            wingCheck(pilot);
            return;
        }
        if (Boolean.getBoolean("kvn.flight.fpvCheck")) {
            fpvCheck(pilot);
            return;
        }
        if (ticks == 0 && stage == 0) {
            x = pilot.getBlockX();
            z = pilot.getBlockZ();
            for (var old : level.getAllEntities()) if (old instanceof Mavic) old.discard();
            level.setBlockAndUpdate(new BlockPos(x, 149, z), Blocks.STONE.defaultBlockState());
            pilot.teleportTo(level, x + .5, 150., z + .5, 0, 0);
            pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        if (ticks == 0) {
            FLEET.forEach(Drone::discard);
            FLEET.clear();
            for (int i = 0; i < SIZES[stage]; i++) {
                var d = KvnMod.MAVIC_ENTITY.get().create(level);
                if (d == null) throw new IllegalStateException("Mavic creation failed");
                d.setPos(x + .5 + 2 * ((i + 5) % 10 - 5), 152. + 2 * ((i / 10) % 5), z + 15. + 3 * (i / 50));
                CompoundTag save = d.saveWithoutId(new CompoundTag());
                save.putBoolean("Hovering", true);
                d.readAdditionalSaveData(save);
                level.addFreshEntity(d);
                FLEET.add(d);
            }
            if (stage == SIZES.length - 1) {
                Mavic d = FLEET.getFirst();
                var radio = new ItemStack(KvnMod.RC_PRO.get());
                StackData.update(radio, tag -> tag.putUUID("Drone", d.getUUID()));
                pilot.setItemInHand(InteractionHand.MAIN_HAND, radio);
                FlightControl.activate(pilot, radio, d);
            }
        }
        int warmup = stage == 0 ? 160 : 50;
        if (++ticks == warmup - 10 && (stage == 2 || stage == 7)) capture = "kvn-stage-" + stage + ".png";
        if (stage == 7 && ticks == warmup + 10) checkKeys = true;
        if (stage == 7 && ticks == warmup + 75) capture = "kvn-sport-hud.png";
        if (ticks == warmup) {
            start = System.nanoTime();
            frames = FRAMES.get();
        }
        if (ticks == warmup + 100) {
            double elapsed = (System.nanoTime() - start) * 1e-9;
            if (stage == 7) com.mojang.logging.LogUtils.getLogger().info(
                    "KVN benchmark F6 client SPORT={} server mode={}", sport, FLEET.getFirst().telemetry()[30]);
            com.mojang.logging.LogUtils.getLogger().info("KVN benchmark stage={} n={} tracked={} fps={} tps={} mspt={} telemetry={}",
                    stage, FLEET.size(), visible, (FRAMES.get() - frames) / elapsed, 100. / elapsed,
                    server.getAverageTickTimeNanos() / 1e6, telemetry);
            ticks = 0;
            if (++stage == SIZES.length) {
                FLEET.forEach(Drone::discard);
                done = true;
            }
        }
    }

    private static void checkWingInput(Minecraft mc, int step) {
        switch (step) {
            case 71 -> {
                KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_X));
                KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_V));
            }
            case 74 -> mc.player.setYRot(mc.player.getYRot() + 110);
            case 78 -> mc.player.setYRot(mc.player.getYRot() - 79);
            case 82, 91 -> DroneInput.wheel(new InputEvent.MouseScrollingEvent(
                    0, step == 82 ? 18 : -18, false, false, false, 0, 0));
            case 95 -> {
                mc.player.setYRot(mc.player.getYRot() - 11);
                mc.player.setXRot(mc.player.getXRot() + 3);
            }
            case 99 -> DroneInput.useRadio(new InputEvent.InteractionKeyMappingTriggered(
                    0, mc.options.keyAttack, InteractionHand.MAIN_HAND));
            case 100 -> mc.player.setYRot(mc.player.getYRot() + 14);
            case 102 -> DroneInput.wheel(new InputEvent.MouseScrollingEvent(0, 18, false, false, false, 0, 0));
            case 105 -> {
                DroneInput.wheel(new InputEvent.MouseScrollingEvent(0, -18, false, false, false, 0, 0));
                KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_V));
                KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_Z));
            }
            case 115 -> mc.player.setYRot(mc.player.getYRot() + 12);
            case 121, 125 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_X));
        }
    }

    // -PflightBench -PwingCheck: exercise real laptop input, both optical modes and the lock packet.
    private static void wingCheck(net.minecraft.server.level.ServerPlayer pilot) {
        var level = pilot.serverLevel();
        // Let route and camera tickets expire before stopping the integrated server.
        if (ticks >= 410) {
            if (++ticks == 590) done = true;
            return;
        }
        int age = ticks % 205;
        var variant = ticks < 205 ? WingVariant.LANCET : WingVariant.BULAVA;
        if (ticks == 0) {
            x = pilot.getBlockX();
            z = pilot.getBlockZ();
            level.setDayTime(1000);
            for (int i = -29; i <= 12; i++)
                for (int j = -2; j < 116; j++)
                    level.setBlockAndUpdate(new BlockPos(x+i, 179, z+j), Blocks.GRASS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(x+4, 180, z+3), Blocks.STONE.defaultBlockState());
            pilot.teleportTo(level, x+4.5, 181, z+3., 53, 10);
        }
        if (age == 10) {
            rail = KvnMod.LAUNCHER_ENTITY.get().create(level);
            rail.setPos(x+.5, 180, z+6.);
            level.addFreshEntity(rail);
            pilot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(variant.aircraftItem()));
            rail.interact(pilot, InteractionHand.MAIN_HAND);
            vehicle = KvnMod.SKYRANGER_ENTITY.get().create(level);
            vehicle.setPos(x-17., 180, z+101.);
            for (int i = -22; i <= -10; i++)
                for (int j = 95; j <= 107; j++)
                    level.setBlockAndUpdate(new BlockPos(x+i, 179, z+j), Blocks.GRASS_BLOCK.defaultBlockState());
            level.addFreshEntity(vehicle);
            pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        if (age == 60) {
            var laptop = new ItemStack(KvnMod.LAPTOP.get());
            pilot.setItemInHand(InteractionHand.MAIN_HAND, laptop);
            rail.launch(pilot, laptop);
            fpv = FlightControl.find(level, laptop);
        }
        switch (age) {
            case 71, 74, 78, 82, 91, 95, 99, 100, 102, 105, 115, 121, 125 -> wingInput = age;
        }
        if (age == 104 && ((Hornet)fpv).waypoint() != null)
            throw new IllegalStateException(variant + " turned before attack");
        if (age == 114) {
            var point = ((Hornet)fpv).waypoint();
            if (point == null || Math.abs(point.x - x) > 4)
                throw new IllegalStateException(variant + " lost marked point after panning");
        }
        if (age == 121 && (((Hornet)fpv).waypoint() != null || fpv.getYRot() < .1))
            throw new IllegalStateException(variant + " failed manual mouse turn");
        if (age == 129) targetId = vehicle.getId();
        if (age == 138 && (!(fpv instanceof Hornet wing) || wing.lockedTarget() != vehicle))
            throw new IllegalStateException(variant + " missing server lock");
        if (age == 54 || age == 77 || age == 88 || age == 94 || age == 104 || age == 113 || age == 120 || age == 138 || age == 143)
            capture = variant.id() + "-" + age + ".png";
        if (age == 190) {
            if (!fpv.isRemoved()) throw new IllegalStateException(variant + " failed to reach the vehicle");
            System.out.println("Wing check " + variant + " complete");
            targetId = -1;
            rail.discard();
            vehicle.discard();
            pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        ticks++;
    }

    // Exercise the real video feed and OSD in the disposable benchmark world.
    private static void fpvCheck(net.minecraft.server.level.ServerPlayer pilot) {
        var level = pilot.serverLevel();
        if (ticks == 0) {
            x = pilot.getBlockX();
            z = pilot.getBlockZ();
            level.setBlockAndUpdate(new BlockPos(x, 149, z), Blocks.STONE.defaultBlockState());
            pilot.teleportTo(level, x + .5, 150., z + .5, 0, 0);
            for (int i = -10; i <= 10; i++)
                for (int j = 5; j < 31; j++)
                    level.setBlockAndUpdate(new BlockPos(x+i, 149, z+j), Blocks.GRASS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(x+2, 150, z), KvnMod.FIBER_MODEM.get().defaultBlockState());
        }
        if (ticks == 25 || ticks == 170) {
            if (fpv != null) fpv.discard();
            fpv = ticks == 25 ? KvnMod.FLYING_DRONE.get().create(level) : KvnMod.SWIFT_ENTITY.get().create(level);
            if (fpv == null) throw new IllegalStateException("FPV creation failed");
            // Leave room for altitude loss while Swift stays banked at half throttle.
            fpv.setPos(x + .5, fpv instanceof Swift ? 169 : 154, z + 8.);
            if (fpv instanceof Swift) {
                var save = fpv.saveWithoutId(new CompoundTag());
                save.put("Battery", new ItemStack(KvnMod.SWIFT_BATTERY.get()).save(level.registryAccess()));
                save.put("Payload", new ItemStack(KvnMod.SWIFT_PODS.get(1).get()).save(level.registryAccess()));
                fpv.readAdditionalSaveData(save);
            }
            level.addFreshEntity(fpv);
            if (!(fpv instanceof Swift)) {
                var port = (FiberModem.Port) level.getBlockEntity(new BlockPos(x+2, 150, z));
                if (!port.connect(pilot, fpv, 5000)) throw new IllegalStateException("FPV connection failed");
            }
            var radio = new ItemStack(KvnMod.CONTROLLER.get());
            var goggles = new ItemStack(KvnMod.FPV_GOGGLES.get());
            StackData.update(radio, tag -> tag.putUUID("Drone", fpv.getUUID()));
            StackData.update(goggles, tag -> tag.putUUID("Drone", fpv.getUUID()));
            pilot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, goggles);
            pilot.setItemInHand(InteractionHand.MAIN_HAND, radio);
            FlightControl.activate(pilot, radio, fpv);
        }
        if (VOXY_FPV && (ticks==83 || ticks==206)) {
            fpv.setPos(x+.5,fpv instanceof Swift ? 169 : 154,z+68.);
        }
        if (VOXY_FPV && (ticks==245 || ticks==304)) {
            int offset=ticks==245 ? 420 : 1160;
            var pad=new BlockPos(x+offset,162,z+21);
            for (int i=-14;i<=14;i++) for (int j=-10;j<=16;j++) {
                level.setBlock(pad.offset(i,0,j),(Math.abs(i)<2 ? Blocks.DIRT_PATH : Blocks.GRASS_BLOCK).defaultBlockState(),2);
            }
            fpv.setPos(x+offset+.5,169,z+8.);
            fpv.getEntityData().set(Drone.ROTATION,new org.joml.Quaternionf());
            fpv.setDeltaMovement(0,0,0);
        }
        if (VOXY_FPV && (ticks==86 || ticks==220 || ticks==279 || ticks==322)) {
            var point=fpv.position().add(1,ticks<240 ? 3 : 0,13);
            if (ticks>240 && !DroneView.cameraSees(pilot,point,SkyBurst.VIEW_RANGE))
                throw new AssertionError("Missing remote burst");
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(pilot,new SkyBurst(ticks,SkyBurst.Kind.AIRBURST,point,
                    new net.minecraft.world.phys.Vec3(0,0,-1)));
        }
        if (VOXY_FPV && (ticks==211 || ticks==260 || ticks==315)) {
            var pad=fpv.blockPosition().offset(-5,0,14).atY(ticks==211 ? 169 : 163);
            for (int i=-2;i<=2;i++) {
                var base=pad.offset(i,-1,0);
                level.setBlockAndUpdate(base,Blocks.OAK_LOG.defaultBlockState());
                ru.player.firesystem.fire.WorldFire.get(level).igniteSurface(level,base.above(),320,(byte)0);
            }
        }
        if (ticks == 105) {
            fpv.getEntityData().set(Drone.ROTATION, new org.joml.Quaternionf().rotateX(.35f).rotateZ(.27f));
            fpv.getEntityData().set(Drone.POWER, 70);
        }
        // Briefly steer Swift, then leave both axes neutral until the next sweep.
        if (ticks >= 235 && ticks < 243) fpv.steer(pilot, 0, 0, 3f, 2f);
        // Check pitch alone, then combined pitch and bank on both sides of the sight.
        if (ticks == 300 || ticks == 330 || ticks == 360) {
            float pitch = ticks == 300 ? 20 : ticks == 330 ? 45 : -25;
            float roll = ticks == 300 ? 0 : ticks == 330 ? -32 : 35;
            fpv.getEntityData().set(Drone.ROTATION, new org.joml.Quaternionf()
                    .rotateX((float) Math.toRadians(pitch)).rotateZ((float) Math.toRadians(roll)));
        }
        if (VOXY_FPV && (ticks==272 || ticks==316))
            fpv.getEntityData().set(Drone.ROTATION,new org.joml.Quaternionf().rotateX(.65f));
        if (ticks == 95 || ticks == 130 || ticks == 230 || ticks == 245 || ticks == 255 || ticks == 290 || ticks==327
                || ticks == 303 || ticks == 333 || ticks == 363) {
            capture = "fpv-" + ticks + ".png";
            var data = fpv.telemetry();
            var up = fpv.getEntityData().get(Drone.ROTATION).transformPositiveY(new org.joml.Vector3f());
            System.out.printf(java.util.Locale.ROOT, "FPV check %d mode %.0f charge %.6f tilt %.3f%n",
                    ticks, data[30], data[27], Math.toDegrees(Math.acos(Math.clamp(up.y, -1f, 1f))));
        }
        if (++ticks == 380) {
            fpv.discard();
            pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            pilot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, ItemStack.EMPTY);
            done = true;
        }
    }
}
