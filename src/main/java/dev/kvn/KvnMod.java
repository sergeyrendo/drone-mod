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
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

@Mod(KvnMod.ID)
public final class KvnMod {
    public static final String ID = "kvn";
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ID);
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, ID);
    public static final RegistryObject<SoundEvent> IGLA_SEARCH = sound("igla_search");
    public static final RegistryObject<SoundEvent> IGLA_LOCKED = sound("igla_locked");
    public static final RegistryObject<SoundEvent> IGLA_FIRE = sound("igla_fire");
    public static final RegistryObject<SoundEvent> SKY_GUN = sound("sky_gun");
    public static final RegistryObject<SoundEvent> SKY_GUN_FAR = sound("sky_gun_far");
    public static final RegistryObject<SoundEvent> SKY_BLAST = sound("sky_blast");
    public static final RegistryObject<SoundEvent> SKY_BLAST_FAR = sound("sky_blast_far");
    public static final RegistryObject<SoundEvent> SKY_STRIKE = sound("sky_strike");
    public static final RegistryObject<SoundEvent> SKY_METAL = sound("sky_metal");
    public static final RegistryObject<SoundEvent> SKY_START = sound("sky_start");
    public static final RegistryObject<SoundEvent> SKY_IDLE = sound("sky_idle");
    public static final RegistryObject<SoundEvent> SKY_LOAD = sound("sky_load");
    public static final RegistryObject<SoundEvent> SKY_TRACKS = sound("sky_tracks");
    private static final DeferredRegister<ParticleType<?>> PARTICLES = DeferredRegister.create(ForgeRegistries.PARTICLE_TYPES, ID);
    public static final RegistryObject<SimpleParticleType> FLASH = PARTICLES.register("blast_flash", () -> new SimpleParticleType(true));
    public static final RegistryObject<SimpleParticleType> FLAME = PARTICLES.register("blast_flame", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> SMOKE = PARTICLES.register("blast_smoke", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> DEBRIS = PARTICLES.register("blast_debris", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> SPARK = PARTICLES.register("blast_spark", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> SKY_MUZZLE = skyParticle("sky_muzzle");
    public static final RegistryObject<SimpleParticleType> SKY_GLOW = skyParticle("sky_glow");
    public static final RegistryObject<SimpleParticleType> SKY_TRACER = skyParticle("sky_tracer");
    public static final RegistryObject<SimpleParticleType> SKY_PUFF = skyParticle("sky_puff");
    public static final RegistryObject<SimpleParticleType> SKY_HIT = skyParticle("sky_hit");
    public static final RegistryObject<SimpleParticleType> SKY_FRAGMENTS = skyParticle("sky_fragments");
    public static final RegistryObject<SimpleParticleType> SKY_CHIP = skyParticle("sky_chip");
    public static final RegistryObject<SimpleParticleType> SKY_SPLINTER = skyParticle("sky_splinter");
    public static final RegistryObject<SimpleParticleType> SKY_DIRT = skyParticle("sky_dirt");
    public static final RegistryObject<SimpleParticleType> SKY_SHARD = skyParticle("sky_shard");

    private static RegistryObject<SimpleParticleType> skyParticle(String name) {
        return PARTICLES.register(name,() -> new SimpleParticleType(false));
    }
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ID);
    public static final RegistryObject<EntityType<SkyRanger>> SKYRANGER_ENTITY = ENTITIES.register("skyranger_35",
            () -> EntityType.Builder.<SkyRanger>of(SkyRanger::new, MobCategory.MISC)
                    .sized(3.5f, 3.4f).clientTrackingRange(14).updateInterval(1).build("kvn:skyranger_35"));
    public static final RegistryObject<Item> SKYRANGER = ITEMS.register("skyranger_35", SkyRanger.Deploy::new);
    public static final RegistryObject<EntityType<Drone>> FLYING_DRONE = ENTITIES.register("drone",
            () -> EntityType.Builder.<Drone>of(Drone::new, MobCategory.MISC)
                    .sized(0.86f * Drone.SCALE, 0.38f * Drone.SCALE).clientTrackingRange(32).updateInterval(1).build("kvn:drone"));
    // Keep previously placed blocks readable in existing saves.
    public static final RegistryObject<Block> DRONE = BLOCKS.register("drone", DroneBlock::new);
    public static final RegistryObject<Item> DRONE_ITEM = ITEMS.register("drone",
            Handheld.DroneItem::new);
    public static final RegistryObject<Item> CONTROLLER = ITEMS.register("controller",
            Handheld.Radio::new);
    public static final RegistryObject<Item> FPV_GOGGLES = ITEMS.register("fpv_goggles", FpvGoggles::new);
    public static final RegistryObject<Item> CHUYKA = ITEMS.register("chuyka", Chuyka::new);
    public static final RegistryObject<Item> CHUYKA_PINK = ITEMS.register("chuyka_pink", Chuyka::new);
    public static final RegistryObject<EntityType<Mavic>> MAVIC_ENTITY = ENTITIES.register("mavic",
            () -> EntityType.Builder.<Mavic>of(Mavic::new, MobCategory.MISC)
                    .sized(0.71f, 0.26f).clientTrackingRange(10).updateInterval(1).build("kvn:mavic"));
    public static final RegistryObject<EntityType<Grenade>> FALLING_GRENADE = ENTITIES.register("grenade",
            () -> EntityType.Builder.<Grenade>of(Grenade::new, MobCategory.MISC)
                    .sized(0.12f, 0.12f).clientTrackingRange(10).updateInterval(1).build("kvn:grenade"));
    public static final RegistryObject<Item> MAVIC = ITEMS.register("mavic", Handheld.DroneItem::new);
    public static final RegistryObject<Item> MAVIC_PROMO = ITEMS.register("mavic_promo", Handheld.DroneItem::new);
    public static final RegistryObject<Item> RC_PRO = ITEMS.register("rc_pro", Handheld.Radio::new);
    public static final RegistryObject<Item> HORNET = ITEMS.register("hornet", () -> new Item(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> LAUNCHER = ITEMS.register("hornet_launcher", Launcher.Item::new);
    public static final RegistryObject<Item> LAPTOP = ITEMS.register("laptop", Handheld.Radio::new);
    public static final RegistryObject<Item> MONITOR = ITEMS.register("monitor", VideoDevice.MonitorItem::new);
    public static final RegistryObject<Item> VIDEO_CABLE = ITEMS.register("video_cable", () -> new Item(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<EntityType<VideoDevice>> DESK_LAPTOP = ENTITIES.register("laptop",
            () -> EntityType.Builder.<VideoDevice>of(VideoDevice::new, MobCategory.MISC)
                    .sized(0.71f, 0.53f).clientTrackingRange(5).build("kvn:laptop"));
    public static final RegistryObject<EntityType<VideoDevice>> DESK_MONITOR = ENTITIES.register("monitor",
            () -> EntityType.Builder.<VideoDevice>of(VideoDevice::new, MobCategory.MISC)
                    .sized(1.22f, 0.92f).clientTrackingRange(5).build("kvn:monitor"));
    public static final RegistryObject<EntityType<Hornet>> HORNET_ENTITY = ENTITIES.register("hornet",
            () -> EntityType.Builder.<Hornet>of(Hornet::new, MobCategory.MISC)
                    .sized(2.6f, 0.8f).clientTrackingRange(12).updateInterval(1).build("kvn:hornet"));
    public static final RegistryObject<EntityType<Launcher>> LAUNCHER_ENTITY = ENTITIES.register("hornet_launcher",
            () -> EntityType.Builder.<Launcher>of(Launcher::new, MobCategory.MISC)
                    .sized(1.6f, 2.4f).clientTrackingRange(10).build("kvn:hornet_launcher"));
    public static final RegistryObject<Item> GRENADE = ITEMS.register("grenade", () -> new Item(new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> FINNED = ITEMS.register("grenade_finned", () -> new Item(new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> VOG = ITEMS.register("grenade_vog", () -> new Item(new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> IGLA = ITEMS.register("igla", Igla::new);
    public static final RegistryObject<Item> CHIPA = ITEMS.register("chipa", Chipa::new);
    public static final RegistryObject<Item> NET = ITEMS.register("net", () -> new Item(new Item.Properties().stacksTo(16)));
    public static final RegistryObject<EntityType<FlyingNet>> FLYING_NET = ENTITIES.register("flying_net",
            () -> EntityType.Builder.<FlyingNet>of(FlyingNet::new, MobCategory.MISC)
                    .sized(0.3f, 0.3f).clientTrackingRange(8).updateInterval(1).noSave().build("kvn:flying_net"));
    public static final RegistryObject<Item> IGLA_MISSILE = ITEMS.register("igla_missile", () -> new Item(new Item.Properties().stacksTo(8)));
    public static final RegistryObject<EntityType<IglaMissile>> FLYING_MISSILE = ENTITIES.register("igla_missile",
            () -> EntityType.Builder.<IglaMissile>of(IglaMissile::new, MobCategory.MISC)
                    .sized(0.13f, 0.13f).clientTrackingRange(10).updateInterval(1).noSave().build("kvn:igla_missile"));

    private static RegistryObject<SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(ID, name)));
    }

    public KvnMod(FMLJavaModLoadingContext context) {
        var bus = context.getModEventBus();
        BLOCKS.register(bus);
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
                    output.accept(CHUYKA.get());
                    output.accept(CHUYKA_PINK.get());
                    output.accept(MAVIC.get());
                    output.accept(MAVIC_PROMO.get());
                    output.accept(RC_PRO.get());
                    output.accept(HORNET.get());
                    output.accept(LAUNCHER.get());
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
                }).build());
        TABS.register(bus);
        FlightControl.register();
    }
}
