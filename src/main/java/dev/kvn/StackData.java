package dev.kvn;

import com.mojang.serialization.Dynamic;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.function.Consumer;

/** KVN's per-stack state. Always replace the component so inventory synchronization sees edits. */
public final class StackData {
    private static final int LEGACY_VERSION = 3465; // Minecraft 1.20.1

    private StackData() {}

    public static boolean has(ItemStack stack) {
        return stack.has(DataComponents.CUSTOM_DATA);
    }

    static boolean contains(ItemStack stack, String key) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(key);
    }

    public static CompoundTag read(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    static void update(ItemStack stack, Consumer<CompoundTag> change) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, change);
    }

    // Vanilla doesn't traverse stacks embedded in mod-specific entity or item data.
    // Upgrade old Device and Drum/SlotN payloads before parsing their components.
    static CompoundTag upgradeNested(CompoundTag stored) {
        if (!stored.contains("Count", Tag.TAG_BYTE) || stored.contains("components")) return stored;
        var old = new Dynamic<>(NbtOps.INSTANCE, stored);
        int current = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
        return (CompoundTag) DataFixers.getDataFixer().update(References.ITEM_STACK, old, LEGACY_VERSION, current).getValue();
    }
}
