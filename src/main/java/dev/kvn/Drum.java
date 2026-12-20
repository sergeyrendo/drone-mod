package dev.kvn;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;

public final class Drum extends SimpleContainer {
    public static final int SIZE = 5;
    private static final float[] X = {-0.58074f, -2.25569f, -0.81335f, 1.75301f, 1.89677f};
    private static final float[] Y = {0.96193f, 3.02271f, 5.25250f, 4.56979f, 1.91807f};

    public static float x(int slot) { return X[slot]; }
    public static float y(int slot) { return Y[slot]; }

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
        return NativeCommon.drumCount(layout);
    }

    public static int slotType(int layout, int slot) {
        return NativeCommon.slotType(layout, slot);
    }

    public static int itemLayout(ItemStack stack) {
        var tag = StackData.read(stack);
        if (tag.contains("Layout")) return tag.getInt("Layout") & 1023;
        return NativeCommon.legacyLayout(tag.contains("Load") ? tag.getInt("Load") : SIZE);
    }

    void read(CompoundTag tag, HolderLookup.Provider registries) {
        // Old saves only stored the count and showed the first N original meshes.
        int fallback = tag.contains("Layout") ? tag.getInt("Layout")
                : NativeCommon.legacyLayout(tag.contains("Load") ? tag.getInt("Load") : SIZE);
        CompoundTag contents = tag.getCompound("Drum");
        for (int i = 0; i < SIZE; i++) {
            String key = "Slot" + i;
            ItemStack stack = !tag.contains("Drum") ? round(slotType(fallback, i))
                    : ItemStack.parseOptional(registries, StackData.upgradeNested(contents.getCompound(key)));
            setItem(i, type(stack) == 0 ? ItemStack.EMPTY : stack.copyWithCount(1));
        }
    }

    void write(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag contents = new CompoundTag();
        for (int i = 0; i < SIZE; i++) {
            if (!getItem(i).isEmpty()) contents.put("Slot" + i, getItem(i).save(registries));
        }
        tag.put("Drum", contents);
        tag.putInt("Layout", layout());
        tag.putInt("Load", count(layout()));
    }
}
