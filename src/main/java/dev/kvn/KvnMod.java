package dev.kvn;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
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
<<<<<<< Updated upstream
    private static final RegistryObject<Block> DRONE = BLOCKS.register("drone", DroneBlock::new);
    public static final RegistryObject<Item> DRONE_ITEM = ITEMS.register("drone",
            () -> new BlockItem(DRONE.get(), new Item.Properties().stacksTo(1)));
=======
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ID);
    public static final RegistryObject<EntityType<Drone>> FLYING_DRONE = ENTITIES.register("drone",
            () -> EntityType.Builder.<Drone>of(Drone::new, MobCategory.MISC)
                    .sized(0.86f, 0.38f).clientTrackingRange(10).updateInterval(1).build("kvn:drone"));
    // Keep previously placed blocks readable in existing saves.
    public static final RegistryObject<Block> DRONE = BLOCKS.register("drone", DroneBlock::new);
    public static final RegistryObject<Item> DRONE_ITEM = ITEMS.register("drone",
            Handheld.DroneItem::new);
>>>>>>> Stashed changes
    public static final RegistryObject<Item> CONTROLLER = ITEMS.register("controller",
            Handheld.Radio::new);

    public KvnMod(FMLJavaModLoadingContext context) {
        var bus = context.getModEventBus();
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        TABS.register("fpv", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.kvn.fpv"))
                .icon(() -> DRONE_ITEM.get().getDefaultInstance())
                .displayItems((parameters, output) -> {
                    output.accept(DRONE_ITEM.get());
                    output.accept(CONTROLLER.get());
                }).build());
        TABS.register(bus);
        FlightControl.register();
    }
}
