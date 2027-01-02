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
    MOLNIYA_1_LITE("molniya_1_lite", 8, 28.35, -13.1, new Vec3(0, 1.60, -9.12), new Vec3(.88, .20, .74)),
    GERAN_2_WHITE("geran_2_white", 9, 21.69, 2, new Vec3(.018, -1.29, 25.98), new Vec3(1.5, .57, 1.75)),
    GERAN_2_BLACK("geran_2_black", GERAN_2_WHITE),
    GERAN_4("geran_4", 10, 21.69, 2, new Vec3(0, -1.426, 26.542), new Vec3(1.5, .305, 1.75));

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
        // Align the underside of the fuselage with the rail tops. The pod sits inside the channel.
        double clearance = geran() ? (2.0) : geometry == 8 ? .73 : 1.05;
        // Scale the steel frame around the ground, and the aircraft around its shaft.
        // Their different factors meet at the foot of the inclined rest.
        double frameScale = geran() ? Launcher.GERAN_SCALE : 1;
        double lift = (scale - frameScale) * clearance / Math.cos(Math.toRadians(pitch()));
        this.mount = new Vec3(0, (y * frameScale + lift) / 16, z * frameScale / 16);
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
                .sized(geran() ? 1.6f * Launcher.GERAN_SCALE : 1.6f,
                        geran() ? 2.4f * Launcher.GERAN_SCALE : 2.4f).clientTrackingRange(10).build(KvnMod.ID + ":" + frame));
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
    // Model-space seam and limits of the trailing panels, in blocks about the OBJ pivot.
    public record Aileron(double y, double z, double root, double tip, double back, double halfHeight,
                          boolean integral) {}
    private static final Aileron HORNET_EDGE = new Aileron(1.34/16, -.581/16, 8.336667/16, 21.62/16, -1.47/16, .025, true);
    private static final Aileron DARTS_EDGE = new Aileron(.131, .4624872, .712, 1.894, .3515, .027, true);
    private static final Aileron TWIN_EDGE = new Aileron(.131, .43198345, .712, 1.894, .3227, .027, true);
    private static final Aileron MOLNIYA_EDGE = new Aileron(-.0006, .012266, .53533, 1.6104, -.08465, .012, false);
    private static final Aileron GERAN_EDGE = new Aileron(.006, -1.89185, .09747, 2.22564, -2.16679, .078, false);
    private static final Aileron GERAN4_EDGE = new Aileron(.006, -1.51781, .35108, 1.91045, -1.78818, .074, false);

    public Aileron aileron() {
        return switch (this) {
            case HORNET -> HORNET_EDGE;
            case DARTS_WHITE, DARTS_BLACK -> DARTS_EDGE;
            case DARTS_TWIN_WHITE, DARTS_TWIN_BLACK -> TWIN_EDGE;
            case MOLNIYA_1_LITE -> MOLNIYA_EDGE;
            case GERAN_2_WHITE, GERAN_2_BLACK -> GERAN_EDGE;
            case GERAN_4 -> GERAN4_EDGE;
            default -> null;
        };
    }
    /** Distance from the centreline at which a shot-off wing parts from the hull. */
    public double wingRoot() {
        return switch (this) {
            case HORNET -> .42;
            case LANCET -> .3;
            case BULAVA -> .36;
            case DARTS_TWIN_WHITE, DARTS_TWIN_BLACK -> 1.0; // Outboard of the two motors.
            case GERAN_2_WHITE, GERAN_2_BLACK, GERAN_4 -> .62;
            default -> .55;
        };
    }
    /** The tail surfaces behind this plane stay when a wing goes. */
    public double wingBack() {
        return switch (this) {
            case HORNET -> -.6;
            case DARTS_WHITE, DARTS_BLACK, DARTS_TWIN_WHITE, DARTS_TWIN_BLACK, MOLNIYA_1_LITE -> -.45;
            default -> -99;
        };
    }
    /** Severity of hits that one wing takes before it breaks off. A rifle round counts 1 to 3. */
    public int wingStrength() { return geran() ? 12 : 8; }
    public boolean geran() { return geometry == 9 || geometry == 10; }
    public boolean piston() { return geometry == 9; }
    public boolean jet() { return geometry == 10; }
    public boolean fpvWing() {
        return switch (this) {
            case DARTS_WHITE, DARTS_BLACK, DARTS_TWIN_WHITE, DARTS_TWIN_BLACK, MOLNIYA_1_LITE -> true;
            default -> false;
        };
    }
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
