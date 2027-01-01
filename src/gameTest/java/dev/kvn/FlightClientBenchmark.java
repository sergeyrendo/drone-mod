package dev.kvn;

import net.minecraft.world.phys.Vec3;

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
    private static final boolean FIBER = Boolean.getBoolean("kvn.flight.fiberCheck");
    private static final boolean WING = Boolean.getBoolean("kvn.flight.wingCheck");
    private static final boolean FAR = Boolean.getBoolean("kvn.flight.farCheck");
    private static final boolean GERAN_FAR = Boolean.getBoolean("kvn.flight.geranFar");
    private static final boolean STREAM = Boolean.getBoolean("kvn.flight.streamCheck");
    private static final boolean TERRAIN = Boolean.getBoolean("kvn.flight.terrainCheck");
    private static final boolean STAIRS = Boolean.getBoolean("kvn.flight.stairCheck");
    private static final boolean BOOST = Boolean.getBoolean("kvn.flight.wingBoost");
    private static final boolean DARTS = Boolean.getBoolean("kvn.flight.dartsCheck");
    private static final boolean MODELS = BOOST || DARTS || Boolean.getBoolean("kvn.flight.wingModels");
    private static final int MODEL_TICKS = DARTS ? 166 : BOOST ? 183 : 120;
    private static final WingVariant[] IMPORTED = java.util.EnumSet.range(BOOST ? WingVariant.GERAN_2_WHITE : WingVariant.DARTS_WHITE,
            DARTS ? WingVariant.MOLNIYA_1_LITE : WingVariant.GERAN_4).toArray(WingVariant[]::new);
    private static final boolean RAIL = Boolean.getBoolean("kvn.flight.railCheck");
    private static double maxTravel;
    private static int stationaryFrames;
    private static volatile boolean cycleView, startMotor;
    private static Vec3 closedPos, closedPoint, closedVelocity;
    private static int closedPower;
    private static long coveredSince;
    private static int coveredFrames;
    private static volatile Vec3 jetPiece;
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
    private static int sideCheckStart;
    private static volatile boolean cableViewReady;
    private static volatile boolean laptopReady;
    private static volatile boolean stopping;
    private static int drainTicks;
    private static Launcher rail;
    private static SkyRanger vehicle;

    private static int boosterStarts;
    @SubscribeEvent public static void starter(net.neoforged.neoforge.event.PlayLevelSoundEvent.AtPosition e) {
        if (BOOST && !e.getLevel().isClientSide() && e.getSound()!=null
                && e.getSound().value()==KvnMod.GERAN_BOOSTER.near().get()) {
            boosterStarts++;
            System.out.println("BOOSTER SOUND "+boosterStarts+" at "+e.getPosition());
        }
    }

    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if (!ENABLED) return;
        var mc = Minecraft.getInstance();
        if (deadline == 0) deadline = System.nanoTime() + 210_000_000_000L;
        if (done) {
            mc.stop();
            return;
        }
        if (System.nanoTime() > deadline && !stopping) {
            fail(new AssertionError("FlightBench timed out"));
            if (mc.level == null || mc.player == null) mc.stop();
        }
        if (stopping) return;
        try {
            if (BOOST && dev.kvn.client.Display.coveredByLaptop(mc.levelRenderer)) {
                if (coveredFrames++==0) coveredSince=System.nanoTime();
            } else if (coveredFrames>0) {
                System.out.printf(java.util.Locale.ROOT,"M3T HUD frames=%d rate=%.1f%n",coveredFrames,
                        coveredFrames*1e9/(System.nanoTime()-coveredSince));
                coveredFrames=0;
            }
            checkFrame(mc);
        } catch (AssertionError | RuntimeException e) {
            fail(e);
        }
    }

    // A failed frame must not tear down the integrated server with the remote
    // camera still holding chunk tickets. Report the failure to Gradle after exit.
    private static synchronized void fail(Throwable failure) {
        if (stopping) return;
        com.mojang.logging.LogUtils.getLogger().error("FlightBench failed, releasing the test flight",failure);
        try {
            java.nio.file.Files.writeString(java.nio.file.Path.of("flight-failure.txt"),failure.toString());
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot save FlightBench failure", e);
        }
        stopping = true;
    }

    // Check the actual GUI models, including separate_transforms and handheld items.
    @SubscribeEvent
    public static void icons(net.neoforged.neoforge.client.event.RenderGuiEvent.Post event) {
        if (!ENABLED || !WING || !MODELS || ticks < 10 || ticks > 18) return;
        var gui = event.getGuiGraphics();
        var items = net.minecraft.core.registries.BuiltInRegistries.ITEM;
        int index = 0, x = gui.guiWidth()/2 - 90, y = gui.guiHeight()/2 - 66;
        gui.fill(x-2,y-2,x+182,y+122,0xff262935);
        for (var key : items.keySet().stream().filter(k -> k.getNamespace().equals(KvnMod.ID)).sorted().toList()) {
            int u = x+index%9*20, v = y+index/9*20;
            gui.fill(u+1,v+1,u+19,v+19,0xff929397);
            gui.renderItem(new ItemStack(items.get(key)),u+2,v+2);
            index++;
        }
    }

    private static void checkFrame(Minecraft mc) {
        if (mc.level == null || mc.player == null) return;
        // Let synthetic input run while FlightBench is in the background.
        // This only changes the test client's input flag, not desktop focus.
        if (WING) {
            if (mc.screen==null && mc.getOverlay()==null) laptopReady=true;
            if (RAIL || STAIRS) mc.options.hideGui=true;
            if (MODELS) {
                int age = ticks % MODEL_TICKS;
                mc.options.hideGui = (age < 25 || !DARTS && age >= 70 && !(BOOST && age>=148)) && (ticks < 10 || ticks > 18);
                mc.options.fov().set(age < 25 || age >= 70 && age <= 85 ? 47 : 70);
            }
            if (BOOST && ticks>=IMPORTED.length*MODEL_TICKS) {
                mc.options.hideGui=true;
                mc.options.fov().set(64);
            }
            if (STAIRS) mc.options.fov().set(ticks<99 ? 70 : 30);
            if (!mc.isWindowActive()) mc.setWindowActive(true);
            // Keep real mouse motion out of the scripted camera movements.
            if (mc.mouseHandler.isMouseGrabbed()) mc.mouseHandler.releaseMouse();
            if (rail!=null && fpv!=null && mc.level.getEntity(rail.getId()) instanceof Launcher frame
                    && mc.level.getEntity(fpv.getId()) instanceof Hornet craft && craft.awaitingStart()) {
                var expected=new org.joml.Quaternionf().rotationY((float)Math.toRadians(-frame.getYRot()))
                        .rotateX((float)Math.toRadians(craft.variant().pitch()));
                var point=frame.position().add(craft.variant().mount().yRot((float)Math.toRadians(-frame.getYRot())))
                        .subtract(0,craft.variant().pivot(),0);
                float partial=mc.getTimer().getGameTimeDeltaPartialTick(false);
                if (!frame.displays(craft) || Math.abs(expected.dot(craft.orientation(partial)))<.999999f
                        || point.distanceToSqr(craft.getPosition(partial))>1e-6 || frame.slide(partial)!=0)
                    throw new AssertionError("Movement before Y at "+craft.tickCount+" "+craft.variant()
                            +" shown="+frame.displays(craft)+" turn="+Math.abs(expected.dot(craft.orientation(partial)))
                            +" offset="+point.subtract(craft.getPosition(partial))+" slide="+frame.slide(partial));
                stationaryFrames++;
            }
        }
        if (FIBER) {
            mc.options.hideGui=true;
            if (dev.kvn.client.VoxyView.loaded(mc.level,129,193) && (!VOXY_FPV || dev.kvn.client.VoxyView.active()))
                cableViewReady=true;
        }
        if (wingInput != 0) {
            int step = wingInput;
            wingInput = 0;
            checkWingInput(mc, step);
        }
        if (checkKeys) {
            checkKeys = false;
            KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(org.lwjgl.glfw.GLFW.GLFW_KEY_F6));
            KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(org.lwjgl.glfw.GLFW.GLFW_KEY_F7));
        }
        if (cycleView) {
            cycleView=false;
            KeyMapping.click(mc.options.keyTogglePerspective.getKey());
        }
        if (startMotor) {
            startMotor=false;
            if (WING && !FAR) {
                if (stationaryFrames<2) throw new AssertionError("No stationary frames before Y");
                System.out.println("STATIONARY before Y "+stationaryFrames+" frames");
                stationaryFrames=0;
            }
            long window = mc.getWindow().getWindow();
            int scan = GLFW.glfwGetKeyScancode(GLFW.GLFW_KEY_Y);
            mc.keyboardHandler.keyPress(window, GLFW.GLFW_KEY_Y, scan, GLFW.GLFW_PRESS, 0);
            mc.keyboardHandler.keyPress(window, GLFW.GLFW_KEY_Y, scan, GLFW.GLFW_RELEASE, 0);
            if (BOOST) {
                // Simulate another binding draining the Minecraft queue on this same frame.
                for (var binding : mc.options.keyMappings)
                    if (binding.matches(GLFW.GLFW_KEY_Y, scan)) while (binding.consumeClick()) {}
            }
            System.out.println("Y START "+FlightControl.find(mc.level,mc.player.getMainHandItem())+" screen "+mc.screen);
        }
        if (STREAM && mc.level != null && mc.player != null) dev.kvn.client.StreamCheck.frame(mc, ticks);
        if (STREAM && streaming != streamed) {
            streamed = streaming;
            dev.kvn.client.StreamCheck.sample(mc, streamed);
        }
        if (capture != null) {
            if (capture.equals("ir-geran_2_white.png")) dev.kvn.client.LaptopCheck.checkPanels(mc);
            if (capture.equals("geran-fragments.png")) jetPiece=dev.kvn.client.LaptopCheck.checkJetFragment(mc);
            if (DARTS && (capture.startsWith("fpv-") || capture.startsWith("align-") ||
                    capture.startsWith("air-") || capture.startsWith("onboard-") || capture.startsWith("inspect-"))) {
                dev.kvn.client.LaptopCheck.fpv(mc, capture);
            }
            if (capture.startsWith("follow-")) {
                if (!mc.options.getCameraType().isFirstPerson())
                    throw new AssertionError("F5 moved the operator's own camera");
                var craft=FlightControl.find(mc.level, mc.player.getMainHandItem());
                System.out.println("CHASE "+capture+" eye "+dev.kvn.client.Display.fireEye(mc)+" craft "+(craft==null ? null : craft.position()));
                if (craft == null || dev.kvn.client.Display.fireEye(mc).distanceTo(craft.position())>11)
                    throw new AssertionError("Missing drone camera at "+capture);
            }
            if (RAIL && capture.startsWith("launch-")) {
                var frame = (Launcher)mc.level.getEntity(rail.getId());
                double travel = frame.slide(mc.getTimer().getGameTimeDeltaPartialTick(false));
                maxTravel=Math.max(travel,maxTravel);
                System.out.println("RAIL "+capture+" "+travel);
                if (capture.equals("launch-114.png") && (maxTravel<2.25 || travel!=0))
                    throw new AssertionError("Carriage did not move and reset");
            }
            if (FIBER) dev.kvn.client.FiberCheck.inspect(mc,capture,fpv.getId());
            if (WING && capture.equals("reel.png")) {
                dev.kvn.client.FiberCheck.inspect(mc,"fiber-port.png",fpv.getId());
                if (VOXY_FPV) dev.kvn.client.FiberCheck.overlay(mc);
            }
            if (WING && (capture.endsWith("-104.png") || capture.endsWith("-132.png")))
                dev.kvn.client.LaptopCheck.inspect(mc,capture.endsWith("-132.png") ? targetId : -1);
            if (WING && capture.endsWith("-120.png")) dev.kvn.client.LaptopCheck.cancelled(mc);
            if (FAR && capture.startsWith("far-lock")) dev.kvn.client.LaptopCheck.distant(mc,VOXY_FPV);
            if (VOXY_FPV && (capture.equals("fpv-130.png") || capture.equals("fpv-230.png")
                    || capture.equals("fpv-290.png") || capture.equals("fpv-333.png"))) {
                Drone craft=FlightControl.find(mc.level,mc.player.getMainHandItem());
                if (craft==null || !dev.kvn.client.VoxyView.active() || mc.player.distanceTo(craft)<=32)
                    throw new AssertionError("Expected a live Voxy FPV feed beyond 32 blocks at "+capture);
                if (capture.equals("fpv-333.png") && mc.player.distanceTo(craft)<2900)
                    throw new AssertionError("Missing long-distance feed");
                System.out.println("DISTANT_FPV "+capture+" "+mc.player.distanceTo(craft));
            }
            net.minecraft.client.Screenshot.grab(mc.gameDirectory, capture, mc.getMainRenderTarget(),
                    message -> com.mojang.logging.LogUtils.getLogger().info("KVN benchmark {}", message.getString()));
            if (TERRAIN && capture.startsWith("wall-")) dev.kvn.client.LaptopCheck.wall(mc,capture);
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
        if (stopping) {
            if (drainTicks++ == 0) {
                pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                pilot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, ItemStack.EMPTY);
                if (fpv != null && !fpv.isRemoved()) {
                    if (FIBER && VOXY_FPV && ticks >= 338 && ticks < 400)
                        level.setChunkForced(fpv.chunkPosition().x,fpv.chunkPosition().z,false);
                    fpv.discard();
                }
                if (rail != null) rail.discard();
                if (vehicle != null) vehicle.discard();
                FLEET.forEach(Drone::discard);
            }
            // Drain pending terrain writes while generation can still run on
            // the server executor, before the integrated server stops ticking.
            if (WING && drainTicks == 140) level.getChunkSource().save(true);
            if (drainTicks >= 180) {
                System.out.println("FlightBench released camera and flight tickets");
                done=true;
            }
            return;
        }
        try {
            runScenario(pilot);
        } catch (AssertionError | RuntimeException e) {
            fail(e);
        }
    }

    private static void runScenario(net.minecraft.server.level.ServerPlayer pilot) {
        var level = pilot.serverLevel();
        var server = level.getServer();
        if (FIBER) {
            fiberCheck(pilot);
            return;
        }
        if (WING) {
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
        if (BOOST && step>=301) {
            switch (step) {
                case 301 -> {
                    mc.player.setXRot(mc.player.getXRot()+5);
                    mc.player.setYRot(mc.player.getYRot()-4);
                }
                case 302 -> {
                    mc.options.keyAttack.setDown(true);
                    DroneInput.useRadio(new InputEvent.InteractionKeyMappingTriggered(0,mc.options.keyAttack,InteractionHand.MAIN_HAND));
                }
                case 303 -> {
                    mc.player.setYRot(mc.player.getYRot()+4);
                    mc.player.setXRot(mc.player.getXRot()+2);
                }
                case 304 -> mc.options.keyAttack.setDown(false);
                case 305 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_Z));
                case 306 -> mc.options.keyUp.setDown(true);
                case 307 -> mc.options.keyUp.setDown(false);
                case 308 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_X));
                case 309 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_R));
                // The mouse turns a Geran. Holding A or D meanwhile must not change anything.
                case 310 -> {
                    mc.player.setYRot(mc.player.getYRot()+24);
                    mc.options.keyLeft.setDown(true);
                }
                case 311 -> mc.options.keyLeft.setDown(false);
                case 312 -> mc.player.setXRot(mc.player.getXRot()-12);
                case 313 -> {
                    mc.player.setYRot(mc.player.getYRot()-24);
                    mc.options.keyRight.setDown(true);
                }
                case 314 -> mc.options.keyRight.setDown(false);
                case 315 -> mc.options.keyDown.setDown(true);
                case 316 -> mc.options.keyDown.setDown(false);
                case 317 -> {
                    dev.kvn.client.LaptopCheck.checkGeranLook(mc,false);
                    KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_X));
                }
                case 318 -> dev.kvn.client.LaptopCheck.checkGeranLook(mc,true);
                case 319 -> mc.player.setYRot(mc.player.getYRot()+7);
                case 320 -> mc.player.setYRot(mc.player.getYRot()-12);
                case 321 -> dev.kvn.client.LaptopCheck.tapGeran(mc);
            }
            return;
        }
        if (GERAN_FAR) {
            switch (step) {
                case 401 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_X));
                case 402 -> dev.kvn.client.LaptopCheck.aimGeran(mc,new Vec3(36,205,448));
                case 403 -> dev.kvn.client.LaptopCheck.mouse(mc,GLFW.GLFW_PRESS);
                case 404 -> {
                    mc.player.setYRot(mc.player.getYRot()+5);
                    mc.player.setXRot(mc.player.getXRot()+3);
                }
                case 405 -> dev.kvn.client.LaptopCheck.mouse(mc,GLFW.GLFW_RELEASE);
                case 406 -> dev.kvn.client.LaptopCheck.farBox(mc);
            }
            return;
        }
        if (DARTS) {
            switch (step) {
                case 95 -> {
                    mc.player.setYRot(mc.player.getYRot()+10);
                    mc.player.setXRot(mc.player.getXRot()+3);
                }
                case 111 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_F6));
                case 130, 140 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_C));
                case 147, 155 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_X));
            }
            return;
        }
        if (step==12 || step==16) {
            mc.getEntityRenderDispatcher().setRenderHitBoxes(step==12);
            return;
        }
        if (step==15 || step==48) {
            mc.options.setCameraType(step==15 ? net.minecraft.client.CameraType.THIRD_PERSON_FRONT
                    : net.minecraft.client.CameraType.FIRST_PERSON);
            return;
        }
        var aircraft = (Hornet)FlightControl.find(mc.level,mc.player.getMainHandItem());
        int thermal = aircraft.hasObservationCamera() ? GLFW.GLFW_KEY_R : GLFW.GLFW_KEY_V;
        switch (step) {
            case 71 -> {
                KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_X));
                KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(thermal));
            }
            case 74 -> mc.player.setYRot(mc.player.getYRot() + 18);
            case 78 -> {
                if (aircraft.hasObservationCamera()) dev.kvn.client.LaptopCheck.pointer(mc);
                mc.player.setYRot(mc.player.getYRot() - 18);
            }
            case 82, 91 -> DroneInput.wheel(new InputEvent.MouseScrollingEvent(
                    0, step == 82 ? 18 : -18, false, false, false, 0, 0));
            case 95 -> {
                // Leave room to cancel the dive at the increased flight speed.
                if (aircraft.hasObservationCamera())
                    dev.kvn.client.LaptopCheck.ground(mc,(float)Math.toDegrees(Math.atan2(aircraft.lens(1).y-180,110)));
                else {
                    mc.player.setYRot(mc.player.getYRot() - 4);
                    mc.player.setXRot(mc.player.getXRot() + 5);
                }
            }
            case 99,129,174 -> DroneInput.useRadio(new InputEvent.InteractionKeyMappingTriggered(
                    0, mc.options.keyAttack, InteractionHand.MAIN_HAND));
            case 100, 137 -> mc.player.setYRot(mc.player.getYRot() + 14);
            case 102 -> DroneInput.wheel(new InputEvent.MouseScrollingEvent(0, 18, false, false, false, 0, 0));
            case 105 -> {
                DroneInput.wheel(new InputEvent.MouseScrollingEvent(0, -18, false, false, false, 0, 0));
                KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(thermal));
                KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_Z));
            }
            case 121 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_X));
            case 123,125,127 -> dev.kvn.client.LaptopCheck.hover(mc,targetId);
            case 139 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(thermal));
            case 115,134 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_Z));
            case 140,200 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_X));
            case 148 -> dev.kvn.client.LaptopCheck.ground(mc,0);
            case 149 -> dev.kvn.client.LaptopCheck.down(mc,19);
            case 160 -> DroneInput.wheel(new InputEvent.MouseScrollingEvent(0, 10, false, false, false, 0, 0));
            case 183 -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_Z));
            case 204 -> dev.kvn.client.LaptopCheck.lookLeft(mc,74);
            case 220 -> dev.kvn.client.LaptopCheck.centre(mc);
            case 224 -> dev.kvn.client.LaptopCheck.sideClick(mc);
            case 227 -> mc.player.setYRot(mc.player.getYRot()-54);
            case 230,234,238,244 -> dev.kvn.client.LaptopCheck.edgeClick(mc,aircraft,step==244);
            case 240 -> mc.player.setYRot(mc.player.getYRot()+108);
        }
    }

    // -PflightBench -PwingCheck: exercise real laptop input, both optical modes and the lock packet.
    private static void wreckCheck(net.minecraft.server.level.ServerPlayer pilot, int age) {
        var level = pilot.serverLevel();
        if (age == 0) {
            level.setDayTime(3000);
            pilot.teleportTo(level,x+1.,187,z+23.,0,48);
            for (int i=0;i<IMPORTED.length;i++) {
                var wing=IMPORTED[i].aircraftType().create(level);
                wing.setPos(x+1+(i-1)*5.6,183,z+31);
                level.addFreshEntity(wing);
                wing.intercept(wing.position().add(1,.4,-1),OrientedBox.Part.ARM,4);
                if (wing.isRemoved() || !wing.downed()) throw new AssertionError("Quiet crash failed");
                fpv=wing;
            }
        }
        if (age==58) {
            if (!fpv.isRemoved() || fpv.getY()>182) throw new AssertionError("No crash "+fpv.position());
            capture="geran-wrecks.png";
        }
        if (age==64) pilot.teleportTo(level,x+8.8,183,z+26.,26,40);
        if (age==78) capture="geran-wreck-detail.png";
        if (age==90) {
            pilot.teleportTo(level,x,190,z+47.,0,57);
            var wing=WingVariant.GERAN_4.aircraftType().create(level);
            wing.setPos(x,183,z+55);
            level.addFreshEntity(wing);
            var payload=new Airframe(wing,1).boxes().stream().filter(b -> b.part==OrientedBox.Part.POD).findFirst().orElseThrow();
            wing.intercept(payload.center,payload.part,2);
            if (!wing.isRemoved()) throw new AssertionError("Missing payload detonation");
        }
        if (age==175) capture="geran-fragments.png";
        if (age==177) {
            if (jetPiece==null) return;
            var eye=jetPiece.add(1.75,1.35,-1.45);
            pilot.teleportTo(level,eye.x,eye.y-pilot.getEyeHeight(),eye.z,50.36f,30.7f);
        }
        if (age==190) capture="geran-jet-debris.png";
        if (age>=193 && capture==null) stopping=true;
        ticks++;
    }

    private static void wingCheck(net.minecraft.server.level.ServerPlayer pilot) {
        var level = pilot.serverLevel();
        if (ticks==9 && !laptopReady) return;
        if (Boolean.getBoolean("kvn.flight.seamCheck")) {
            seamCheck(pilot);
            return;
        }
        if (STREAM) {
            streamCheck(pilot);
            return;
        }
        if (STAIRS) {
            stairCheck(pilot);
            return;
        }
        if (FAR) {
            farCheck(pilot);
            return;
        }
        if (BOOST && ticks >= IMPORTED.length * MODEL_TICKS) {
            wreckCheck(pilot,ticks - IMPORTED.length * MODEL_TICKS);
            return;
        }
        if (ticks >= (MODELS ? IMPORTED.length * MODEL_TICKS : 615) || (ticks == 102 && Boolean.getBoolean("kvn.flight.stopCheck"))) {
            stopping = true;
            return;
        }
        int age = ticks % (MODELS ? MODEL_TICKS : 205);
        var variant = MODELS ? IMPORTED[ticks / MODEL_TICKS] : ticks < 205 ? WingVariant.LANCET : ticks < 410 ? WingVariant.BULAVA : WingVariant.HORNET;
        if (ticks == 0) {
            x = 32;
            z = MODELS ? 70 : 48;
            level.setDayTime(BOOST ? 11000 : 1000);
            for (int i = -29; i <= 12; i++)
                for (int j = MODELS ? -15 : -2; j < 148; j++)
                    level.setBlockAndUpdate(new BlockPos(x+i, 179, z+j), Blocks.GRASS_BLOCK.defaultBlockState());
            if (!MODELS) level.setBlockAndUpdate(new BlockPos(x+4, 180, z+3), Blocks.STONE.defaultBlockState());
            if (RAIL) pilot.teleportTo(level,x+5.5,180,z+6.,90,1);
            else pilot.teleportTo(level, x+4.5, 181, z+3., 53, 10);
        }
        if (age == 10) {
            var pad = new net.minecraft.world.phys.AABB(x-30,175,z-5,x+15,195,z+148);
            for (var old:level.getEntitiesOfClass(SkyRanger.class,pad)) old.discard();
            for (var old:level.getEntitiesOfClass(Hornet.class,pad)) old.discard();
            for (var old:level.getEntitiesOfClass(Launcher.class,pad)) old.discard();
            rail = variant.rail().launcherType().create(level);
            if (MODELS) {
                pilot.getAbilities().flying = true;
                pilot.onUpdateAbilities();
                if (variant.geran()) pilot.teleportTo(level, x+9., 187, z+11., 121, 33);
                else if (DARTS && variant == WingVariant.MOLNIYA_1_LITE) {
                    var tail = new net.minecraft.world.phys.Vec3(0, .16, -1.19)
                            .xRot((float)-Math.toRadians(variant.pitch()));
                    var eye = variant.mount().add(tail).add(x+.5+.85, 180+.29, z+6.+.53);
                    pilot.teleportTo(level, eye.x, eye.y-pilot.getEyeHeight(), eye.z, 122, 16);
                } else pilot.teleportTo(level, x+3.25, 183, z+8.6, 137, 39);
            }
            if (RAIL) rail.setYRot(180);
            rail.setPos(x+.5, 180, z+6.);
            level.addFreshEntity(rail);
            pilot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(variant.aircraftItem()));
            rail.interact(pilot, InteractionHand.MAIN_HAND);
            if (!MODELS) {
                vehicle = variant == WingVariant.BULAVA ? KvnMod.PANTSIR_ENTITY.get().create(level)
                        : KvnMod.SKYRANGER_ENTITY.get().create(level);
                int vehicleZ = variant == WingVariant.HORNET || RAIL ? 89 : 121;
                vehicle.setPos(x-11., 180, z+vehicleZ);
                for (int i = -18; i <= -4; i++)
                    for (int j = vehicleZ-7; j <= vehicleZ+7; j++)
                        level.setBlockAndUpdate(new BlockPos(x+i, 179, z+j), Blocks.GRASS_BLOCK.defaultBlockState());
                if (!level.addFreshEntity(vehicle)) throw new AssertionError("Test vehicle missing");
            }
            pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        if (MODELS) {
            if (ticks == 15) capture = "inventory-icons.png";
            if (ticks == 16 && capture != null) return;
            if (age == 21) capture = "mounted-" + variant.id() + ".png";
            if (age == 22 && capture != null) return;
            if (age == 23) {
                if (BOOST) {
                    var center = rail.position().add(variant.mount());
                    float pitch = (float)Math.toDegrees(Math.atan2(180 + pilot.getEyeHeight() - center.y, 3.75));
                    if (variant == WingVariant.GERAN_4)
                        pilot.teleportTo(level,x+.5+3.75*Math.sin(Math.PI/3),180.8,center.z-1.875,60,3);
                    else pilot.teleportTo(level, x+4.25, 180, center.z, 90, pitch);
                }
                else pilot.teleportTo(level, x+4.8, 180, z+6., 90, 0);
            }
        } else if (!RAIL) {
            // The first model may take several server ticks to upload. Wait
            // for a rendered frame before taking and retiring the debug view.
            if (age==12 || age==16) wingInput=age;
            if (age==13 && wingInput!=0 || age==15 && capture!=null) return;
            if (age==14) capture="obb-"+variant.id()+".png";
        }
        // Equip offline first. Starting the feed must not restart the lid animation.
        if (age==(RAIL ? 11 : 16) && variant==WingVariant.LANCET)
            pilot.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(KvnMod.LAPTOP.get()));
        if (variant==WingVariant.LANCET && (age==18 || age==21 || age==25 || age==30 || age==36))
            capture="fieldbook-"+age+".png";
        if (variant==WingVariant.BULAVA && !RAIL) {
            if (age==15 || age==48) wingInput=age;
            if (age==30 || age==36 || age==43) capture="fieldbook-front-"+age+".png";
        }
        if (age == 25) {
            var laptop = pilot.getMainHandItem();
            if (!laptop.is(KvnMod.LAPTOP.get())) {
                laptop=new ItemStack(KvnMod.LAPTOP.get());
                pilot.setItemInHand(InteractionHand.MAIN_HAND,laptop);
            }
            if (BOOST) {
                // Use the same pick ray and laptop toggle as a right click.
                new FlightControl.Keys(true, false, 0, 0, 0, 0, 0, false).handle(pilot);
            } else rail.launch(pilot, laptop);
            fpv = FlightControl.find(level, laptop);
            if (fpv == null) throw new AssertionError("No link to " + variant + " loaded=" + rail.loaded());
        }
        if (age==59) {
            if (!(fpv instanceof Hornet h) || !h.awaitingStart() || h.power()!=0 || h.telemetry()[12]!=0)
                throw new AssertionError("Invalid state before Y " + variant + " entity=" + fpv
                        + " power=" + fpv.power() + " rpm=" + fpv.telemetry()[12] + " removed=" + fpv.isRemoved());
            startMotor=true;
        }
        if (age==76 && (((Hornet)fpv).awaitingStart()
                || (variant.geran() ? fpv.telemetry()[12]!=0 : fpv.telemetry()[12]<500)))
            throw new AssertionError("Y failed to start the motor");
        if (MODELS) {
            if (BOOST && age == 35) {
                // The laptop keeps the operator's original look angles after linking.
                if (variant == WingVariant.GERAN_4) pilot.teleportTo(level,x+4.1,180.35,z+1.8,60,3);
                else pilot.teleportTo(level, x+8., 180, z+5.75, 90, -15);
            }
            if (BOOST && variant == WingVariant.GERAN_4 && age == 73) capture = "ignition-geran_4.png";
            if (age == 49) capture = "camera-" + variant.id() + ".png";
            if (age == 77) capture = "spool-" + variant.id() + ".png";
            if (BOOST && age==50) wingInput=308;
            if (BOOST && age==52) wingInput=309;
            if (BOOST && age==54) wingInput=301;
            if (BOOST && age==60) {
                if (!(fpv instanceof Hornet h) || h.optics(1).angle() < .005f)
                    throw new AssertionError("Missing replicated camera pose "+variant);
                wingInput=317;
            }
            if (BOOST && age==101 && fpv instanceof Hornet plane) {
                var pose=plane.modelPose(1);
                var at=plane.position().add(0,variant.pivot(),0).add(pose.offset());
                var arrow=net.minecraft.world.entity.EntityType.ARROW.create(level);
                arrow.setPos(at.add(OrientedBox.rotate(pose.rotation(),new Vec3(1.12,.70,-.94))));
                arrow.setDeltaMovement(OrientedBox.rotate(pose.rotation(),new Vec3(0,-1.4,0)));
                if (!plane.hurt(level.damageSources().arrow(arrow,pilot),9) || plane.holes().length!=4)
                    throw new AssertionError("Missing projectile hole "+variant);
                arrow.discard();
            }
            if (BOOST && age==106) capture="puncture-"+variant.id()+".png";
            if (BOOST && age==57) capture="ir-"+variant.id()+".png";
            if (BOOST && age==61) wingInput=309;
            if (BOOST && variant!=WingVariant.GERAN_4) {
                if (age==109) wingInput=variant==WingVariant.GERAN_2_WHITE ? 310 : 313;
                if (age==116) {
                    float angle=((Hornet)fpv).aileronAngle(1);
                    if (angle*(variant==WingVariant.GERAN_2_WHITE ? 1 : -1)<.065)
                        throw new AssertionError("No differential travel "+variant+" "+angle);
                    System.out.println("BANK "+variant+" travel="+angle+" heading="+fpv.getYRot());
                }
                if (age==119) wingInput=variant==WingVariant.GERAN_2_WHITE ? 311 : 314;
                if (age==124) wingInput=312;
                if (age==127) {
                    float pitch=((Hornet)fpv).elevonAngle(1);
                    System.out.println("ELEVONS "+variant+" pitch="+pitch);
                    if (Math.abs(pitch)<.01) throw new AssertionError("No common travel "+variant);
                }
                if (age==131) wingInput=315;
                if (age==137) wingInput=316;
                if (age==151) {
                    var plane=(Hornet)fpv;
                    if (plane.power()>=65 || Math.abs(plane.elevonAngle(1))>.03
                            || Math.abs(plane.aileronAngle(1))>.05)
                        throw new AssertionError("Throttle or return to neutral failed "+variant+" power="+plane.power()
                                +" pitch="+plane.elevonAngle(1)+" bank="+plane.aileronAngle(1));
                    // Twelve degrees of mouse travel. The aircraft must have come round to the view.
                    float turned=plane.getYRot()*(variant==WingVariant.GERAN_2_WHITE ? 1 : -1);
                    System.out.println("GERAN_TURN_OK "+variant+" "+turned);
                    if (turned<8 || turned>14) throw new AssertionError("Did not follow the mouse "+variant+" "+turned);
                    capture="acro-"+variant.id()+".png";
                }
                if (age==154) wingInput=309;
                if (age==160) capture="thermal-"+variant.id()+".png";
                if (age==163) wingInput=309;
            }
            if (BOOST && variant==WingVariant.GERAN_4) {
                switch (age) {
                    case 104 -> {
                        level.setDayTime(18000);
                        wingInput=306;
                    }
                    case 142 -> capture="geran-4-hot.png";
                    case 110 -> wingInput=310;
                    case 116 -> {
                        if (((Hornet)fpv).aileronAngle(1)<.06)
                            throw new AssertionError("No jet roll input");
                    }
                    case 118 -> wingInput=311;
                    case 135 -> wingInput=307;
                    case 147 -> wingInput=309;
                    case 148 -> wingInput=308;
                    case 150 -> wingInput=301;
                    case 153 -> wingInput=302;
                    case 155 -> wingInput=303;
                    case 152 -> capture="geran-4-thermal.png";
                    case 154 -> wingInput=309;
                    case 157 -> capture="geran-4-hud.png";
                    case 159 -> wingInput=304;
                    case 162 -> wingInput=305;
                    case 164 -> capture="geran-4-mark.png";
                    case 165 -> wingInput=318;
                    case 166 -> wingInput=319;
                    case 167, 172 -> wingInput=321;
                    case 170, 174 -> {
                        var point=((Hornet)fpv).waypoint();
                        var expected=dev.kvn.client.LaptopCheck.marked;
                        if (point==null || expected==null || point.distanceTo(expected)>.01)
                            throw new AssertionError("Repeat click mismatch "+point+" expected "+expected);
                        System.out.println("GERAN_RETARGET_OK "+age+" "+point);
                        if (age==170) wingInput=320;
                    }
                }
            }
            if (BOOST) {
                if (age == 83 || age == 85 || age == 87 || age == 89 || age == 91 || age == 93 || age == 95 || age == 116 || age == 128
                        || age == 133 || age == 135 || age == 137 || age == 140)
                    capture = "boost-" + variant.id() + "-" + age + ".png";
                if (age == 100 || age == 142) {
                    var wing = (Hornet)fpv;
                    long parts = new Airframe(wing,1).boxes().stream()
                            .filter(box -> box.part == OrientedBox.Part.RACK).count();
                    if (age==100 && Math.abs(wing.getX()-rail.getX())>.08)
                        throw new AssertionError("Side drift on straight launch "+wing.position());
                    if (boosterStarts!=1+ticks/MODEL_TICKS)
                        throw new AssertionError("Booster sound count "+boosterStarts);
                    boolean firing = age == 100;
                    if (firing ? wing.telemetry()[12] > 1 : wing.telemetry()[12] < 100)
                        throw new AssertionError("Wrong engine during booster handover " + wing.telemetry()[12]);
                    if (wing.hasBooster() != firing || (wing.boostPower(0) > 0) != firing || parts != (firing ? 1 : 0))
                        throw new AssertionError("Booster phase " + variant + " " + wing.flightTicks() + " boxes=" + parts);
                    double rise = wing.getY() - rail.getY();
                    System.out.println("BOOST " + variant + " age=" + wing.flightTicks() + " rise=" + rise + " parts=" + parts);
                    if (!firing && rise < 10) throw new AssertionError("Missing climb " + variant);
                }
            }
            if (DARTS) {
                switch (age) {
                    case 95,111,130,140,147,155 -> wingInput = age;
                    case 96,112,131,141,148,156 -> { if (wingInput!=0) return; }
                    case 153 -> { if (capture!=null) return; }
                    case 106 -> capture="fpv-" + variant.id() + ".png";
                    case 124 -> capture=(variant == WingVariant.MOLNIYA_1_LITE ? "air-" : "align-") + variant.id() + ".png";
                    case 135 -> capture="follow-" + variant.id() + ".png";
                    case 144 -> capture="onboard-" + variant.id() + ".png";
                    case 152 -> capture="inspect-" + variant.id() + ".png";
                }
            } else {
                if (age == (BOOST ? 96 : 87)) cycleView = true;
                if (age == 100) capture = "follow-" + variant.id() + ".png";
                if (age == 101 && capture != null) return;
                if (age == (BOOST ? 143 : MODEL_TICKS - 15)) cycleView = true;
                if (age == (BOOST ? 146 : MODEL_TICKS - 12)) cycleView = true;
            }
            if (age == MODEL_TICKS - 8) {
                if (!(fpv instanceof Hornet wing) || wing.variant() != variant || wing.isRemoved()
                        || wing.flightTicks() < 10 || wing.distanceTo(rail) < 5)
                    throw new AssertionError("Launch failed for " + variant);
                System.out.println("WING LAUNCHED " + variant + " distance=" + wing.distanceTo(rail));
                if (BOOST || DARTS) {
                    closedPos=wing.position();
                    closedVelocity=wing.getDeltaMovement();
                    closedPower=wing.power();
                    closedPoint=variant==WingVariant.GERAN_2_BLACK || variant==WingVariant.DARTS_BLACK
                            ? closedPos.add(closedVelocity.normalize().scale(140)) : null;
                    if (closedPoint!=null) wing.designate(pilot,closedPoint);
                    if (variant==WingVariant.GERAN_4) {
                        closedPoint=wing.waypoint();
                        if (closedPoint == null) throw new AssertionError("M3T lost mouse selection after Z");
                        System.out.println("M3T selection: "+closedPoint);
                    }
                }
                FlightControl.stop(pilot.getMainHandItem(), level);
                if (!BOOST && !DARTS) fpv.discard();
                pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
            if ((BOOST || DARTS) && age == MODEL_TICKS-2) {
                var detached = (Hornet)fpv;
                if (detached.controlledBy(pilot) || detached.isRemoved() || detached.power()!=closedPower
                        || detached.telemetry()[12]<100 || detached.position().subtract(closedPos).dot(closedVelocity)<=0
                        || closedPoint!=null && (detached.waypoint()==null || detached.waypoint().distanceTo(closedPoint)>.01))
                    throw new AssertionError("Flight stopped after closing laptop " + variant+" power="+detached.power()
                            +" was="+closedPower+" point="+detached.waypoint());
                System.out.println("LAPTOP CLOSED " + variant + " continued " + detached.position().distanceTo(closedPos));
                fpv.discard();
            }
            ticks++;
            return;
        }
        if (RAIL) {
            if (age==19 || age>=24 && age<=30 || age==50 || age==78 || age==81 || age>=85 && age<=96 || age==100 || age==114)
                capture="launch-"+age+".png";
            if (age==116 || age==129 || age==142) cycleView=true;
            if (age==126 || age==139) capture="follow-"+age+".png";
            if (age==149) capture="return-camera.png";
            if (age==152) {
                fpv.discard();
                pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
            if (age==161) brickPad(pilot);
            if (age==179) capture="bricks.png";
            if (age==182) {
                var swift = level.getEntitiesOfClass(Swift.class,new net.minecraft.world.phys.AABB(
                        x-10,179,z+5,x-4,182,z+11)).getFirst();
                var dir = swift.position().add(0,swift.pivot(),0).subtract(pilot.getEyePosition());
                float yaw=(float)Math.toDegrees(Math.atan2(-dir.x,dir.z));
                pilot.setYRot(yaw);
                pilot.setYHeadRot(yaw);
                pilot.setXRot((float)Math.toDegrees(-Math.atan2(dir.y,dir.horizontalDistance())));
                pilot.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(KvnMod.SWIFT_PODS.getFirst().get()));
                swift.interact(pilot,InteractionHand.MAIN_HAND);
                if (swift.payload().isEmpty()) throw new AssertionError("Pilot could not fit pod on stand");
                pilot.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            }
            if (age==196) capture="bricks-loaded.png";
            if (age==199) {
                for (var craft : level.getEntitiesOfClass(Drone.class,new net.minecraft.world.phys.AABB(
                        x-10,179,z+5,x-4,182,z+11))) craft.discard();
                stopping=true;
            }
            ticks++;
            return;
        }
        if (variant == WingVariant.HORNET) {
            switch (age) {
                case 71,74,78,82,91,95,99,100,105 -> wingInput = age;
                case 77,104,113 -> capture = variant.id() + "-" + age + ".png";
                case 114 -> {
                    var point = ((Hornet)fpv).waypoint();
                    if (point == null || point.distanceToSqr(dev.kvn.client.LaptopCheck.marked)>1e-5)
                        throw new IllegalStateException("Hornet click course changed after Z");
                }
                case 120 -> {
                    fpv.discard();
                    rail.discard();
                    vehicle.discard();
                    pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    System.out.println("Wing check " + variant + " complete");
                }
                case 137 -> {
                    brickPad(pilot);
                    var pad=new BlockPos(x-8,180,z+8);
                    fpv=level.getEntitiesOfClass(Drone.class,new net.minecraft.world.phys.AABB(pad)).getFirst();
                    var anchor=pad.offset(-2,0,5);
                    level.setBlockAndUpdate(anchor,KvnMod.FIBER_MODEM.get().defaultBlockState());
                    if (!((FiberModem.Port)level.getBlockEntity(anchor)).connect(pilot,fpv,5000))
                        throw new AssertionError("Test spool missing");
                    pilot.teleportTo(level,fpv.getX()+.18,180,fpv.getZ()+2.18,173,41);
                }
                case 163 -> capture="reel.png";
                case 176 -> {
                    pilot.teleportTo(level,fpv.getX()-.36,180,fpv.getZ()+2.52,192,34);
                }
                case 193 -> capture="reel-side.png";
                case 200 -> {
                    level.removeBlock(new BlockPos(x-10,180,z+13),false);
                    for (var craft:level.getEntitiesOfClass(Drone.class,new net.minecraft.world.phys.AABB(
                            x-10,179,z+5,x-4,182,z+11))) craft.discard();
                }
            }
            ticks++;
            return;
        }
        switch (age) {
            case 71, 74, 78, 82, 91, 95, 99, 100, 102, 105, 115, 121, 123, 125, 127, 129, 134, 137, 139 -> wingInput = age;
        }
        if (age == 104 && ((Hornet)fpv).waypoint() != null)
            throw new IllegalStateException(variant + " turned before attack");
        if (age == 114) {
            var point = ((Hornet)fpv).waypoint();
            if (point == null || point.distanceToSqr(dev.kvn.client.LaptopCheck.marked)>1e-5)
                throw new IllegalStateException(variant + " lost marked point after panning");
        }
        if (age == 121 && ((Hornet)fpv).waypoint() != null)
            throw new IllegalStateException(variant + " did not cancel the course on second Z");
        if (age == 121) targetId = vehicle.getId();
        if (age == 133 && ((Hornet)fpv).waypoint() != null)
            throw new IllegalStateException(variant + " turned towards vehicle before Z");
        if (age == 141 && (!(fpv instanceof Hornet wing) || wing.lockedTarget() != vehicle))
            throw new IllegalStateException(variant + " missing server lock");
        if (age == 136 || age == 146 || age == 156)
            System.out.println("Wing check "+variant+" tick "+age+" at "+fpv.position()+" towards "+((Hornet)fpv).waypoint());
        if (age == 54 || age == 77 || age == 88 || age == 94 || age == 98 || age == 104 || age == 113 || age == 120 || age == 128 || age == 132 || age == 143)
            capture = variant.id() + "-" + age + ".png";
        // Exercise a vehicle crossing the field of view after Z.
        if (variant==WingVariant.BULAVA && age>=136 && age<165 && !vehicle.isRemoved() && !fpv.isRemoved()) {
            vehicle.setPos(vehicle.position().add(.16,0,0));
            vehicle.setDeltaMovement(.16,0,0);
        }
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

    // Prime a strip of ordinary superflat terrain, then fly across its chunk boundaries.
    private static void seamCheck(net.minecraft.server.level.ServerPlayer pilot) {
        var level=pilot.serverLevel();
        ++ticks;
        if (ticks==1) {
            level.setDayTime(6000);
            pilot.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
            pilot.getAbilities().flying=true;
            pilot.onUpdateAbilities();
        }
        if (ticks<=401 && ticks%50==1)
            pilot.teleportTo(level,32.5,-15,1000-(ticks-1)/50*120,0,8);
        switch (ticks) {
            case 445 -> {
                capture="plain.png";
                var pad=new net.minecraft.world.phys.AABB(28,-17,49,37,-11,59);
                for (var old:level.getEntitiesOfClass(Launcher.class,pad)) old.discard();
                for (var old:level.getEntitiesOfClass(Hornet.class,pad)) old.discard();
                rail = KvnMod.LAUNCHER_ENTITY.get().create(level);
                for (int x=30;x<35;x++) for (int z=50;z<59;z++)
                    level.setBlock(new BlockPos(x,-17,z),Blocks.STONE.defaultBlockState(),2);
                rail.setPos(32.5,-16,54.);
                level.addFreshEntity(rail);
                pilot.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(WingVariant.LANCET.aircraftItem()));
                rail.interact(pilot,InteractionHand.MAIN_HAND);
                pilot.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            }
            case 465 -> {
                var laptop = new ItemStack(KvnMod.LAPTOP.get());
                pilot.setItemInHand(InteractionHand.MAIN_HAND,laptop);
                rail.launch(pilot,laptop);
                fpv=FlightControl.find(level,laptop);
                if (fpv==null) throw new AssertionError("Failed to start seam flight");
                new FlightControl.StartWing(fpv.getId()).handle(pilot);
            }
            case 480 -> wingInput=140;
            case 490 -> wingInput=149;
            case 615 -> wingInput=160;
            case 825 -> pilot.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            case 849 -> capture="plain-after.png";
            case 860 -> stopping=true;
        }
        if (ticks>=510 && ticks<825 && ticks%25==10) {
            if (fpv.isRemoved()) throw new AssertionError("Flight ended early");
            System.out.println("SEAM "+ticks+" "+fpv.position());
            capture="seam-"+ticks+".png";
        }
    }

    private static void stairCheck(net.minecraft.server.level.ServerPlayer pilot) {
        var level=pilot.serverLevel();
        switch (++ticks) {
            case 1 -> {
                level.setDayTime(6000);
                pilot.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                pilot.getAbilities().flying=true;
                pilot.onUpdateAbilities();
                pilot.teleportTo(level,32.5,180,301,0,0);
                var stair=Blocks.OAK_STAIRS.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.SOUTH);
                for (int i=-19;i<=19;i++) for (int j=0;j<10;j++) {
                    level.setBlock(new BlockPos(32+i,177+j,320+j),stair,2);
                    level.setBlock(new BlockPos(32+i,176+j,320+j),Blocks.OAK_PLANKS.defaultBlockState(),2);
                }
            }
            case 91 -> capture="steps-near.png";
            case 100 -> pilot.teleportTo(level,32.5,180,177,0,0);
            case 175 -> capture="steps-far.png";
            case 180 -> level.setDayTime(18000);
            case 204 -> capture="steps-night.png";
            case 212 -> stopping=true;
        }
    }

    private static volatile int streaming;
    private static int streamed;

    // Full speed away from the pilot over ordinary terrain. StreamCheck measures
    // how much ground the camera has in front of it once past the pilot's own chunks.
    private static void streamCheck(net.minecraft.server.level.ServerPlayer pilot) {
        var level=pilot.serverLevel();
        switch (++ticks) {
            case 1 -> {
                level.setDayTime(6000);
                level.setWeatherParameters(100000,0,false,false);
                pilot.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                pilot.getAbilities().flying=true;
                pilot.onUpdateAbilities();
                pilot.teleportTo(level,36.5,201,51.,53,10);
                for (int i=18;i<=46;i++) for (int j=46;j<=67;j++)
                    level.setBlock(new BlockPos(i,199,j),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            }
            case 180 -> {
                var pad=new net.minecraft.world.phys.AABB(10,190,40,60,215,80);
                for (var old:level.getEntitiesOfClass(Launcher.class,pad)) old.discard();
                for (var old:level.getEntitiesOfClass(Hornet.class,pad)) old.discard();
                rail=WingVariant.GERAN_4.launcherType().create(level);
                rail.setPos(32.5,200,54.);
                level.addFreshEntity(rail);
                pilot.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(WingVariant.GERAN_4.aircraftItem()));
                rail.interact(pilot,InteractionHand.MAIN_HAND);
            }
            case 200 -> {
                var laptop=new ItemStack(KvnMod.LAPTOP.get());
                pilot.setItemInHand(InteractionHand.MAIN_HAND,laptop);
                rail.launch(pilot,laptop);
                fpv=FlightControl.find(level,laptop);
                if (fpv==null) throw new AssertionError("Geran did not mount");
            }
            case 215 -> new FlightControl.StartWing(fpv.getId()).handle(pilot);
            case 250 -> ((Hornet)fpv).designate(pilot,new Vec3(32.5,190,9000));
        }
        if (ticks>=250 && ticks<800) {
            if (fpv.isRemoved()) throw new AssertionError("Flight ended early at "+ticks);
            if (ticks%10==0) streaming=ticks;
            if (ticks%50==0) System.out.printf(java.util.Locale.ROOT,"STREAM_SERVER %d z=%.0f y=%.0f speed=%.2f mspt=%.1f%n",ticks,
                    fpv.getZ(),fpv.getY(),fpv.getDeltaMovement().length(),level.getServer().getAverageTickTimeNanos()/1e6);
        }
        if (ticks==500 || ticks==650 || ticks==790) capture="stream-"+ticks+".png";
        if (ticks==800) stopping=true;
    }

    // Drag a frame on the wall well past the old 256-block trace.
    private static void geranFar(net.minecraft.server.level.ServerPlayer pilot,int age) {
        var level=pilot.serverLevel();
        switch (age) {
            case 90 -> {
                rail=WingVariant.GERAN_4.launcherType().create(level);
                rail.setPos(32.5,180,54.);
                level.addFreshEntity(rail);
                pilot.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(WingVariant.GERAN_4.aircraftItem()));
                rail.interact(pilot,InteractionHand.MAIN_HAND);
                pilot.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            }
            case 128 -> {
                var laptop=new ItemStack(KvnMod.LAPTOP.get());
                pilot.setItemInHand(InteractionHand.MAIN_HAND,laptop);
                rail.launch(pilot,laptop);
                fpv=FlightControl.find(level,laptop);
                if (fpv==null) throw new AssertionError("Geran did not mount");
            }
            case 190 -> wingInput=401;
            case 196,206 -> wingInput=402;
            case 222 -> wingInput=403;
            case 225 -> wingInput=404;
            case 228 -> capture="geran-far-drag.png";
            case 231 -> wingInput=405;
            case 236 -> wingInput=406;
            case 240 -> {
                var point=((Hornet)fpv).waypoint();
                System.out.println("GERAN_FAR course "+point);
                if (point==null || Math.abs(point.z-448)>8) throw new AssertionError("Server has no far course "+point);
                capture="geran-far-lock.png";
            }
            case 250 -> stopping=true;
        }
    }

    // Visit a wall first so Voxy can cache it, then fly from outside its chunk area.
    private static void farCheck(net.minecraft.server.level.ServerPlayer pilot) {
        var level = pilot.serverLevel();
        if (GERAN_FAR && ticks>=89) {
            geranFar(pilot,++ticks);
            return;
        }
        if (TERRAIN && ticks>=149) {
            switch (++ticks) {
                case 160 -> wingInput=ticks;
                case 178 -> capture="terrain-start.png";
                case 196 -> capture="wall-before.png";
                case 202 -> {
                    var p=new BlockPos(58,184,448);
                    level.getChunkAt(p);
                    level.explode(null,54.5,184.5,448.5,12,net.minecraft.world.level.Level.ExplosionInteraction.BLOCK);
                    if (!level.getBlockState(p).isAir()) throw new AssertionError("Test wall not destroyed");
                }
                case 236 -> capture="wall-after.png";
                case 244 -> stopping=true;
            }
            return;
        }
        if (sideCheckStart != 0) {
            int age = ++ticks - sideCheckStart;
            switch (age) {
                case 4,20,24,27,30,34,38,40,44 -> wingInput=200+age;
                case 36 -> capture="side-lock.png";
                case 48 -> {
                    if (fpv.isRemoved() || ((Hornet)fpv).waypoint()!=null)
                        throw new AssertionError("Mouse clicks changed course before Z");
                    stopping=true;
                }
            }
            return;
        }
        switch (++ticks) {
            case 1 -> {
                level.setDayTime(1000);
                pilot.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                pilot.getAbilities().flying=true;
                pilot.onUpdateAbilities();
                pilot.teleportTo(level,32.5,184,413.5,0,0);
                for (int i=-40;i<104;i++) for (int j=145;j<236;j++)
                    level.setBlock(new BlockPos(i,j,448),(TERRAIN ? Blocks.ORANGE_WOOL : Blocks.ORANGE_CONCRETE).defaultBlockState(),2);
            }
            case 70 -> {
                pilot.teleportTo(level,36.5,181,51.,53,10);
                for (int i=18;i<=46;i++) for (int j=46;j<=67;j++)
                    level.setBlock(new BlockPos(i,179,j),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            }
            case 90 -> {
                rail = KvnMod.LAUNCHER_ENTITY.get().create(level);
                rail.setPos(32.5,180,54.);
                level.addFreshEntity(rail);
                pilot.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(WingVariant.LANCET.aircraftItem()));
                rail.interact(pilot,InteractionHand.MAIN_HAND);
                pilot.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            }
            case 128 -> {
                var laptop = new ItemStack(KvnMod.LAPTOP.get());
                pilot.setItemInHand(InteractionHand.MAIN_HAND,laptop);
                rail.launch(pilot,laptop);
                fpv=FlightControl.find(level,laptop);
                new FlightControl.StartWing(fpv.getId()).handle(pilot);
            }
            case 140,148,174,183 -> wingInput=ticks;
            case 173 -> capture="far-view.png";
            case 180 -> {
                capture="far-lock.png";
                if (((Hornet)fpv).waypoint()!=null) throw new AssertionError("Started turning before Z");
            }
            case 194 -> {
                if (((Hornet)fpv).waypoint()==null) throw new AssertionError("No course in unloaded terrain");
                System.out.println("FAR_MARK course "+((Hornet)fpv).waypoint());
                capture="far-flight.png";
            }
        }
        if (ticks>194) {
            var point=((Hornet)fpv).waypoint();
            if (point!=null && Math.abs(point.z-448)<.001 && fpv.getZ()>340) {
                System.out.println("FAR_MARK resolved on loaded terrain "+point);
                if(point.distanceToSqr(dev.kvn.client.LaptopCheck.marked)>.01)
                    throw new AssertionError("Distant marker moved off the clicked ray");
                // The straight flight must not end at the calibration wall
                // while the operator is looking out of the side of the frame.
                var gate = BlockPos.containing(point);
                for (int i=-8;i<=8;i++) for (int j=-6;j<=6;j++)
                    level.setBlock(gate.offset(i,j,0),Blocks.AIR.defaultBlockState(),2);
                // Repeat the clicks at the left edge of TARGET LOCKED, then
                // click back towards the nose to check input still works.
                sideCheckStart=ticks;
                wingInput=200;
            } else if (ticks>480 || fpv.isRemoved()) throw new AssertionError("Distant marker never resolved: "+point);
        }
    }

    // Isolate cable physics from the flight controller in the disposable world.
    @SubscribeEvent public static void holdFiberDrone(net.neoforged.neoforge.event.tick.EntityTickEvent.Pre event) {
        if (ENABLED && FIBER && event.getEntity()==fpv) event.setCanceled(true);
    }

    private static void fiberCheck(net.minecraft.server.level.ServerPlayer pilot) {
        var world=pilot.serverLevel();
        var start=new BlockPos(128,150,192);
        if (ticks==25 && !cableViewReady) return;
        // Control the path, leave packet interpolation, cable physics and rendering live.
        switch (++ticks) {
            case 1 -> {
                pilot.stopRiding();
                pilot.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                pilot.getAbilities().flying=true;
                pilot.onUpdateAbilities();
                pilot.teleportTo(world,204.5,153,231.5,180,-10);
                world.setDayTime(3000);
                for (int i=-2;i<=157;i++) for (int j=-3;j<=3;j++) {
                    var p=start.offset(i,-1,j);
                    world.setBlock(p,Blocks.GRASS_BLOCK.defaultBlockState(),2);
                    for (int h=1;h<=4;h++) world.setBlock(p.above(h),Blocks.AIR.defaultBlockState(),2);
                }
                world.setBlockAndUpdate(new BlockPos(204,151,226),Blocks.STONE.defaultBlockState());
                for (int i=37;i<47;i++) for (int j=-2;j<=2;j++)
                    world.setBlock(start.offset(i,3,j),Blocks.OAK_SLAB.defaultBlockState(),2);
                world.setBlockAndUpdate(start,KvnMod.FIBER_MODEM.get().defaultBlockState());
            }
            case 30 -> {
                fpv=KvnMod.FLYING_DRONE.get().create(world);
                fpv.setPos(129.5,151,193.25);
                var port=(FiberModem.Port)world.getBlockEntity(start);
                if (!port.connect(pilot,fpv,5000)) throw new AssertionError("Missing spool");
                if (!world.addFreshEntity(fpv)) throw new AssertionError("Missing fiber drone");
            }
            case 120,150,195,262,327 -> capture="fiber-"+ticks+".png";
            case 218 -> {
                world.setBlockAndUpdate(new BlockPos(182,151,214),Blocks.STONE.defaultBlockState());
                pilot.teleportTo(world,193.5,153,214.5,153,6);
            }
            case 270 -> {
                for (int i=37;i<47;i++) for (int j=-2;j<=2;j++)
                    world.setBlock(start.offset(i,3,j),Blocks.AIR.defaultBlockState(),3);
            }
            case 338, 400 -> {
                if (VOXY_FPV && ticks==338) {
                    // Keep only the aircraft ticking, not the ground under the line.
                    world.setChunkForced(fpv.chunkPosition().x,fpv.chunkPosition().z,true);
                    pilot.teleportTo(world,204.5,186,548.5,180,3);
                    break;
                }
                pilot.teleportTo(world,269.5,151,200.5,215,18);
            }
            case 388 -> { if (VOXY_FPV) capture="fiber-voxy.png"; }
            case 404 -> pilot.teleportTo(world,fpv.getX()+.25,fpv.getY()-1.24,fpv.getZ()-1.95,12,8);
            case 415 -> capture="fiber-port.png";
            case 417 -> pilot.teleportTo(world,269.5,151,200.5,215,18);
            case 425 -> capture="fiber-ready.png";
            case 438 -> {
                if (VOXY_FPV) world.setChunkForced(fpv.chunkPosition().x,fpv.chunkPosition().z,false);
                System.out.println("FIBER blast id="+fpv.getId()+" removed="+fpv.isRemoved()+" current="+world.getEntity(fpv.getUUID()));
                fpv.detonate(world,0,fpv.position(),null);
            }
            case 600 -> {
                world.setBlockAndUpdate(new BlockPos(271,145,201),Blocks.STONE.defaultBlockState());
                pilot.teleportTo(world,271.5,146,201.5,180,-9);
                for (int dz=-3;dz<=3;dz++) {
                    world.setBlockAndUpdate(start.offset(132,-1,dz),Blocks.AIR.defaultBlockState());
                    for (int dx=138;dx<148;dx++)
                        world.setBlockAndUpdate(start.offset(dx,-1,dz),Blocks.AIR.defaultBlockState());
                }
            }
            case 570, 680, 2110, 2260 -> capture="fiber-rest-"+ticks+".png";
            case 685 -> {
                world.setBlockAndUpdate(new BlockPos(271,146,192),Blocks.STONE.defaultBlockState());
                pilot.teleportTo(world,271.5,147,192.45,180,0);
            }
            case 700 -> capture="fiber-rest-push.png";
            case 704 -> pilot.teleportTo(world,271.5,146,201.5,180,-9);
            case 730 -> capture="fiber-rest-return.png";
            case 740 -> {
                if (Boolean.getBoolean("kvn.flight.stopCheck")) stopping=true;
            }
            case 2270 -> {
                world.setBlockAndUpdate(start,Blocks.AIR.defaultBlockState());
                stopping=true;
            }
        }
        if (ticks>=40 && ticks<=136) {
            fpv.setPos(129.5+1.58*(ticks-40),151+Math.min(31,(ticks-40)*1.35),193.25);
            pilot.connection.send(new net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket(fpv));
        }
    }

    private static void brickPad(net.minecraft.server.level.ServerPlayer pilot) {
        var level=pilot.serverLevel();
        var ground=new BlockPos(x-7,179,z+8);
        pilot.teleportTo(level,ground.getX()+.5,180,ground.getZ()+3.4,180,24);
        for (int i : new int[]{-1,1}) {
            var pos=ground.offset(i,0,0);
            level.removeBlock(pos.above(),false);
            var stack=new ItemStack(i<0 ? KvnMod.DRONE_ITEM.get() : KvnMod.SWIFT.get());
            pilot.setItemInHand(InteractionHand.MAIN_HAND,stack);
            var hit=new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atBottomCenterOf(pos.above()),
                    net.minecraft.core.Direction.UP,pos,false);
            stack.getItem().useOn(new net.minecraft.world.item.context.UseOnContext(pilot,InteractionHand.MAIN_HAND,hit));
            if (!level.getBlockState(pos.above()).is(KvnMod.DRONE_STAND.get())) throw new AssertionError("Missing bricks");
        }
        pilot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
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
            int offset=ticks==245 ? 420 : 2940;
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
        if (ticks==48 || ticks==62 || ticks==76 || ticks==266 || ticks==277 || ticks==284) cycleView=true;
        if (ticks==58 || ticks==72 || ticks==275 || ticks==282) capture="follow-"+ticks+".png";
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
            stopping = true;
        }
    }
}
