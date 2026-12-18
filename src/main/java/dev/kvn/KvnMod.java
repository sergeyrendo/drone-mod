package dev.kvn;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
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
    private static final RegistryObject<Block> DRONE = BLOCKS.register("drone", DroneBlock::new);
    private static final RegistryObject<Item> DRONE_ITEM = ITEMS.register("drone",
            () -> new BlockItem(DRONE.get(), new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> CONTROLLER = ITEMS.register("controller",
            () -> new Item(new Item.Properties().stacksTo(1)));

    public KvnMod(FMLJavaModLoadingContext context) {
        var bus = context.getModEventBus();
        BLOCKS.register(bus);
        ITEMS.register(bus);
        bus.addListener(this::addItems);
    }

    private void addItems(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(DRONE_ITEM.get());
            event.accept(CONTROLLER.get());
        }
    }
}
