package org.gtlcore.gtlcore.integration.jei;

import org.gtlcore.gtlcore.mixin.gtm.gui.RecipeUIAccessor;

import com.gregtechceu.gtceu.api.capability.recipe.*;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.integration.GTRecipeWidget;

import com.lowdragmc.lowdraglib.gui.editor.annotation.ConfigSetter;
import com.lowdragmc.lowdraglib.gui.ingredient.IRecipeIngredientSlot;
import com.lowdragmc.lowdraglib.gui.widget.SlotWidget;
import com.lowdragmc.lowdraglib.gui.widget.TankWidget;
import com.lowdragmc.lowdraglib.side.fluid.IFluidTransfer;
import com.lowdragmc.lowdraglib.side.item.IItemTransfer;

import com.google.common.collect.HashBasedTable;
import com.google.common.collect.Table;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IClickableIngredient;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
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
        if (CURRENT.get() == null || !recipe.conditions.isEmpty() ||
                recipe.recipeType.isScanner() || recipe.recipeType.isHasResearchSlot()) return false;
        // Custom layouts can add searchable slots such as coils and dimension markers.
        var ui = recipe.recipeType.getRecipeUI();
        return ((RecipeUIAccessor) ui).gtlcore$getUiBuilder() == null;
    }

    public static boolean index(GTRecipeWidget widget, GTRecipe recipe, IRecipeLayoutBuilder builder) {
        var cache = CURRENT.get();
        if (cache == null) return false;
        // Once a type's slot bindings are known, ordinary recipes only need four
        // transfers. Avoid building two Guava tables and two linked maps per recipe.
        if (Boolean.TRUE.equals(cache.standardSlots.get(recipe.recipeType)) &&
                widget.getClass() == GTRecipeWidget.class &&
                energyOnly(recipe.tickInputs) && energyOnly(recipe.tickOutputs) &&
                standardContents(recipe.inputs) && standardContents(recipe.outputs)) {
            addTransfers(builder, recipe, recipe.inputs, IO.IN, RecipeIngredientRole.INPUT);
            addTransfers(builder, recipe, recipe.outputs, IO.OUT, RecipeIngredientRole.OUTPUT);
            return true;
        }
        // Reuse GT's ingredient expansion and LDLib's exact tag, NBT and fluid conversions.
        var storage = HashBasedTable.<IO, RecipeCapability<?>, Object>create();
        widget.collectStorage(storage, HashBasedTable.create(), recipe);
        if (!cache.standardSlots.computeIfAbsent(recipe.recipeType, type -> hasStandardSlots(recipe, storage))) return false;
        for (var cell : storage.cellSet()) {
            if (cell.getColumnKey() != ItemRecipeCapability.CAP && cell.getColumnKey() != FluidRecipeCapability.CAP &&
                    cell.getColumnKey().doRenderSlot) return false;
        }
        add(builder, storage.get(IO.IN, ItemRecipeCapability.CAP), storage.get(IO.IN, FluidRecipeCapability.CAP),
                RecipeIngredientRole.INPUT, recipe.recipeType.getMaxInputs(ItemRecipeCapability.CAP),
                recipe.recipeType.getMaxInputs(FluidRecipeCapability.CAP));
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

    private static void addTransfers(IRecipeLayoutBuilder builder, GTRecipe recipe, Map<RecipeCapability<?>, List<Content>> contents,
                                     IO io, RecipeIngredientRole role) {
        if (contents.isEmpty()) return;
        var type = recipe.recipeType;
        var item = ItemRecipeCapability.CAP;
        var fluid = FluidRecipeCapability.CAP;
        int items = io == IO.IN ? type.getMaxInputs(item) : type.getMaxOutputs(item);
        int fluids = io == IO.IN ? type.getMaxInputs(fluid) : type.getMaxOutputs(fluid);
        add(builder, transfer(recipe, contents.get(item), item, io, items),
                transfer(recipe, contents.get(fluid), fluid, io, fluids), role, items, fluids);
    }

    private static Object transfer(GTRecipe recipe, List<Content> contents, RecipeCapability<?> capability, IO io, int slots) {
        if (contents == null || slots == 0) return null;
        // Match GTRecipeWidget.collectStorage, including its null placeholders.
        var expanded = capability.createXEIContainerContents(contents, recipe, io);
        while (expanded.size() < slots) expanded.add(null);
        return capability.createXEIContainer(expanded);
    }

    // An NBT template can move or omit slots. Check the static slot bindings once per type and
    // registration, and leave extra, duplicate or non-standard slots to GT's layout code.
    private static boolean hasStandardSlots(GTRecipe recipe, Table<IO, RecipeCapability<?>, Object> storage) {
        var type = recipe.recipeType;
        var ui = type.getRecipeUI();
        if (!ui.hasCustomUI()) return true;
        var template = ui.createUITemplate(() -> 0, storage, recipe.data.copy(), recipe.conditions);
        var expected = new HashSet<String>();
        for (RecipeCapability<?> capability : List.of(ItemRecipeCapability.CAP, FluidRecipeCapability.CAP)) {
            for (int i = 0; i < type.getMaxInputs(capability); i++) expected.add(capability.slotName(IO.IN, i));
            for (int i = 0; i < type.getMaxOutputs(capability); i++) expected.add(capability.slotName(IO.OUT, i));
        }
        for (var element : template.getContainedWidgets(true)) {
            if (element instanceof IRecipeIngredientSlot && !expected.remove(element.getId())) return false;
        }
        return expected.isEmpty();
    }

    private static void add(IRecipeLayoutBuilder builder, Object item, Object fluid, RecipeIngredientRole role,
                            int maxItems, int maxFluids) {
        if (item instanceof IItemTransfer items) {
            var slot = new SlotWidget();
            for (int i = 0; i < Math.min(items.getSlots(), maxItems); i++) {
                slot.setHandlerSlot(items, i);
                addSlot(builder, role, slot.getXEIIngredients());
            }
        }
        if (fluid instanceof IFluidTransfer fluids) {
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
