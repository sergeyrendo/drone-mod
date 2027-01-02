package dev.kvn;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.fml.common.Mod;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import java.util.List;
import java.util.function.Supplier;

@Mod(KvnMod.ID)
public final class KvnMod {
    public static final String ID = "kvn";
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, ID);
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, ID);
    public record FlightSound(Supplier<SoundEvent> near, Supplier<SoundEvent> far, int radius) {
        private FlightSound(String name,int radius) {
            this(rangedSound("flight_"+name,radius),rangedSound("flight_"+name+"_far",radius),radius);
        }
    }
    public record Thrust(Supplier<SoundEvent> low, Supplier<SoundEvent> high,
                         Supplier<SoundEvent> up, Supplier<SoundEvent> cut) {
        private Thrust(String name,int radius) {
            this(rangedSound("flight_"+name+"_low",radius), rangedSound("flight_"+name+"_high",radius),
                    rangedSound("flight_"+name+"_up",radius),rangedSound("flight_"+name+"_cut",radius));
        }
    }
    public record Motor(FlightSound start, FlightSound flight, FlightSound stop,
                        Supplier<SoundEvent> frame, Supplier<SoundEvent> air, Supplier<SoundEvent> pass,
                        Thrust thrust, int maxRpm, int radius) {
        private Motor(String name, int maxRpm, int radius, boolean racing) {
            this(new FlightSound(name+"_start",radius), new FlightSound(name+"_fly",radius),
                    new FlightSound(name+"_stop",radius), rangedSound("flight_"+name+"_frame",radius),
                    rangedSound("flight_"+name+"_air",radius), rangedSound("flight_"+name+"_flyby",radius),
                    racing ? new Thrust(name,radius) : null,maxRpm,radius);
        }
    }
    public static final int DRONE_AUDIO_RANGE = 1536;
    public static final Motor KVN_MOTOR = new Motor("kvn",11600,DRONE_AUDIO_RANGE,true);
    public static final Motor FPV_MOTOR = new Motor("fpv",17300,DRONE_AUDIO_RANGE,true);
    public static final Motor HORNET_MOTOR = new Motor("hornet",9700,DRONE_AUDIO_RANGE,false);
    public static final Motor LANCET_MOTOR = new Motor("lancet",9400,DRONE_AUDIO_RANGE,false);
    public static final Motor BULAVA_MOTOR = new Motor("bulava",8800,DRONE_AUDIO_RANGE,false);
    // Fade out beyond the nominal 5 km and 4 km listening distances.
    public static final Motor GERAN_2_MOTOR = new Motor("geran_2",8800,5500,false);
    public static final Supplier<SoundEvent> GERAN_2_DIVE = rangedSound("flight_geran_2_dive",800);
    public static final Supplier<SoundEvent> GERAN_4_DIVE = rangedSound("flight_geran_4_dive",650);
    public static final Supplier<SoundEvent> GERAN_4_WHISTLE = rangedSound("flight_geran_4_whistle",650);
    public static final Motor GERAN_4_MOTOR = new Motor("geran_4",8800,4400,false);
    public static final Motor MAVIC_MOTOR = new Motor("mavic",8700,DRONE_AUDIO_RANGE,false);
    public static final FlightSound GERAN_BOOSTER = new FlightSound("geran_booster", 768);
    public static final FlightSound LOCATOR = new FlightSound("locator",48);
    public static final FlightSound AIRFRAME_HIT = new FlightSound("airframe_hit",44);
    public static final FlightSound KVN_BLAST = new FlightSound("kvn_blast",3072);
    public static final FlightSound FPV_BLAST = new FlightSound("fpv_blast",3072);
    public static final FlightSound HORNET_BLAST = new FlightSound("hornet_blast",3072);
    public static final FlightSound AIR_BLAST = new FlightSound("air_blast",2048);
    public static final FlightSound DROP_BLAST = new FlightSound("drop_blast",2048);
    public static final FlightSound SWIFT_VL = new FlightSound("fpv_vl_blast",3072);
    public static final FlightSound SWIFT_OFSP = new FlightSound("fpv_ofsp_blast",3072);
    public static final FlightSound SWIFT_TBG = new FlightSound("fpv_tbg_blast",3072);
    public static final FlightSound LANCET_BLAST = new FlightSound("lancet_blast",3072);
    public static final FlightSound BULAVA_BLAST = new FlightSound("bulava_blast",3072);
    public static final FlightSound VOG_BLAST = new FlightSound("vog_blast",2048);
    public static final FlightSound VOG17_BLAST = new FlightSound("vog17_blast",2048);
    public static final FlightSound MAVIC_OFSP = new FlightSound("mavic_ofsp_blast",2048);
    public static final Supplier<SoundEvent> BLAST_SOIL = rangedSound("flight_blast_soil",48);
    public static final Supplier<SoundEvent> BLAST_STONE = rangedSound("flight_blast_stone",48);
    public static final Supplier<SoundEvent> BLAST_METAL = rangedSound("flight_blast_metal",48);
    public static final Supplier<SoundEvent> BLAST_ECHO = rangedSound("flight_blast_echo",3072);
    public static final FlightSound HORNET_BREAK = new FlightSound("hornet_break",52);
    public static final FlightSound HORNET_PASS = new FlightSound("hornet_pass",16);
    public static final FlightSound HORNET_PANEL = new FlightSound("hornet_panel",26);
    public static final FlightSound HORNET_CHIP = new FlightSound("hornet_chip",18);
    public static final Supplier<SoundEvent> IGLA_SEARCH = sound("igla_search");
    public static final Supplier<SoundEvent> IGLA_LOCKED = sound("igla_locked");
    public static final Supplier<SoundEvent> IGLA_FIRE = sound("igla_fire");
    public static final int IGLA_MOTOR_RANGE = 768;
    public static final Supplier<SoundEvent> IGLA_MOTOR = rangedSound("igla_motor",IGLA_MOTOR_RANGE);
    public static final Supplier<SoundEvent> IGLA_PASS = rangedSound("igla_pass",40);
    public static final Supplier<SoundEvent> IGLA_COVER = sound("igla_cover");
    public static final Supplier<SoundEvent> IGLA_INSERT = sound("igla_insert");
    public static final Supplier<SoundEvent> IGLA_LATCH = sound("igla_latch");
    public static final Supplier<SoundEvent> SKY_GUN = sound("sky_gun");
    public static final Supplier<SoundEvent> FIRE_BURN = sound("fire_burn");
    public static final Supplier<SoundEvent> FIRE_LOGS = sound("fire_logs");
    public static final Supplier<SoundEvent> FIRE_SIZZLE = sound("fire_sizzle");
    public static final Supplier<SoundEvent> FIRE_SPLIT = sound("fire_split");
    public static final Supplier<SoundEvent> SKY_GUN_FAR = sound("sky_gun_far");
    public static final Supplier<SoundEvent> SKY_BLAST = sound("sky_blast");
    public static final Supplier<SoundEvent> SKY_BLAST_FAR = sound("sky_blast_far");
    public static final Supplier<SoundEvent> SKY_STRIKE = sound("sky_strike");
    public static final Supplier<SoundEvent> SKY_METAL = sound("sky_metal");
    public static final Supplier<SoundEvent> SKY_START = sound("sky_start");
    public static final Supplier<SoundEvent> SKY_IDLE = sound("sky_idle");
    public static final Supplier<SoundEvent> SKY_LOAD = sound("sky_load");
    public static final Supplier<SoundEvent> SKY_TRACKS = sound("sky_tracks");
    public static final Supplier<SoundEvent> PANTSIR_START = sound("pantsir_start");
    public static final Supplier<SoundEvent> PANTSIR_DOOR = sound("pantsir_door");
    public static final Supplier<SoundEvent> PANTSIR_DOOR_OPEN = sound("pantsir_door_open");
    public static final Supplier<SoundEvent> PANTSIR_SHELL = sound("pantsir_shell");
    public static final Supplier<SoundEvent> PANTSIR_SHELL_FAR = sound("pantsir_shell_far");
    public static final Supplier<SoundEvent> PANTSIR_CASE = sound("pantsir_case");
    public static final Supplier<SoundEvent> PANTSIR_PARKING = sound("pantsir_parking");
    public static final Supplier<SoundEvent> PANTSIR_SHIFT = sound("pantsir_shift");
    public static final Supplier<SoundEvent> PANTSIR_IDLE = sound("pantsir_idle");
    public static final Supplier<SoundEvent> PANTSIR_LOAD = sound("pantsir_load");
    public static final Supplier<SoundEvent> PANTSIR_TIRES = sound("pantsir_tires");
    public static final Supplier<SoundEvent> PANTSIR_GUN = sound("pantsir_gun");
    public static final Supplier<SoundEvent> PANTSIR_GUN_FAR = sound("pantsir_gun_far");
    public static final Supplier<SoundEvent> PANTSIR_LAUNCH = sound("pantsir_launch");
    public static final Supplier<SoundEvent> PANTSIR_BLAST = sound("pantsir_blast");
    public static final Supplier<SoundEvent> PANTSIR_BLAST_FAR = sound("pantsir_blast_far");
    private static final DeferredRegister<ParticleType<?>> PARTICLES = DeferredRegister.create(Registries.PARTICLE_TYPE, ID);
    public static final Supplier<SimpleParticleType> FLASH = PARTICLES.register("blast_flash", () -> new SimpleParticleType(true));
    public static final Supplier<SimpleParticleType> FLAME = PARTICLES.register("blast_flame", () -> new SimpleParticleType(false));
    public static final Supplier<SimpleParticleType> SMOKE = PARTICLES.register("blast_smoke", () -> new SimpleParticleType(false));
    public static final Supplier<SimpleParticleType> DEBRIS = PARTICLES.register("blast_debris", () -> new SimpleParticleType(false));
    public static final Supplier<SimpleParticleType> SPARK = PARTICLES.register("blast_spark", () -> new SimpleParticleType(false));
    public static final Supplier<SimpleParticleType> SKY_MUZZLE = skyParticle("sky_muzzle");
    public static final Supplier<SimpleParticleType> SKY_GLOW = skyParticle("sky_glow");
    public static final Supplier<SimpleParticleType> SKY_TRACER = skyParticle("sky_tracer");
    public static final Supplier<SimpleParticleType> SKY_PUFF = skyParticle("sky_puff");
    public static final Supplier<SimpleParticleType> SKY_HIT = skyParticle("sky_hit");
    public static final Supplier<SimpleParticleType> PANTSIR_SMOKE = skyParticle("pantsir_smoke");
    public static final Supplier<SimpleParticleType> SKY_KINDLE = skyParticle("sky_kindle");
    public static final Supplier<SimpleParticleType> SKY_FRAGMENTS = skyParticle("sky_fragments");
    public static final Supplier<SimpleParticleType> SKY_CHIP = skyParticle("sky_chip");
    public static final Supplier<SimpleParticleType> SKY_SPLINTER = skyParticle("sky_splinter");
    public static final Supplier<SimpleParticleType> SKY_DIRT = skyParticle("sky_dirt");
    public static final Supplier<SimpleParticleType> SKY_SHARD = skyParticle("sky_shard");
    public static final Supplier<SimpleParticleType> JET_PLUME = skyParticle("jet_plume");

    private static Supplier<SimpleParticleType> skyParticle(String name) {
        return PARTICLES.register(name,() -> new SimpleParticleType(false));
    }
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE, ID);
    public static final Supplier<EntityType<FallingDoor>> FALLING_DOOR = ENTITIES.register("falling_door",
            () -> EntityType.Builder.<FallingDoor>of(FallingDoor::new, MobCategory.MISC)
                    .sized(0.2f, 0.2f).clientTrackingRange(10).updateInterval(1).noSummon().build("kvn:falling_door"));
    public static final Supplier<EntityType<SkyRanger>> SKYRANGER_ENTITY = ENTITIES.register("skyranger_35",
            () -> EntityType.Builder.<SkyRanger>of(SkyRanger::new, MobCategory.MISC)
                    .sized(3.5f, 3.4f).clientTrackingRange(14).updateInterval(1).build("kvn:skyranger_35"));
    public static final Supplier<Item> SKYRANGER = ITEMS.register("skyranger_35", () -> new SkyRanger.Deploy(SKYRANGER_ENTITY));
    public static final Supplier<EntityType<Pantsir>> PANTSIR_ENTITY = ENTITIES.register("pantsir_s1",
            () -> EntityType.Builder.<Pantsir>of(Pantsir::new, MobCategory.MISC)
                    .sized(3.2f, 5.4f).clientTrackingRange(16).updateInterval(1).build("kvn:pantsir_s1"));
    public static final Supplier<Item> PANTSIR = ITEMS.register("pantsir_s1", () -> new SkyRanger.Deploy(PANTSIR_ENTITY));
    public static final Supplier<EntityType<PantsirMissile>> PANTSIR_MISSILE = ENTITIES.register("pantsir_missile",
            () -> EntityType.Builder.<PantsirMissile>of(PantsirMissile::new, MobCategory.MISC)
                    .sized(0.18f,0.18f).clientTrackingRange(32).updateInterval(1).noSummon().noSave().build("kvn:pantsir_missile"));
    public static final Supplier<Item> WRENCH = ITEMS.register("wrench", () -> new Item(new Item.Properties().stacksTo(1)));
    public static final Supplier<EntityType<Drone>> FLYING_DRONE = ENTITIES.register("drone",
            () -> EntityType.Builder.<Drone>of(Drone::new, MobCategory.MISC)
                    .sized(0.86f * Drone.SCALE, 0.38f * Drone.SCALE).clientTrackingRange(32).updateInterval(1).build("kvn:drone"));
    // Keep previously placed blocks readable in existing saves.
    public static final Supplier<Block> DRONE = BLOCKS.register("drone", DroneBlock::new);
    static final Supplier<Block> DRONE_STAND = BLOCKS.register("drone_stand", DroneStand::new);
    public static final Supplier<Block> ASH = BLOCKS.register("ash", AshLayer::new);
    public static final Supplier<Item> DRONE_ITEM = ITEMS.register("drone",
            () -> new Handheld.DroneItem(true));
    public static final Supplier<EntityType<Swift>> SWIFT_ENTITY = ENTITIES.register("swift",
            () -> EntityType.Builder.<Swift>of(Swift::new, MobCategory.MISC)
                    .sized(0.94f, 0.44f).clientTrackingRange(32).updateInterval(1).build("kvn:swift"));
    public static final Supplier<Item> SWIFT = ITEMS.register("swift", () -> new Handheld.DroneItem());
    public static final Supplier<Item> SWIFT_BATTERY = ITEMS.register("swift_battery",
            () -> new Item(new Item.Properties().stacksTo(16)));
    public static final List<Supplier<Item>> SWIFT_PODS = List.of(
            // The unmarked RPG model uses the baseline PG-7 effect.
            swiftPod("standard", Grenade.Kind.PG_7, 0.090, Swift.Shape.LONG, 0),
            swiftPod("copper", Grenade.Kind.PG_7VL, 0.085, Swift.Shape.LONG, 18.62f),
            swiftPod("compact", Grenade.Kind.PG_7VL, 0.070, Swift.Shape.COMPACT, 0),
            swiftPod("compact_copper", Grenade.Kind.PG_7VL, 0.065, Swift.Shape.COMPACT, 13.53f),
            swiftPod("rib_spring", Grenade.Kind.OFSP_25, 0.100, Swift.Shape.RIB, 0),
            swiftPod("rib_copper", Grenade.Kind.OFSP_25, 0.095, Swift.Shape.RIB, 17.76f),
            swiftPod("tbg_7_copper", Grenade.Kind.TBG_7V, 0.110, Swift.Shape.TBG, 14.49f),
            swiftPod("umber_copper", Grenade.Kind.PG_7, 0.080, Swift.Shape.UMBER, 16.87f));

    private static Supplier<Item> swiftPod(String name, Grenade.Kind kind, double mass, Swift.Shape shape, float loopEnd) {
        return ITEMS.register("swift_" + name, () -> new Swift.Pod(kind, mass, shape, loopEnd));
    }

    public static final Supplier<Block> FIBER_MODEM = BLOCKS.register("fiber_modem", FiberModem::new);
    static final Supplier<BlockEntityType<FiberModem.Port>> FIBER_PORT = BLOCK_ENTITIES.register("fiber_modem",
            () -> BlockEntityType.Builder.of(FiberModem.Port::new, FIBER_MODEM.get()).build(null));
    public static final Supplier<Item> MODEM_ITEM = ITEMS.register("fiber_modem",
            () -> new BlockItem(FIBER_MODEM.get(), new Item.Properties().stacksTo(1)));
    public static final Supplier<Item> FIBER_5KM = ITEMS.register("fiber_cable_5km", () -> new FiberSpool(5000));
    public static final Supplier<Item> CUTTERS = ITEMS.register("fiber_cutters", FiberCutters::new);
    public static final Supplier<Item> FIBER_10KM = ITEMS.register("fiber_cable_10km", () -> new FiberSpool(10000));
    public static final Supplier<Item> FIBER_15KM = ITEMS.register("fiber_cable_15km", () -> new FiberSpool(15000));
    public static final Supplier<Item> CONTROLLER = ITEMS.register("controller",
            Handheld.Radio::new);
    public static final Supplier<Item> FPV_GOGGLES = ITEMS.register("fpv_goggles", FpvGoggles::new);
    public static final Supplier<Item> CHUYKA = ITEMS.register("chuyka", Chuyka::new);
    public static final Supplier<Item> CHUYKA_PINK = ITEMS.register("chuyka_pink", Chuyka::new);
    public static final Supplier<EntityType<Mavic>> MAVIC_ENTITY = ENTITIES.register("mavic",
            () -> EntityType.Builder.<Mavic>of(Mavic::new, MobCategory.MISC)
                    .sized(0.71f, 0.26f).clientTrackingRange(10).updateInterval(1).build("kvn:mavic"));
    public static final Supplier<EntityType<Grenade>> FALLING_GRENADE = ENTITIES.register("grenade",
            () -> EntityType.Builder.<Grenade>of(Grenade::new, MobCategory.MISC)
                    .sized(0.12f, 0.12f).clientTrackingRange(10).updateInterval(1).build("kvn:grenade"));
    public static final Supplier<Item> MAVIC = ITEMS.register("mavic", () -> new Handheld.DroneItem());
    public static final Supplier<Item> MAVIC_PROMO = ITEMS.register("mavic_promo", () -> new Handheld.DroneItem());
    public static final Supplier<Item> RC_PRO = ITEMS.register("rc_pro", Handheld.Radio::new);
    static {
        for (var variant : WingVariant.values()) variant.register(ITEMS, ENTITIES);
    }
    public static final Supplier<EntityType<GeranWreck>> GERAN_WRECK = ENTITIES.register("geran_wreck",
            () -> EntityType.Builder.<GeranWreck>of(GeranWreck::new, MobCategory.MISC)
                    .sized(1.5f, .5f).fireImmune().clientTrackingRange(10).updateInterval(1).noSummon().build("kvn:geran_wreck"));
    public static final Supplier<Item> GERAN_WARHEAD = ITEMS.register("geran_warhead",
            () -> new Item(new Item.Properties().stacksTo(1)));
    public static final Supplier<Item> HORNET = WingVariant.HORNET::aircraftItem;
    public static final Supplier<Item> LAUNCHER = WingVariant.HORNET::launcherItem;
    public static final Supplier<Item> LAPTOP = ITEMS.register("laptop", Handheld.Radio::new);
    public static final Supplier<Item> MONITOR = ITEMS.register("monitor", VideoDevice.MonitorItem::new);
    public static final Supplier<Item> VIDEO_CABLE = ITEMS.register("video_cable", () -> new Item(new Item.Properties().stacksTo(1)));
    public static final Supplier<EntityType<VideoDevice>> DESK_LAPTOP = ENTITIES.register("laptop",
            () -> EntityType.Builder.<VideoDevice>of(VideoDevice::new, MobCategory.MISC)
                    .sized(0.71f, 0.53f).clientTrackingRange(5).build("kvn:laptop"));
    public static final Supplier<EntityType<VideoDevice>> DESK_MONITOR = ENTITIES.register("monitor",
            () -> EntityType.Builder.<VideoDevice>of(VideoDevice::new, MobCategory.MISC)
                    .sized(1.22f, 0.92f).clientTrackingRange(5).build("kvn:monitor"));
    public static final Supplier<EntityType<Hornet>> HORNET_ENTITY = WingVariant.HORNET::aircraftType;
    public static final Supplier<EntityType<Launcher>> LAUNCHER_ENTITY = WingVariant.HORNET::launcherType;
    public static final Supplier<Item> GRENADE = ITEMS.register("grenade", () -> new Item(new Item.Properties().stacksTo(16)));
    public static final Supplier<Item> FINNED = ITEMS.register("grenade_finned", () -> new Item(new Item.Properties().stacksTo(16)));
    public static final Supplier<Item> VOG = ITEMS.register("grenade_vog", () -> new Item(new Item.Properties().stacksTo(16)));
    public static final Supplier<Item> IGLA = ITEMS.register("igla", Igla::new);
    public static final Supplier<Item> CHIPA = ITEMS.register("chipa", Chipa::new);
    public static final Supplier<Item> NET = ITEMS.register("net", () -> new Item(new Item.Properties().stacksTo(16)));
    public static final Supplier<EntityType<FlyingNet>> FLYING_NET = ENTITIES.register("flying_net",
            () -> EntityType.Builder.<FlyingNet>of(FlyingNet::new, MobCategory.MISC)
                    .sized(0.3f, 0.3f).clientTrackingRange(8).updateInterval(1).noSave().build("kvn:flying_net"));
    public static final Supplier<Item> IGLA_MISSILE = ITEMS.register("igla_missile", () -> new Item(new Item.Properties().stacksTo(8)));
    public static final Supplier<EntityType<IglaMissile>> FLYING_MISSILE = ENTITIES.register("igla_missile",
            () -> EntityType.Builder.<IglaMissile>of(IglaMissile::new, MobCategory.MISC)
                    .sized(0.13f, 0.13f).clientTrackingRange(10).updateInterval(1).noSave().build("kvn:igla_missile"));

    // Server delivery must cover the attenuation radius in sounds.json.
    private static Supplier<SoundEvent> rangedSound(String name, float radius) {
        return SOUNDS.register(name, () -> SoundEvent.createFixedRangeEvent(ResourceLocation.fromNamespaceAndPath(ID,name),radius));
    }

    private static Supplier<SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(ID, name)));
    }

    public KvnMod(IEventBus bus) {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                net.neoforged.bus.api.EventPriority.HIGHEST, SkySight::pressureWave);
        NativeLoader.load();
        BLOCKS.register(bus);
        BLOCK_ENTITIES.register(bus);
        ITEMS.register(bus);
        SOUNDS.register(bus);
        PARTICLES.register(bus);
        ENTITIES.register(bus);
        TABS.register("fpv", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.kvn.fpv"))
                .icon(() -> DRONE_ITEM.get().getDefaultInstance())
                .displayItems((parameters, output) -> {
                    output.accept(DRONE_ITEM.get());
                    output.accept(CONTROLLER.get());
                    output.accept(FPV_GOGGLES.get());
                    output.accept(SWIFT.get());
                    output.accept(SWIFT_BATTERY.get());
                    for (var pod : SWIFT_PODS) output.accept(pod.get());
                    output.accept(MODEM_ITEM.get());
                    output.accept(FIBER_5KM.get());
                    output.accept(CUTTERS.get());
                    output.accept(FIBER_10KM.get());
                    output.accept(FIBER_15KM.get());
                    output.accept(CHUYKA.get());
                    output.accept(CHUYKA_PINK.get());
                    output.accept(MAVIC.get());
                    output.accept(MAVIC_PROMO.get());
                    output.accept(RC_PRO.get());
                    for (var variant : WingVariant.values()) output.accept(variant.aircraftItem());
                    output.accept(LAUNCHER.get());
                    output.accept(WingVariant.GERAN_4.launcherItem());
                    output.accept(LAPTOP.get());
                    output.accept(MONITOR.get());
                    output.accept(VIDEO_CABLE.get());
                    output.accept(GRENADE.get());
                    output.accept(FINNED.get());
                    output.accept(VOG.get());
                    output.accept(IGLA.get());
                    output.accept(IGLA_MISSILE.get());
                    output.accept(CHIPA.get());
                    output.accept(NET.get());
                    output.accept(SKYRANGER.get());
                    output.accept(PANTSIR.get());
                    output.accept(WRENCH.get());
                    output.accept(GERAN_WARHEAD.get());
                }).build());
        TABS.register(bus);
        bus.addListener(FlightControl::register);
    }
}
