package dev.kvn;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/** All aircraft share a rail. Keep the old rail IDs registered for saved worlds. */
public enum WingVariant {
    HORNET("hornet", 2, 6.02, 31.88, -13.1, new Vec3(0, .23, 20.86), new Vec3(1.53, .41, 1.47)),
    LANCET("lancet", 4, 6, 31.29571, -15.36934, new Vec3(-.197, .017, 19.69), new Vec3(.88, .60, 1.49)),
    BULAVA("bulava", 5, 6, 31.83944, -13.34094, new Vec3(0, -.458, 19.05), new Vec3(1.18, .70, 1.32));

    private final String id;
    private final int model;
    private final double pivot;
    private final Vec3 mount, lens, extents;
    private Supplier<Item> aircraft, launcher;
    private Supplier<EntityType<Hornet>> aircraftType;
    private Supplier<EntityType<Launcher>> launcherType;

    WingVariant(String id, int model, double pivot, double y, double z, Vec3 lens, Vec3 extents) {
        this.id = id;
        this.model = model;
        this.pivot = pivot / 16;
        this.mount = new Vec3(0, y / 16, z / 16);
        this.lens = lens.scale(1. / 16);
        this.extents = extents;
    }

    void register(DeferredRegister<Item> items, DeferredRegister<EntityType<?>> entities) {
        String frame = id + "_launcher";
        aircraft = items.register(id, () -> new Item(new Item.Properties().stacksTo(1)));
        launcher = items.register(frame, Launcher.Item::new);
        aircraftType = entities.register(id, () -> EntityType.Builder.<Hornet>of(
                        (type, level) -> new Hornet(type, level, this), MobCategory.MISC)
                .sized(this == HORNET ? 2.6f : (float)(extents.x * 2), this == HORNET ? .8f : (float)(extents.y * 2))
                .clientTrackingRange(12).updateInterval(1).build(KvnMod.ID + ":" + id));
        launcherType = entities.register(frame, () -> EntityType.Builder.<Launcher>of(
                        (type, level) -> new Launcher(type, level, this), MobCategory.MISC)
                .sized(1.6f, 2.4f).clientTrackingRange(10).build(KvnMod.ID + ":" + frame));
    }

    public String id() { return id; }
    public int model() { return model; }
    public double pivot() { return pivot; }
    public Vec3 lens() { return lens; }
    public Vec3 extents() { return extents; }
    public Vec3 mount() { return mount; }
    public float pitch() { return Launcher.PITCH; }
    public Item aircraftItem() { return aircraft.get(); }
    public Item launcherItem() { return launcher.get(); }
    public EntityType<Hornet> aircraftType() { return aircraftType.get(); }
    public EntityType<Launcher> launcherType() { return launcherType.get(); }

    private static final WingVariant[] AIRCRAFT = values();

    public static WingVariant aircraft(ItemStack stack) {
        if (!stack.isEmpty()) {
            for (var variant : AIRCRAFT) if (stack.is(variant.aircraftItem())) return variant;
        }
        return null;
    }

    public static boolean isEquipment(ItemStack stack) {
        return stack.getItem() instanceof Launcher.Item || aircraft(stack) != null;
    }
}
