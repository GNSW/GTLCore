package org.gtlcore.gtlcore.integration.jei;

import org.gtlcore.gtlcore.mixin.mc.client.IndexCompoundTagAccessor;

import com.gregtechceu.gtceu.core.mixins.IngredientAccessor;
import com.gregtechceu.gtceu.core.mixins.TagValueAccessor;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.Ingredient;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.library.gui.recipes.supplier.builder.IngredientSlotBuilder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One vanilla registration pass. Never share mutable ItemStacks or retain a world's tags. */
public final class CraftingTagIndex implements AutoCloseable {

    private static final ThreadLocal<CraftingTagIndex> ACTIVE = new ThreadLocal<>();

    private final Map<TagKey<Item>, List<ITypedIngredient<?>>> expanded = new HashMap<>();
    private final CraftingTagIndex previous = ACTIVE.get();
    private final boolean compactTags = ((IndexCompoundTagAccessor) (Object) new CompoundTag())
            .gtlcore$entries().getClass() == Object2ObjectOpenHashMap.class;

    public boolean compactTags() {
        return compactTags;
    }

    public CraftingTagIndex() {
        ACTIVE.set(this);
    }

    public static CraftingTagIndex current() {
        return ACTIVE.get();
    }

    @Override
    public void close() {
        if (previous == null) ACTIVE.remove();
        else ACTIVE.set(previous);
    }

    public boolean add(IngredientSlotBuilder slot, Ingredient ingredient) {
        if (ingredient.getClass() != Ingredient.class) return false;
        var values = ((IngredientAccessor) ingredient).getValues();
        if (values.length != 1 || !(values[0] instanceof TagValueAccessor tag)) return false;
        var key = tag.getTag();
        var cached = expanded.get(key);
        if (cached != null) {
            slot.addTypedIngredients(cached);
        } else {
            // A JEI supplier merges all input slots. Record only this tag's contribution.
            int start = slot.getAllIngredients().size();
            slot.addIngredients(ingredient);
            var all = slot.getAllIngredients();
            expanded.put(key, List.copyOf(all.subList(start, all.size())));
        }
        return true;
    }
}
