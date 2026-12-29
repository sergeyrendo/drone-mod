package dev.kvn.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kvn.Drone;
import dev.kvn.Chuyka;
import dev.kvn.FlightControl;
import dev.kvn.Handheld;
import dev.kvn.KvnMod;
import dev.kvn.StackData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.layers.PlayerItemInHandLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

@EventBusSubscriber(modid = KvnMod.ID, value = Dist.CLIENT)
public final class Grip implements IClientItemExtensions {
    public static final Grip INSTANCE = new Grip();

    @SubscribeEvent
    public static void registerItems(RegisterClientExtensionsEvent event) {
        event.registerItem(INSTANCE, KvnMod.DRONE_ITEM.get(), KvnMod.SWIFT.get(), KvnMod.MAVIC.get(), KvnMod.MAVIC_PROMO.get(),
                KvnMod.CONTROLLER.get(), KvnMod.RC_PRO.get(), KvnMod.LAPTOP.get(),
                KvnMod.CHUYKA.get(), KvnMod.CHUYKA_PINK.get());
        event.registerItem(ChipaModel.INSTANCE, KvnMod.CHIPA.get());
        event.registerItem(IglaModel.INSTANCE, KvnMod.IGLA.get());
        event.registerItem(SkyRangerModel.item(), KvnMod.SKYRANGER.get());
        event.registerItem(PantsirModel.item(), KvnMod.PANTSIR.get());
    }

    static void poseArms(HumanoidModel<?> model, LivingEntity player, HumanoidArm arm) {
        ItemStack stack = player.getMainHandItem();
        float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        float press = press(stack, partial);
        float raise = raise(player, stack, partial);
        float angle = -1.12f - 0.31f * raise;
        if (stack.getItem() instanceof Chuyka) {
            model.rightArm.setRotation(-1.16f, -0.23f, 0);
            model.leftArm.setRotation(-1.16f, 0.23f, 0);
            return;
        }
        if (stack.is(KvnMod.LAPTOP.get())) {
            float open = lid(stack, partial);
            float reach = Mth.sin(open * Mth.PI);
            model.rightArm.setRotation(angle - reach*0.66f, -0.07f - reach*0.23f, 0);
            model.leftArm.setRotation(angle, 0.07f, 0);
            model.head.xRot = Mth.lerp(open,model.head.xRot,0.61f - raise*0.29f);
            model.head.yRot *= 1-open;
            return;
        }
        if (stack.is(KvnMod.RC_PRO.get())) angle += 0.20f * raise;
        model.rightArm.setRotation(angle - press * 0.08f, -0.15f - press * 0.38f, 0);
        model.leftArm.setRotation(angle, 0.15f, 0);
        if (Handheld.isRadio(stack) && raise > 0) {
            model.head.xRot = Mth.lerp(raise, model.head.xRot, 0.70f);
            model.head.yRot *= 1 - raise;
        }
    }

    @Override
    public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
        return hand == InteractionHand.MAIN_HAND ? ArmPoses.HOLD.getValue() : null;
    }

    private static float elapsed(ItemStack stack, String key, float partial) {
        var data = StackData.read(stack);
        if (!data.contains(key)) return 100;
        return Minecraft.getInstance().level.getGameTime() - data.getLong(key) + partial;
    }

    private static float press(ItemStack stack, float partial) {
        float t = Mth.clamp(elapsed(stack, "PressedAt", partial) / 9f, 0, 1);
        return Mth.sin(t * Mth.PI);
    }

    private static float laptopTime(ItemStack stack, float partial) {
        float t = elapsed(stack, "PressedAt", partial);
        if (FlightControl.powered(stack)) return t;
        return StackData.has(stack) ? StackData.read(stack).getInt("OpenTicks")-t : 0;
    }

    private static float lid(ItemStack stack, float partial) {
        return HornetModels.ease(laptopTime(stack, partial)/13);
    }

    private static float raise(LivingEntity player, ItemStack stack, float partial) {
        if (stack.is(KvnMod.LAPTOP.get())) {
            return HornetModels.ease((laptopTime(stack,partial)-10)/12);
        }
        var goggles = player.getItemBySlot(EquipmentSlot.HEAD);
        if (goggles.is(KvnMod.FPV_GOGGLES.get()) && (!stack.is(KvnMod.RC_PRO.get())
                || (FlightControl.find(player.level(), stack) instanceof dev.kvn.Mavic craft && FlightControl.paired(goggles, craft)))) return 0;
        float t = Mth.clamp((elapsed(stack, "PressedAt", partial) - 5) / 9f, 0, 1);
        float smooth = t * t * (3 - 2 * t);
        return FlightControl.powered(stack) ? smooth : 1 - smooth;
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(KvnMod.FLYING_DRONE.get(), Aircraft::new);
        event.registerEntityRenderer(KvnMod.SWIFT_ENTITY.get(), SwiftModel::new);
    }

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.AddLayers event) {
        for (var skin : event.getSkins()) {
            PlayerRenderer renderer = event.getSkin(skin);
            if (renderer != null) renderer.layers.replaceAll(layer -> layer.getClass() == PlayerItemInHandLayer.class
                    ? new BothHands(renderer, layer) : layer);
        }
    }

    private static final class BothHands extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        private final RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> vanilla;

        BothHands(PlayerRenderer renderer, RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> vanilla) {
            super(renderer);
            this.vanilla = vanilla;
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                           float walk, float amount, float partial, float age, float yaw, float pitch) {
            ItemStack stack = player.getMainHandItem();
            if (stack.is(KvnMod.CHIPA.get())) {
                ChipaModel.thirdPerson(player, pose, buffers, light, partial, yaw, pitch);
                return;
            }
            if (stack.is(KvnMod.IGLA.get())) {
                IglaModel.shoulder(player, pose, buffers, light, partial, yaw, pitch);
                return;
            }
            if (!Handheld.supported(stack)) {
                vanilla.render(pose, buffers, light, player, walk, amount, partial, age, yaw, pitch);
                return;
            }
            float up = raise(player, stack, partial);
            pose.pushPose();
            pose.translate(0, getParentModel().rightArm.y / 16f + 0.25f - up * 0.18f, -0.59f - up * 0.095f);
            pose.mulPose(Axis.ZP.rotationDegrees(180));
            if (stack.getItem() instanceof Chuyka) {
                pose.mulPose(Axis.XP.rotationDegrees(-24));
                pose.scale(0.82f, 0.82f, 0.82f);
                pose.translate(0, 0.25, 0);
                ChuykaModel.render(stack, pose, buffers, light);
            } else if (stack.is(KvnMod.LAPTOP.get())) {
                HornetModels.laptop(stack, pose, buffers, light, lid(stack, partial), up, false);
            } else if (stack.is(KvnMod.RC_PRO.get())) {
                pose.translate(0, -0.13f * up, 0.05f * up);
                pose.mulPose(Axis.XP.rotationDegrees(-43 - up * 7));
                pose.scale(0.90f, 0.90f, 0.90f);
                MavicModels.radio(stack, pose, buffers, light);
            } else if (stack.is(KvnMod.CONTROLLER.get())) {
                pose.mulPose(Axis.XP.rotationDegrees(-36 - up * 6));
                pose.scale(0.82f, 0.82f, 0.82f);
                pose.translate(-0.5, -0.34, -0.51);
                radio(stack, pose, buffers, light, partial);
            } else {
                pose.scale(0.68f, 0.68f, 0.68f);
                pose.translate(0, 0.28, 0);
                drone(stack, pose, buffers, light);
            }
            pose.popPose();
        }
    }

    static void firstPerson(RenderHandEvent event, ItemStack stack) {
        PoseStack pose = event.getPoseStack();
        MultiBufferSource buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();
        float partial = event.getPartialTick();
        pose.pushPose();
        if (stack.getItem() instanceof Chuyka) {
            ChuykaModel.firstPerson(stack, pose, buffers, light, partial);
        } else if (stack.is(KvnMod.LAPTOP.get())) {
            float up = raise(Minecraft.getInstance().player, stack, partial);
            HornetModels.laptop(stack, pose, buffers, light, lid(stack, partial), up, true);
        } else if (stack.is(KvnMod.RC_PRO.get())) {
            float up = raise(Minecraft.getInstance().player, stack, partial);
            var projection = RenderSystem.getProjectionMatrix();
            float distance = Mth.lerp(up, 0.94f, 0.50f);
            float zoom = Math.min(0.89f / (0.733f * projection.m00()), 0.93f / (0.575f * projection.m11()));
            float size = Mth.lerp(up, 0.82f, zoom);
            pose.translate(0, Mth.lerp(up, -0.29f, -0.015f), -distance);
            pose.mulPose(Axis.XP.rotationDegrees(-17 * (1 - up)));
            pose.scale(size, size, size);
            MavicModels.radio(stack, pose, buffers, light);
            var keys = Minecraft.getInstance().options;
            float left = DroneInput.stick(0, Boolean.compare(keys.keyJump.isDown(), keys.keyShift.isDown())) * up;
            float right = DroneInput.stick(2, Boolean.compare(keys.keyUp.isDown(), keys.keyDown.isDown())) * up;
            float side = DroneInput.stick(3, Boolean.compare(keys.keyRight.isDown(), keys.keyLeft.isDown())) * up;
            arm(pose, buffers, light, false, -0.37f + 0.018f * DroneInput.stick(1, 0) * up, 0.085f + 0.02f * left, -0.018f);
            arm(pose, buffers, light, true, 0.37f + 0.018f * side, 0.085f + 0.02f * right, -0.018f);
        } else if (stack.is(KvnMod.CONTROLLER.get())) {
            float up = raise(Minecraft.getInstance().player, stack, partial);
            var projection = RenderSystem.getProjectionMatrix();
            float zoom = 0.70f * Math.min(0.82f / (0.25452f * projection.m00()),
                    0.78f / (0.12839f * projection.m11()));
            pose.translate(0, -0.32f * (1 - up), Mth.lerp(up, -0.92f, -0.35f));
            pose.mulPose(Axis.XP.rotationDegrees(-16 * (1 - up)));
            float size = Mth.lerp(up, 0.80f, zoom);
            pose.scale(size, size, size);
            pose.translate(-0.5, Mth.lerp(up, -0.34f, -0.18855f), -0.599);
            radio(stack, pose, buffers, light, partial);
            arm(pose, buffers, light, false, 0.18f, 0.30f, 0.545f);
            float push = press(stack, partial);
            arm(pose, buffers, light, true, 0.82f - 0.29f * push, 0.30f + 0.115f * push, 0.545f + 0.071f * push);
        } else if (stack.is(KvnMod.SWIFT.get())) {
            pose.translate(0, -0.32, -1.12);
            pose.mulPose(Axis.XP.rotationDegrees(17));
            pose.scale(0.82f, 0.82f, 0.82f);
            drone(stack, pose, buffers, light);
            arm(pose, buffers, light, false, -0.31f, -0.09f, 0.26f);
            arm(pose, buffers, light, true, 0.31f, -0.09f, 0.26f);
        } else if (stack.is(KvnMod.MAVIC.get()) || stack.is(KvnMod.MAVIC_PROMO.get())) {
            // Grip the undersides of the two front motor arms, clear of the rack.
            var projection = RenderSystem.getProjectionMatrix();
            float size = Math.min(0.94f, 0.99f / projection.m00());
            pose.translate(0, -0.31, -1.24);
            pose.scale(size, size, size);
            pose.mulPose(Axis.XP.rotationDegrees(13));
            MavicModels.carried(stack, pose, buffers, light);
            arm(pose, buffers, light, false, -0.285f, -0.045f, 0.255f);
            arm(pose, buffers, light, true, 0.285f, -0.045f, 0.255f);
        } else {
            pose.translate(0, -0.32, -1.32);
            pose.mulPose(Axis.XP.rotationDegrees(18));
            pose.scale(0.82f, 0.82f, 0.82f);
            drone(stack, pose, buffers, light);
            for (int side : new int[]{-1, 1}) arm(pose, buffers, light, side > 0, side * 0.43f, -0.20f, 0.55f);
        }
        pose.popPose();
    }

    static void arm(PoseStack pose, MultiBufferSource buffers, int light, boolean right,
                            float x, float y, float z) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player.isInvisible() || !(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;
        var model = renderer.getModel();
        pose.pushPose();
        pose.translate(x, y, z);
        pose.mulPose(Axis.YP.rotationDegrees(right ? 28 : -28));
        pose.mulPose(Axis.XP.rotationDegrees(-49));
        pose.scale(0.78f, 0.78f, 0.78f);
        pose.translate(right ? 0.06 : -0.06, -0.625, 0);
        part(right ? model.rightArm : model.leftArm, pose, buffers, RenderType.entitySolid(player.getSkin().texture()), light);
        if (player.isModelPartShown(right ? PlayerModelPart.RIGHT_SLEEVE : PlayerModelPart.LEFT_SLEEVE))
            part(right ? model.rightSleeve : model.leftSleeve, pose, buffers, RenderType.entityTranslucent(player.getSkin().texture()), light);
        pose.popPose();
    }

    static void part(ModelPart part, PoseStack pose, MultiBufferSource buffers, RenderType type, int light) {
        var previous = part.storePose();
        part.setPos(0, 0, 0);
        part.setRotation(0, 0, 0);
        part.render(pose, buffers.getBuffer(type), light, OverlayTexture.NO_OVERLAY);
        part.loadPose(previous);
    }

    static void arm(PoseStack pose, MultiBufferSource buffers, int light, boolean right, Vector3f hand) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player.isInvisible() || !(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;
        var model = renderer.getModel();
        float side = right ? 1 : -1;
        var direction = new Vector3f(hand).sub(side * 0.38f, -0.48f, 0.08f);
        pose.pushPose();
        pose.translate(hand.x, hand.y, hand.z);
        pose.mulPose(new Quaternionf().rotationTo(new Vector3f(0, 1, 0), direction));
        pose.scale(0.73f, Math.max(0.83f, direction.length() / 0.63f), 0.73f);
        pose.translate(side * (player.getSkin().model() == PlayerSkin.Model.SLIM ? 0.03125 : 0.0625), -0.565, 0);
        var skin = player.getSkin().texture();
        part(right ? model.rightArm : model.leftArm, pose, buffers, RenderType.entitySolid(skin), light);
        if (player.isModelPartShown(right ? PlayerModelPart.RIGHT_SLEEVE : PlayerModelPart.LEFT_SLEEVE)) {
            part(right ? model.rightSleeve : model.leftSleeve, pose, buffers, RenderType.entityTranslucent(skin), light);
        }
        pose.popPose();
    }

    static void reach(HumanoidModel<?> model, ModelPart arm, Vector3f hand, float side, int right) {
        // Player model axes are reversed in X and Y. Aim the centre of the palm at the target.
        float x = -side * hand.x + right * 5f / 16;
        float y = -hand.y - (model.crouching ? 5.2f : 2f) / 16;
        float z = hand.z;
        float horizontal = (float)Math.hypot(x, z);
        float yaw = (float)Math.atan2(-x, -z) - right * (float)Math.atan2(0.05, horizontal);
        float pitch = (float)Math.atan2(-horizontal, y);
        arm.setRotation(pitch - (model.crouching ? 0.4f : 0), yaw, 0);
        arm.yScale = Mth.clamp((float)Math.hypot(horizontal, y) / 0.54f, 0.78f, 1.55f);
    }

    private static BakedModel cached;
    private static final List<BakedQuad> body = new ArrayList<>(), button = new ArrayList<>(), lcd = new ArrayList<>();

    private static void radio(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light, float partial) {
        var mc = Minecraft.getInstance();
        var renderer = mc.getItemRenderer();
        var model = renderer.getModel(stack, mc.level, null, 0);
        if (model != cached) {
            body.clear();
            button.clear();
            lcd.clear();
            for (var quad : model.getQuads(null, null, RandomSource.create(42))) {
                if (Math.abs(Float.intBitsToFloat(quad.getVertices()[2]) - 0.5956452f) < 0.00001f)
                    lcd.add(quad);
                else (powerKey(quad) ? button : body).add(quad);
            }
            cached = model;
        }
        var vertices = buffers.getBuffer(RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS));
        renderer.renderQuadList(pose, vertices, body, stack, light, OverlayTexture.NO_OVERLAY);
        if (!Display.onRadio(stack)) renderer.renderQuadList(pose, vertices, lcd, stack, light, OverlayTexture.NO_OVERLAY);
        pose.pushPose();
        pose.translate(0, 0, -0.0105 * press(stack, partial));
        renderer.renderQuadList(pose, vertices, button, stack, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();
        if (Display.onRadio(stack)) {
            Display.drawRadio(pose, buffers);
        } else if (FlightControl.powered(stack)) {
            pose.pushPose();
            pose.translate(0.5, 0.18855, 0.599);
            pose.scale(0.0056f, -0.0056f, 0.0056f);
            String label = "LINK OK";
            mc.font.drawInBatch(label, -mc.font.width(label) / 2f, -4, 0xFF75FFD2, false,
                    pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
            pose.popPose();
        }
    }

    // Isolate the moving cap, rim and power glyph in the TX12 OBJ. Leave the rubber socket fixed.
    private static boolean powerKey(BakedQuad quad) {
        int[] data = quad.getVertices();
        for (int i = 0; i < data.length; i += data.length / 4) {
            float x = Float.intBitsToFloat(data[i]), y = Float.intBitsToFloat(data[i + 1]), z = Float.intBitsToFloat(data[i + 2]);
            if (Math.abs(x - 0.5f) > 0.0301f || y < 0.394f || y > 0.44f || z < 0.587f) return false;
        }
        return true;
    }

    private static void drone(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light) {
        var mc = Minecraft.getInstance();
        pose.pushPose();
        if (!stack.is(KvnMod.SWIFT.get())) pose.scale(Drone.SCALE, Drone.SCALE, Drone.SCALE);
        if (stack.is(KvnMod.MAVIC_PROMO.get())) MavicModels.carried(stack, pose, buffers, light);
        else mc.getItemRenderer().renderStatic(stack, ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY, pose, buffers, mc.level, 0);
        pose.popPose();
    }

    private static final class Aircraft extends EntityRenderer<Drone> {
        private final ItemStack model = new ItemStack(KvnMod.DRONE_ITEM.get());
        private BakedModel baked;
        private final List<BakedQuad> frame = new ArrayList<>();
        // Same order as Airframe.KVN_ROTORS.
        private final List<Rotor> rotors = List.of(new Rotor(-1, -1), new Rotor(-1, 1),
                new Rotor(1, -1), new Rotor(1, 1));

        // The four shafts in kvn.bbmodel, in the same 32-unit scale as export.mjs.
        private static final class Rotor {
            final float x, z;
            final int direction;
            final List<BakedQuad> faces = new ArrayList<>();

            Rotor(int side, int end) {
                x = 0.5f + side * 29.4f / 32;
                z = 0.5f + end * 28.05f / 32;
                direction = side * end;
            }

            boolean contains(BakedQuad quad) {
                int[] data = quad.getVertices();
                for (int i = 0; i < data.length; i += data.length / 4) {
                    float dx = Float.intBitsToFloat(data[i]) - x;
                    float dz = Float.intBitsToFloat(data[i + 2]) - z;
                    // Above the stationary motor bell, including the hub and blade markings.
                    if (Float.intBitsToFloat(data[i + 1]) < 28.5f / 32 || dx * dx + dz * dz > 0.28f) return false;
                }
                return true;
            }
        }

        private void splitModel(BakedModel next) {
            baked = next;
            frame.clear();
            for (Rotor rotor : rotors) rotor.faces.clear();
            for (BakedQuad quad : next.getQuads(null, null, RandomSource.create(42))) {
                List<BakedQuad> part = frame;
                for (Rotor rotor : rotors) {
                    if (rotor.contains(quad)) {
                        part = rotor.faces;
                        break;
                    }
                }
                part.add(quad);
            }
        }

        Aircraft(EntityRendererProvider.Context context) {
            super(context);
            shadowRadius = 0;
        }

        @Override
        public void render(Drone entity, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
            var shadow=AircraftShadow.begin(entity,partial,pose,.5*Drone.SCALE,1.34f);
            pose.pushPose();
            pose.translate(0, 0.5 * Drone.SCALE, 0);
            pose.mulPose(entity.orientation(partial));
            if (entity.netted()) ChipaModel.wrap(pose, buffers, light, 0.79f, 0.38f, 0.79f);
            pose.scale(Drone.SCALE, Drone.SCALE, Drone.SCALE);
            pose.translate(-0.5, -0.5, -0.5);
            var renderer = Minecraft.getInstance().getItemRenderer();
            var next = renderer.getModel(model, entity.level(), null, 0);
            if (next != baked) splitModel(next);
            if (shadow!=null) shadow.add(pose,next,frame);
            var vertices = buffers.getBuffer(RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS));
            renderer.renderQuadList(pose, vertices, frame, model, light, OverlayTexture.NO_OVERLAY);
            for (int i = 0; i < rotors.size(); i++) {
                if (entity.brokenRotor(i)) continue;
                Rotor rotor = rotors.get(i);
                pose.pushPose();
                pose.translate(rotor.x, 0, rotor.z);
                pose.mulPose(Axis.YP.rotation(rotor.direction * entity.rotorAngle(i, partial)));
                pose.translate(-rotor.x, 0, -rotor.z);
                if (shadow!=null) shadow.add(pose,next,rotor.faces);
                renderer.renderQuadList(pose, vertices, rotor.faces, model, light, OverlayTexture.NO_OVERLAY);
                pose.popPose();
            }
            pose.popPose();
            if (shadow!=null) shadow.draw(entity,pose,buffers);
            super.render(entity, yaw, partial, pose, buffers, light);
        }

        @Override
        public ResourceLocation getTextureLocation(Drone entity) {
            return TextureAtlas.LOCATION_BLOCKS;
        }
    }
}
