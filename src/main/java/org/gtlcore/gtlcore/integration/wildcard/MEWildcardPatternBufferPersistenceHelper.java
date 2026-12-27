package org.gtlcore.gtlcore.integration.wildcard;

import org.gtlcore.gtlcore.api.item.tool.ae2.patternTool.RecipeStackHelper;
import org.gtlcore.gtlcore.integration.ae2.AEUtils;
import org.gtlcore.gtlcore.utils.Registries;

import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;

import com.lowdragmc.lowdraglib.side.fluid.FluidStack;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

final class MEWildcardPatternBufferPersistenceHelper {

    private static final String DYNAMIC_SLOTS_KEY = "wildcardDynamicSlots";
    private static final String RECIPE_ID_KEY = "recipeId";
    private static final String PATTERN_INPUTS_KEY = "patternInputs";
    private static final String PATTERN_OUTPUTS_KEY = "patternOutputs";
    private static final String SLOT_DATA_KEY = "slot";

    private final Int2ObjectMap<PatternSignature> slotSignatures = new Int2ObjectOpenHashMap<>();
    // Expansion can be deferred until the world is available. Preserve every
    // entry, including patterns with identical products, across another save.
    private ListTag pending = new ListTag();

    void clearPatternIndex() {
        slotSignatures.clear();
    }

    void refundPending(Consumer<List<CompoundTag>> refundSlots) {
        if (pending.isEmpty()) return;
        List<CompoundTag> discarded = new ArrayList<>();
        for (int i = 0; i < pending.size(); i++) {
            var entry = pending.getCompound(i);
            if (entry.contains(SLOT_DATA_KEY, Tag.TAG_COMPOUND)) discarded.add(entry.getCompound(SLOT_DATA_KEY));
        }
        pending.clear();
        if (!discarded.isEmpty()) refundSlots.accept(discarded);
    }

    void indexPattern(IPatternDetails pattern, int slot) {
        slotSignatures.put(slot, PatternSignature.of(pattern));
    }

    void save(CompoundTag tag, int slotCount, IntPredicate isSlotActive, IntFunction<CompoundTag> serializeSlot,
              IntPredicate hasRecipeCache, Int2ReferenceMap<GTRecipe> recipeCacheMap) {
        if (!pending.isEmpty()) {
            tag.put(DYNAMIC_SLOTS_KEY, pending.copy());
            return;
        }
        ListTag slotEntries = new ListTag();
        for (int slot = 0; slot < slotCount; slot++) {
            boolean saveSlotData = isSlotActive.test(slot);
            boolean saveRecipeCache = hasRecipeCache.test(slot);
            if (!saveSlotData && !saveRecipeCache) continue;

            PatternSignature signature = slotSignatures.get(slot);
            if (signature == null) continue;

            CompoundTag slotData = saveSlotData ? serializeSlot.apply(slot) : null;
            boolean hasSlotData = slotData != null && !slotData.isEmpty();

            GTRecipe cachedRecipe = saveRecipeCache ? recipeCacheMap.get(slot) : null;
            boolean hasRecipeId = cachedRecipe != null && cachedRecipe.id != null;
            if (!hasSlotData && !hasRecipeId) continue;

            CompoundTag slotEntry = new CompoundTag();
            slotEntry.put(PATTERN_INPUTS_KEY, AEUtils.createListTag(AEKey::toTagGeneric, signature.inputs()));
            slotEntry.put(PATTERN_OUTPUTS_KEY, AEUtils.createListTag(AEKey::toTagGeneric, signature.outputs()));
            if (hasSlotData) slotEntry.put(SLOT_DATA_KEY, slotData);
            if (hasRecipeId) slotEntry.putString(RECIPE_ID_KEY, cachedRecipe.id.toString());
            slotEntries.add(slotEntry);
        }
        if (!slotEntries.isEmpty()) tag.put(DYNAMIC_SLOTS_KEY, slotEntries);
    }

    void load(CompoundTag tag) {
        pending = tag.getList(DYNAMIC_SLOTS_KEY, Tag.TAG_COMPOUND).copy();
    }

    void restore(Int2ReferenceMap<GTRecipe> recipeCacheMap,
                 BiConsumer<Integer, CompoundTag> deserializeSlot,
                 Consumer<List<CompoundTag>> refundSlots) {
        if (pending.isEmpty()) return;

        // Slot order can change when a material is added or blacklisted.
        // Old tags only identify products. Accept those only if unambiguous.
        Map<PatternSignature, Integer> exact = new HashMap<>();
        Map<Object2LongMap<AEKey>, Integer> legacy = new HashMap<>();
        for (var indexed : slotSignatures.int2ObjectEntrySet()) {
            var signature = indexed.getValue();
            int slot = indexed.getIntKey();
            exact.merge(signature, slot, (a, b) -> -1);
            legacy.merge(signature.outputs(), slot, (a, b) -> -1);
        }
        var claimed = new HashSet<Integer>();
        List<CompoundTag> discarded = new ArrayList<>();
        for (int i = 0; i < pending.size(); i++) {
            var entry = pending.getCompound(i);
            var outputs = readStackMap(entry, PATTERN_OUTPUTS_KEY);
            int slot = -1;
            if (outputs != null && !outputs.isEmpty()) {
                if (entry.contains(PATTERN_INPUTS_KEY)) {
                    var inputs = readStackMap(entry, PATTERN_INPUTS_KEY);
                    if (inputs != null) slot = exact.getOrDefault(new PatternSignature(inputs, outputs), -1);
                } else {
                    slot = legacy.getOrDefault(outputs, -1);
                }
            }
            boolean hasData = entry.contains(SLOT_DATA_KEY, Tag.TAG_COMPOUND);
            if (slot < 0 || !claimed.add(slot)) {
                if (hasData) discarded.add(entry.getCompound(SLOT_DATA_KEY));
                continue;
            }

            if (hasData) deserializeSlot.accept(slot, entry.getCompound(SLOT_DATA_KEY));
            ResourceLocation id = readRecipeId(entry);
            if (id != null && Registries.getRecipeManager().byKey(id).orElse(null) instanceof GTRecipe recipe &&
                    slotSignatures.get(slot).matches(recipe)) {
                recipeCacheMap.put(slot, recipe);
            }
        }
        pending.clear();
        if (!discarded.isEmpty()) refundSlots.accept(discarded);
    }

    @Nullable
    private static Object2LongMap<AEKey> readStackMap(CompoundTag tag, String name) {
        if (!tag.contains(name, Tag.TAG_LIST)) return null;
        ListTag entries = tag.getList(name, Tag.TAG_COMPOUND);
        Object2LongOpenHashMap<AEKey> map = new Object2LongOpenHashMap<>();
        AEUtils.loadInventory(entries, AEKey::fromTagGeneric, map);
        return map.size() == entries.size() ? map : null;
    }

    private static Object2LongMap<AEKey> toPatternInputMap(IPatternDetails pattern) {
        Object2LongOpenHashMap<AEKey> inputs = new Object2LongOpenHashMap<>();
        for (IPatternDetails.IInput input : pattern.getInputs()) {
            GenericStack[] possibleInputs = input.getPossibleInputs();
            if (possibleInputs.length == 0) continue;

            GenericStack stack = possibleInputs[0];
            inputs.addTo(stack.what(), stack.amount() * input.getMultiplier());
        }
        return inputs;
    }

    private static Object2LongMap<AEKey> toPatternOutputMap(IPatternDetails pattern) {
        Object2LongOpenHashMap<AEKey> map = new Object2LongOpenHashMap<>();
        for (GenericStack stack : pattern.getOutputs()) {
            map.addTo(stack.what(), stack.amount());
        }
        return map;
    }

    private static Object2LongMap<AEKey> toRecipeInputMap(GTRecipe recipe) {
        Object2LongOpenHashMap<AEKey> inputs = new Object2LongOpenHashMap<>();
        for (var content : recipe.getInputContents(ItemRecipeCapability.CAP)) {
            if (content.chance <= 0) continue;
            ItemStack stack = ItemRecipeCapability.CAP.of(content.getContent()).kjs$getFirst();
            if (!stack.isEmpty()) inputs.addTo(AEItemKey.of(stack), stack.getCount());
        }
        for (var content : recipe.getInputContents(FluidRecipeCapability.CAP)) {
            if (content.chance <= 0) continue;
            FluidStack[] stacks = FluidRecipeCapability.CAP.of(content.getContent()).getStacks();
            FluidStack stack = stacks != null && stacks.length > 0 ? stacks[0] : FluidStack.empty();
            if (!stack.isEmpty()) inputs.addTo(AEFluidKey.of(stack.getFluid()), stack.getAmount());
        }
        return inputs;
    }

    private static Object2LongMap<AEKey> toRecipeOutputMap(GTRecipe recipe) {
        Object2LongOpenHashMap<AEKey> outputs = new Object2LongOpenHashMap<>();
        for (ItemStack stack : RecipeStackHelper.getOutputItemStacksFromRecipe(recipe)) {
            if (!stack.isEmpty()) outputs.addTo(AEItemKey.of(stack), stack.getCount());
        }
        for (FluidStack stack : RecipeStackHelper.getOutputFluidStacksFromRecipe(recipe)) {
            if (!stack.isEmpty()) outputs.addTo(AEFluidKey.of(stack.getFluid()), stack.getAmount());
        }
        return outputs;
    }

    @Nullable
    private static ResourceLocation readRecipeId(CompoundTag tag) {
        return tag.contains(RECIPE_ID_KEY, Tag.TAG_STRING) ? readRecipeId(tag.getString(RECIPE_ID_KEY)) : null;
    }

    @Nullable
    private static ResourceLocation readRecipeId(String value) {
        try {
            return new ResourceLocation(value);
        } catch (Exception ignored) {
            return null;
        }
    }

    private record PatternSignature(Object2LongMap<AEKey> inputs, Object2LongMap<AEKey> outputs) {

        private static PatternSignature of(IPatternDetails pattern) {
            return new PatternSignature(toPatternInputMap(pattern), toPatternOutputMap(pattern));
        }

        private boolean matches(GTRecipe recipe) {
            return inputs.equals(toRecipeInputMap(recipe)) && outputs.equals(toRecipeOutputMap(recipe));
        }
    }
}
