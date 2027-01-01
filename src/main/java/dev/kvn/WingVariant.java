package dev.kvn;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/** Each family shares a rail. Keep the old rail IDs registered for saved worlds. */
public enum WingVariant {
    HORNET("hornet", 2, 6.02, 31.88, -13.1, new Vec3(0, .23, 20.86), new Vec3(1.53, .41, 1.47)),
    LANCET("lancet", 4, 6, 31.29571, -15.36934, new Vec3(-.197, .017, 19.69), new Vec3(.88, .60, 1.49)),
    BULAVA("bulava", 5, 6, 31.83944, -13.34094, new Vec3(0, -.458, 19.05), new Vec3(1.18, .70, 1.32)),
    DARTS_WHITE("darts_white", 6, 28.9, -13.1, new Vec3(3.437, 1.05, 8.31), new Vec3(.96, .29, .76)),
    DARTS_BLACK("darts_black", DARTS_WHITE),
    DARTS_TWIN_WHITE("darts_twin_white", 7, 28.95, -13.1, new Vec3(0, -.013, 11.84), new Vec3(.96, .29, .76)),
    DARTS_TWIN_BLACK("darts_twin_black", DARTS_TWIN_WHITE),
    MOLNIYA_1_LITE("molniya_1_lite", 8, 28.35, -13.1, new Vec3(-.662, .548, 4.38), new Vec3(.88, .20, .74)),
    GERAN_2_WHITE("geran_2_white", 9, 29.72, 2, new Vec3(.018, -1.29, 25.98), new Vec3(1.5, .57, 1.75)),
    GERAN_2_BLACK("geran_2_black", GERAN_2_WHITE),
    GERAN_4("geran_4", 10, 24.37, 2, new Vec3(0, -1.45, 27.3), new Vec3(1.525, .31, 1.8));

    private final String id;
    private final int geometry;
    private final double pivot;
    private final float scale;
    private final Vec3 mount, lens, extents;
    private Supplier<Item> aircraft, launcher;
    private Supplier<EntityType<Hornet>> aircraftType;
    private Supplier<EntityType<Launcher>> launcherType;

    WingVariant(String id, WingVariant original) {
        this.id = id;
        geometry = original.geometry;
        pivot = original.pivot;
        scale = original.scale;
        mount = original.mount;
        lens = original.lens;
        extents = original.extents;
    }

    WingVariant(String id, int geometry, double y, double z, Vec3 lens, Vec3 extents) {
        this(id, geometry, 6, y, z, lens, extents);
    }

    WingVariant(String id, int geometry, double pivot, double y, double z, Vec3 lens, Vec3 extents) {
        this.id = id;
        this.geometry = geometry;
        this.pivot = pivot / 16;
        // aircraft.py bakes this scale into both OBJ vertices and native OBB tables.
        scale = geran() ? 1.5f : geometry >= 6 ? 2f : 1f;
        // Keep the bottom of the enlarged rest on the inclined rails.
        double clearance = geran() ? (geometry == 9 ? 9.65 : 4.55) : geometry == 8 ? .73 : 1.05;
        double lift = (scale - 1) * clearance / Math.cos(Math.toRadians(pitch()));
        this.mount = new Vec3(0, (y + lift) / 16, z / 16);
        this.lens = lens.scale(scale / 16.);
        this.extents = extents.scale(scale);
    }

    void register(DeferredRegister<Item> items, DeferredRegister<EntityType<?>> entities) {
        String frame = id + "_launcher";
        aircraft = items.register(id, () -> new Item(new Item.Properties().stacksTo(1)));
        aircraftType = entities.register(id, () -> EntityType.Builder.<Hornet>of(
                        (type, level) -> new Hornet(type, level, this), MobCategory.MISC)
                .sized(this == HORNET ? 2.6f : (float)(extents.x * 2), this == HORNET ? .8f : (float)(extents.y * 2))
                .clientTrackingRange(12).updateInterval(1).build(KvnMod.ID + ":" + id));
        if (!registersRail()) return;
        launcher = items.register(frame, Launcher.Item::new);
        launcherType = entities.register(frame, () -> EntityType.Builder.<Launcher>of(
                        (type, level) -> new Launcher(type, level, this), MobCategory.MISC)
                .sized(1.6f, 2.4f).clientTrackingRange(10).build(KvnMod.ID + ":" + frame));
    }

    public String id() { return id; }
    // Flight presets are shared. Native collision geometry always follows the mesh.
    public int model() {
        return switch (this) {
            case HORNET -> 2;
            case LANCET, DARTS_WHITE, DARTS_BLACK, MOLNIYA_1_LITE -> 4;
            default -> 5;
        };
    }
    int geometry() { return geometry; }
    public boolean geran() { return geometry == 9 || geometry == 10; }
    public int propellers() { return this == GERAN_4 ? 0 : geometry == 7 ? 2 : 1; }
    public boolean registersRail() { return this == HORNET || this == LANCET || this == BULAVA || this == GERAN_4; }
    public WingVariant rail() { return geran() ? GERAN_4 : HORNET; }
    public double pivot() { return pivot; }
    public float scale() { return scale; }
    public Vec3 lens() { return lens; }
    public Vec3 extents() { return extents; }
    public Vec3 mount() { return mount; }
    public float pitch() { return geran() ? Launcher.GERAN_PITCH : Launcher.PITCH; }
    public Item aircraftItem() { return aircraft.get(); }
    public Item launcherItem() { return registersRail() ? launcher.get() : rail().launcher.get(); }
    public EntityType<Hornet> aircraftType() { return aircraftType.get(); }
    public EntityType<Launcher> launcherType() { return registersRail() ? launcherType.get() : rail().launcherType.get(); }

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
