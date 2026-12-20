package dev.kvn;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;

public final class Drum extends SimpleContainer {
    public static final int SIZE = 5;
    private static final float[] X = {-0.58074f, -2.25569f, -0.81335f, 1.75301f, 1.89677f};
    private static final float[] Y = {0.96193f, 3.02271f, 5.25250f, 4.56979f, 1.91807f};

    public static float x(int slot) { return X[slot]; }
    public static float y(int slot) { return Y[slot]; }
    private static final int[] DEFAULTS = {1, 2, 3, 1, 2};

    public Drum() {
        super(SIZE);
    }

    public static int type(ItemStack stack) {
        if (stack.is(KvnMod.GRENADE.get())) return 1;
        if (stack.is(KvnMod.FINNED.get())) return 2;
        if (stack.is(KvnMod.VOG.get())) return 3;
        return 0;
    }

    public static ItemStack round(int type) {
        return switch (type) {
            case 1 -> new ItemStack(KvnMod.GRENADE.get());
            case 2 -> new ItemStack(KvnMod.FINNED.get());
            case 3 -> new ItemStack(KvnMod.VOG.get());
            default -> ItemStack.EMPTY;
        };
    }

    @Override public int getMaxStackSize() { return 1; }
    @Override public boolean canPlaceItem(int slot, ItemStack stack) { return type(stack) != 0; }

    // Only the visual layout crosses the entity-data channel, two bits per socket.
    int layout() {
        int layout = 0;
        for (int i = 0; i < SIZE; i++) layout |= type(getItem(i)) << (2*i);
        return layout;
    }

    public static int count(int layout) {
        if (layout < 0) return -1;
        int n = 0;
        for (int i = 0; i < SIZE; i++) if (slotType(layout, i) != 0) n++;
        return n;
    }

    public static int slotType(int layout, int slot) {
        return layout < 0 ? 0 : (layout >> (2*slot)) & 3;
    }

    public static int itemLayout(ItemStack stack) {
        var tag = stack.getTag();
        if (tag != null && tag.contains("Layout")) return tag.getInt("Layout") & 1023;
        return legacy(tag != null && tag.contains("Load") ? tag.getInt("Load") : SIZE);
    }

    private static int legacy(int count) {
        int result = 0;
        for (int i = 0; i < Mth.clamp(count, 0, SIZE); i++) result |= DEFAULTS[i] << (2*i);
        return result;
    }

    void read(CompoundTag tag) {
        // Old saves only stored the count and showed the first N original meshes.
        int fallback = tag.contains("Layout") ? tag.getInt("Layout") : legacy(tag.contains("Load") ? tag.getInt("Load") : SIZE);
        CompoundTag contents = tag.getCompound("Drum");
        for (int i = 0; i < SIZE; i++) {
            String key = "Slot" + i;
            ItemStack stack = !tag.contains("Drum") ? round(slotType(fallback, i))
                    : contents.contains(key) ? ItemStack.of(contents.getCompound(key)) : ItemStack.EMPTY;
            setItem(i, type(stack) == 0 ? ItemStack.EMPTY : stack.copyWithCount(1));
        }
    }

    void write(CompoundTag tag) {
        CompoundTag contents = new CompoundTag();
        for (int i = 0; i < SIZE; i++) {
            if (!getItem(i).isEmpty()) contents.put("Slot" + i, getItem(i).save(new CompoundTag()));
        }
        tag.put("Drum", contents);
        tag.putInt("Layout", layout());
        tag.putInt("Load", count(layout()));
    }
}
