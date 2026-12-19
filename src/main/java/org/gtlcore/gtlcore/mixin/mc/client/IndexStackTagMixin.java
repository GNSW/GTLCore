package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.integration.jei.CraftingTagIndex;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemStack.class)
public abstract class IndexStackTagMixin {

    @WrapOperation(method = "copy",
                   at = @At(value = "INVOKE",
                            target = "Lnet/minecraft/nbt/CompoundTag;copy()Lnet/minecraft/nbt/CompoundTag;"))
    private CompoundTag gtlcore$copyIndexTag(CompoundTag source, Operation<CompoundTag> copy) {
        var index = CraftingTagIndex.current();
        if (index == null || !index.compactTags()) return copy.call(source);
        return gtlcore$copyCompound(source);
    }

    // Grindstone and anvil enumeration copy a large number of small nested compounds.
    // Avoid a Guava transformed map and entry wrappers for every field, but still deep-copy.
    @Unique
    private static CompoundTag gtlcore$copyCompound(CompoundTag source) {
        var fields = ((IndexCompoundTagAccessor) (Object) source).gtlcore$entries();
        if (source.getClass() != CompoundTag.class || fields.getClass() != Object2ObjectOpenHashMap.class) return source.copy();
        var result = new Object2ObjectOpenHashMap<String, Tag>(fields.size());
        var iterator = Object2ObjectMaps.fastIterator((Object2ObjectOpenHashMap<String, Tag>) fields);
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var value = entry.getValue();
            result.put(entry.getKey(), value instanceof CompoundTag inner ? gtlcore$copyCompound(inner) : value.copy());
        }
        return IndexCompoundTagAccessor.gtlcore$create(result);
    }

    // JEI creates many short-lived tool stacks with one or two NBT keys. Keep
    // Lithium's map type and let it grow normally if a tool adds more data.
    @WrapOperation(method = { "getOrCreateTag", "getOrCreateTagElement" },
                   at = @At(value = "NEW", target = "()Lnet/minecraft/nbt/CompoundTag;"))
    private CompoundTag gtlcore$indexTag(Operation<CompoundTag> create) {
        var index = CraftingTagIndex.current();
        if (index != null && index.compactTags()) {
            return IndexCompoundTagAccessor.gtlcore$create(new Object2ObjectOpenHashMap<>(2));
        }
        return create.call();
    }
}
