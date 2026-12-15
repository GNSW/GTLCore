package org.gtlcore.gtlcore.integration.jei;

import org.gtlcore.gtlcore.common.data.GTLRecipeTypes;
import org.gtlcore.gtlcore.mixin.gtm.gui.RecipeItemMapper;
import org.gtlcore.gtlcore.mixin.gtm.gui.RecipeUIAccessor;

import com.gregtechceu.gtceu.api.capability.recipe.*;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.recipe.ui.GTRecipeTypeUI;
import com.gregtechceu.gtceu.common.data.GTRecipeTypes;
import com.gregtechceu.gtceu.common.recipe.condition.DimensionCondition;
import com.gregtechceu.gtceu.config.ConfigHolder;
import com.gregtechceu.gtceu.integration.GTRecipeWidget;

import com.lowdragmc.lowdraglib.gui.editor.annotation.ConfigSetter;
import com.lowdragmc.lowdraglib.gui.ingredient.IRecipeIngredientSlot;
import com.lowdragmc.lowdraglib.gui.widget.SlotWidget;
import com.lowdragmc.lowdraglib.gui.widget.TankWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;
import com.lowdragmc.lowdraglib.jei.IngredientIO;
import com.lowdragmc.lowdraglib.side.fluid.FluidStack;
import com.lowdragmc.lowdraglib.side.fluid.IFluidTransfer;
import com.lowdragmc.lowdraglib.side.item.IItemTransfer;
import com.lowdragmc.lowdraglib.utils.TagOrCycleFluidTransfer;
import com.lowdragmc.lowdraglib.utils.TagOrCycleItemStackTransfer;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

import com.google.common.collect.HashBasedTable;
import com.google.common.collect.Table;
import com.mojang.datafixers.util.Pair;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IClickableIngredient;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Reflection data for one GT recipe registration. Never share widgets, textures or their NBT. */
public final class RecipeWidgetMetadata implements AutoCloseable {

    private static final ThreadLocal<RecipeWidgetMetadata> CURRENT = new ThreadLocal<>();

    private final RecipeWidgetMetadata previous;
    private final Map<Class<?>, Method[]> setters = new IdentityHashMap<>();
    private final Map<Class<?>, Field[]> fields = new IdentityHashMap<>();
    private final Map<GTRecipeType, Boolean> standardSlots = new IdentityHashMap<>();

    private RecipeWidgetMetadata(RecipeWidgetMetadata previous) {
        this.previous = previous;
    }

    public static RecipeWidgetMetadata open() {
        var metadata = new RecipeWidgetMetadata(CURRENT.get());
        CURRENT.set(metadata);
        return metadata;
    }

    public static boolean canIndex(GTRecipe recipe) {
        if (CURRENT.get() == null) return false;
        // GTRecipeWidget renders ordinary conditions as text. Dimension markers are
        // searchable ingredient slots, so those still need the full layout.
        for (var condition : recipe.conditions) {
            if (condition instanceof DimensionCondition) return false;
        }
        var ui = recipe.recipeType.getRecipeUI();
        var extra = ((RecipeUIAccessor) ui).gtlcore$getUiBuilder();
        if (extra == null) return true;
        // Only these builders append a coil slot independently of the existing controls.
        // Leave third-party replacements and layouts that edit other slots untouched.
        var owner = extra.getClass().getNestHost();
        return owner == GTLRecipeTypes.class || (owner == GTRecipeTypes.class && recipe.recipeType == GTRecipeTypes.BLAST_RECIPES);
    }

    public static boolean index(GTRecipeWidget widget, GTRecipe recipe, IRecipeLayoutBuilder builder) {
        var cache = CURRENT.get();
        if (cache == null) return false;
        var ui = recipe.recipeType.getRecipeUI();
        SlotWidget coil = null;
        if (((RecipeUIAccessor) ui).gtlcore$getUiBuilder() != null) {
            var size = ui.getJEISize();
            var extras = new WidgetGroup(0, 0, size.width, size.height);
            ui.appendJEIUI(recipe, extras);
            var slots = extras.getContainedWidgets(false);
            if (slots.size() != 1 || !(slots.get(0) instanceof SlotWidget slot) ||
                    slot.getIngredientIO() != IngredientIO.RENDER_ONLY)
                return false;
            coil = slot;
        }
        if (!indexTransfers(widget, recipe, builder, cache)) return false;
        if (coil != null) addSlot(builder, RecipeIngredientRole.RENDER_ONLY, coil.getXEIIngredients());
        return true;
    }

    private static boolean indexTransfers(GTRecipeWidget widget, GTRecipe recipe, IRecipeLayoutBuilder builder,
                                          RecipeWidgetMetadata cache) {
        // Only the ingredient index needs this shortcut. Scanner outputs and research
        // slots depend on the whole recipe and must still use GT's storage builder.
        if (!recipe.recipeType.isHasResearchSlot() && !recipe.recipeType.isScanner() &&
                Boolean.TRUE.equals(cache.standardSlots.get(recipe.recipeType)) &&
                widget.getClass() == GTRecipeWidget.class &&
                energyOnly(recipe.tickInputs) && energyOnly(recipe.tickOutputs) &&
                standardContents(recipe.inputs) && standardContents(recipe.outputs)) {
            indexContents(builder, recipe, recipe.inputs, IO.IN, RecipeIngredientRole.INPUT);
            indexContents(builder, recipe, recipe.outputs, IO.OUT, RecipeIngredientRole.OUTPUT);
            return true;
        }
        // Reuse GT's ingredient expansion and LDLib's exact tag, NBT and fluid conversions.
        var storage = HashBasedTable.<IO, RecipeCapability<?>, Object>create();
        widget.collectStorage(storage, HashBasedTable.create(), recipe);
        if (!cache.standardSlots.computeIfAbsent(recipe.recipeType, type -> hasStandardSlots(recipe, storage))) return false;
        for (var cell : storage.cellSet()) {
            if (cell.getColumnKey() != ItemRecipeCapability.CAP && cell.getColumnKey() != FluidRecipeCapability.CAP &&
                    cell.getColumnKey().doRenderSlot)
                return false;
        }
        var inputs = storage.get(IO.IN, ItemRecipeCapability.CAP);
        int maxItems = recipe.recipeType.getMaxInputs(ItemRecipeCapability.CAP);
        if (recipe.recipeType.isHasResearchSlot() && (!(inputs instanceof IItemTransfer items) || items.getSlots() != maxItems)) return false;
        add(builder, inputs, storage.get(IO.IN, FluidRecipeCapability.CAP),
                RecipeIngredientRole.INPUT, maxItems,
                recipe.recipeType.getMaxInputs(FluidRecipeCapability.CAP));
        if (recipe.recipeType.isHasResearchSlot() && ConfigHolder.INSTANCE.machines.enableResearch && !recipe.conditions.isEmpty()) {
            // The binding after the regular inputs comes from GT's research condition.
            // Use the same capability as the real layout for config, data sticks and NBT.
            var slot = new SlotWidget();
            var holder = new GTRecipeTypeUI.RecipeHolder(() -> 0, storage, recipe.data.copy(), recipe.conditions, false, false);
            ItemRecipeCapability.CAP.applyWidgetInfo(slot, maxItems, true, IO.IN, holder, recipe.recipeType, recipe, null, inputs);
            addSlot(builder, RecipeIngredientRole.INPUT, slot.getXEIIngredients());
        }
        add(builder, storage.get(IO.OUT, ItemRecipeCapability.CAP), storage.get(IO.OUT, FluidRecipeCapability.CAP),
                RecipeIngredientRole.OUTPUT, recipe.recipeType.getMaxOutputs(ItemRecipeCapability.CAP),
                recipe.recipeType.getMaxOutputs(FluidRecipeCapability.CAP));
        return true;
    }

    private static boolean energyOnly(Map<RecipeCapability<?>, List<Content>> ticking) {
        return ticking.isEmpty() || (ticking.size() == 1 && ticking.containsKey(EURecipeCapability.CAP));
    }

    private static boolean standardContents(Map<RecipeCapability<?>, List<Content>> contents) {
        for (var cap : contents.keySet()) {
            if (cap != ItemRecipeCapability.CAP && cap != FluidRecipeCapability.CAP) return false;
        }
        return true;
    }

    private static void indexContents(IRecipeLayoutBuilder builder, GTRecipe recipe, Map<RecipeCapability<?>, List<Content>> contents,
                                      IO io, RecipeIngredientRole role) {
        if (contents.isEmpty()) return;
        var type = recipe.recipeType;
        var item = ItemRecipeCapability.CAP;
        var fluid = FluidRecipeCapability.CAP;
        int items = io == IO.IN ? type.getMaxInputs(item) : type.getMaxOutputs(item);
        int fluids = io == IO.IN ? type.getMaxInputs(fluid) : type.getMaxOutputs(fluid);
        // Map each occupied slot through GT once. An IngredientSupplierBuilder discards
        // slot coordinates, so no transfer, null padding or widget tree is needed.
        IRecipeSlotBuilder index = null;
        var itemContents = contents.get(item);
        if (itemContents != null) {
            for (int i = 0, n = Math.min(items, itemContents.size()); i < n; i++) {
                var mapped = RecipeItemMapper.gtlcore$mapItem(item.of(itemContents.get(i).getContent()));
                var stacks = mapped.map(RecipeWidgetMetadata::expandItems, Function.identity());
                index = addItems(builder, role, index, stacks);
            }
        }
        var fluidContents = contents.get(fluid);
        if (fluidContents != null) {
            for (int i = 0, n = Math.min(fluids, fluidContents.size()); i < n; i++) {
                var mapped = FluidRecipeCapability.mapFluid(fluid.of(fluidContents.get(i).getContent()));
                var stacks = mapped.map(RecipeWidgetMetadata::expandFluids, Function.identity());
                index = addFluids(builder, role, index, stacks);
            }
        }
    }

    private static IRecipeSlotBuilder addItems(IRecipeLayoutBuilder builder, RecipeIngredientRole role,
                                               IRecipeSlotBuilder index, List<ItemStack> stacks) {
        if (stacks == null || stacks.isEmpty() || stacks.get(displayed(stacks.size())).isEmpty()) return index;
        for (var stack : stacks) {
            if (stack.isEmpty()) continue;
            if (index == null) index = builder.addSlot(role);
            index.addItemStack(stack);
        }
        return index;
    }

    private static IRecipeSlotBuilder addFluids(IRecipeLayoutBuilder builder, RecipeIngredientRole role,
                                                IRecipeSlotBuilder index, List<FluidStack> stacks) {
        if (stacks == null || stacks.isEmpty() || stacks.get(displayed(stacks.size())).isEmpty()) return index;
        for (var stack : stacks) {
            if (stack.isEmpty()) continue;
            if (index == null) index = builder.addSlot(role);
            index.addFluidStack(stack.getFluid(), stack.getAmount(), stack.getTag());
        }
        return index;
    }

    // LDLib tests the visible stack before exposing the full cycle to JEI.
    private static int displayed(int count) {
        return count == 1 ? 0 : Math.abs((int) (System.currentTimeMillis() / 1000) % count);
    }

    private static List<ItemStack> expandItems(List<Pair<TagKey<Item>, Integer>> tags) {
        var stacks = new ArrayList<ItemStack>();
        for (var entry : tags) {
            var members = BuiltInRegistries.ITEM.getTag(entry.getFirst()).orElse(null);
            if (members != null) {
                for (var holder : members) stacks.add(new ItemStack(holder.value(), entry.getSecond()));
            }
        }
        return stacks;
    }

    private static List<FluidStack> expandFluids(List<Pair<TagKey<Fluid>, Long>> tags) {
        var stacks = new ArrayList<FluidStack>();
        for (var entry : tags) {
            var members = BuiltInRegistries.FLUID.getTag(entry.getFirst()).orElse(null);
            if (members != null) {
                for (var holder : members) stacks.add(FluidStack.create(holder.value(), entry.getSecond()));
            }
        }
        return stacks;
    }

    // An NBT template can move or omit slots. Check the static slot bindings once per type and
    // registration, and leave extra, duplicate or non-standard slots to GT's layout code.
    private static boolean hasStandardSlots(GTRecipe recipe, Table<IO, RecipeCapability<?>, Object> storage) {
        var type = recipe.recipeType;
        var ui = type.getRecipeUI();
        if (!ui.hasCustomUI()) return !type.isHasResearchSlot();
        var template = ui.createUITemplate(() -> 0, storage, recipe.data.copy(), recipe.conditions);
        var expected = new HashSet<String>();
        for (RecipeCapability<?> capability : List.of(ItemRecipeCapability.CAP, FluidRecipeCapability.CAP)) {
            for (int i = 0; i < type.getMaxInputs(capability); i++) expected.add(capability.slotName(IO.IN, i));
            for (int i = 0; i < type.getMaxOutputs(capability); i++) expected.add(capability.slotName(IO.OUT, i));
        }
        if (type.isHasResearchSlot()) {
            var item = ItemRecipeCapability.CAP;
            expected.add(item.slotName(IO.IN, type.getMaxInputs(item)));
        }
        for (var element : template.getContainedWidgets(true)) {
            if (element instanceof IRecipeIngredientSlot && !expected.remove(element.getId())) return false;
        }
        return expected.isEmpty();
    }

    private static void add(IRecipeLayoutBuilder builder, Object item, Object fluid, RecipeIngredientRole role,
                            int maxItems, int maxFluids) {
        // JEI's IngredientSupplierBuilder keeps one accumulator per role. LDLib
        // already expands each tag and cycle into an ordered list in getUnwrapped().
        // Submit those values once, without constructing temporary widgets,
        // clickable rectangles or a second set of stacks for the same tags.
        IRecipeSlotBuilder index = null;
        if (item != null && item.getClass() == TagOrCycleItemStackTransfer.class) {
            var items = (TagOrCycleItemStackTransfer) item;
            var slots = items.getUnwrapped();
            for (int i = 0, n = Math.min(slots.size(), maxItems); i < n; i++) {
                index = addItems(builder, role, index, slots.get(i));
            }
        } else if (item instanceof IItemTransfer items) {
            var slot = new SlotWidget();
            for (int i = 0; i < Math.min(items.getSlots(), maxItems); i++) {
                slot.setHandlerSlot(items, i);
                addSlot(builder, role, slot.getXEIIngredients());
            }
        }
        if (fluid != null && fluid.getClass() == TagOrCycleFluidTransfer.class) {
            var fluids = (TagOrCycleFluidTransfer) fluid;
            var tanks = fluids.getUnwrapped();
            for (int i = 0, n = Math.min(tanks.size(), maxFluids); i < n; i++) {
                index = addFluids(builder, role, index, tanks.get(i));
            }
        } else if (fluid instanceof IFluidTransfer fluids) {
            var slot = new TankWidget().setClientSideWidget();
            for (int i = 0; i < Math.min(fluids.getTanks(), maxFluids); i++) {
                slot.setFluidTank(fluids, i);
                addSlot(builder, role, slot.getXEIIngredients());
            }
        }
    }

    private static void addSlot(IRecipeLayoutBuilder builder, RecipeIngredientRole role, List<?> ingredients) {
        if (ingredients.isEmpty()) return;
        var slot = builder.addSlot(role);
        for (Object entry : ingredients) {
            if (entry instanceof IClickableIngredient<?> value) {
                // JEI's slot builder accepts LDLib's already validated ingredient.
                // Avoid rebuilding a stack and copying its NBT back into a typed slot.
                slot.addTypedIngredients(List.of(value.getTypedIngredient()));
            }
        }
    }

    @Override
    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }

    public static Method[] setters(Class<?> type, Function<Class<?>, Method[]> lookup) {
        var cache = CURRENT.get();
        if (cache == null) return lookup.apply(type);
        // LDLib visits public setters subclass-first. Keep inherited methods and their original order.
        return cache.setters.computeIfAbsent(type, key -> Arrays.stream(lookup.apply(key))
                .filter(method -> method.isAnnotationPresent(ConfigSetter.class))
                .toArray(Method[]::new));
    }

    public static Field[] fields(Class<?> type, Function<Class<?>, Field[]> lookup) {
        var cache = CURRENT.get();
        return cache == null ? lookup.apply(type) : cache.fields.computeIfAbsent(type, lookup);
    }
}
