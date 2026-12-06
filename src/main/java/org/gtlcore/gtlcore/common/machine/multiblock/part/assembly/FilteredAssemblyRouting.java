package org.gtlcore.gtlcore.common.machine.multiblock.part.assembly;

import org.gtlcore.gtlcore.api.machine.trait.IRecipeCapabilityMachine;
import org.gtlcore.gtlcore.api.machine.trait.IRecipeHandlePart;
import org.gtlcore.gtlcore.api.machine.trait.MEPatternRecipeHandlePart;
import org.gtlcore.gtlcore.api.machine.trait.RecipeHandlePart;
import org.gtlcore.gtlcore.api.recipe.RecipeCacheStrategy;

import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.IO;
import com.gregtechceu.gtceu.api.capability.recipe.IRecipeCapabilityHolder;
import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.RecipeCapability;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IWorkableMultiController;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.Iterator;
import java.util.List;

/**
 * 存在机器过滤 ME 库存输入总成供料时的输入扣料路由。
 * <p>
 * 控制器原本会按缓存顺序把输入交给第一个能处理的仓室。总成供料时改为优先走总成所在的 ME 处理路由，并且只在模拟阶段确认能够供料才真正扣料，
 * 让“按目标机器配方筛选的库存”优先于普通总线里的物品。
 */
public final class FilteredAssemblyRouting {

    private FilteredAssemblyRouting() {}

    /**
     * @return null 表示按控制器原有逻辑处理
     */
    public static @Nullable Boolean tryHandle(IO io, GTRecipe recipe, IRecipeCapabilityHolder holder,
                                              Reference2ObjectOpenHashMap<RecipeCapability<?>, List<Object>> contents,
                                              boolean simulate, RecipeCacheStrategy strategy) {
        if (simulate || io != IO.IN || !(holder instanceof IWorkableMultiController controller) ||
                !(controller instanceof IRecipeCapabilityMachine machine)) {
            return null;
        }
        if (controller.getParts().stream()
                .noneMatch(part -> part instanceof FilteredAssemblyPartMachine assembly && assembly.supplies(controller))) {
            return null;
        }

        List<Object> items = contents.getOrDefault(ItemRecipeCapability.CAP, List.of());
        List<Object> fluids = contents.getOrDefault(FluidRecipeCapability.CAP, List.of());
        if (items.isEmpty() && fluids.isEmpty()) {
            return null;
        }
        // 出现物品和流体以外的能力时交回原有逻辑，避免吞掉其他配方的输入。
        if (contents.size() > (items.isEmpty() ? 0 : 1) + (fluids.isEmpty() ? 0 : 1)) {
            return null;
        }

        if (machine.isDistinct()) {
            return consumeIsolated(machine, recipe, contents, strategy);
        }

        IRecipeHandlePart active = machine.getActiveRecipeHandle(recipe);
        if (active instanceof MEPatternRecipeHandlePart pattern && pattern.handleRecipe(recipe, contents, true, false) != -1) {
            return pattern.handleRecipe(recipe, contents, false, strategy.cacheToMEInternal) != -1;
        }

        RecipeHandlePart shared = machine.getSharedRecipeHandlePart();
        if (active instanceof RecipeHandlePart part && matches(recipe, shared, part, items, fluids)) {
            return consume(recipe, shared, part, items, fluids);
        }

        for (MEPatternRecipeHandlePart pattern : machine.getMEPatternRecipeHandleParts()) {
            if (pattern != active && pattern.handleRecipe(recipe, contents, true, false) != -1) {
                return pattern.handleRecipe(recipe, contents, false, strategy.cacheToMEInternal) != -1;
            }
        }

        for (RecipeHandlePart part : machine.getNormalRecipeHandlePart(IO.IN)) {
            if (part != active && matches(recipe, shared, part, items, fluids)) {
                return consume(recipe, shared, part, items, fluids);
            }
        }

        return shared != active && matches(recipe, shared, shared, items, fluids) && consume(recipe, shared, shared, items, fluids);
    }

    private static boolean consumeIsolated(IRecipeCapabilityMachine machine, GTRecipe recipe,
                                           Reference2ObjectOpenHashMap<RecipeCapability<?>, List<Object>> contents,
                                           RecipeCacheStrategy strategy) {
        boolean cached = strategy != RecipeCacheStrategy.NO_CACHE;
        ReferenceOpenHashSet<IRecipeHandlePart> seen = new ReferenceOpenHashSet<>();
        if (cached) {
            Iterator<IRecipeHandlePart> routes = machine.getAllCachedRecipeHandlesIter(recipe);
            while (routes.hasNext()) {
                IRecipeHandlePart route = routes.next();
                if (seen.add(route) && matchesIsolated(route, recipe, contents, true)) {
                    return runIsolated(route, recipe, contents, strategy);
                }
            }
            for (MEPatternRecipeHandlePart pattern : machine.getMEPatternRecipeHandleParts()) {
                if (seen.add(pattern) && matchesIsolated(pattern, recipe, contents, false)) {
                    return runIsolated(pattern, recipe, contents, strategy);
                }
            }
        }

        for (RecipeHandlePart part : machine.getNormalRecipeHandlePart(IO.IN)) {
            if (seen.add(part) && matchesIsolated(part, recipe, contents, false)) {
                return runIsolated(part, recipe, contents, strategy);
            }
        }

        if (!cached) {
            for (MEPatternRecipeHandlePart pattern : machine.getMEPatternRecipeHandleParts()) {
                if (matchesIsolated(pattern, recipe, contents, false)) {
                    return runIsolated(pattern, recipe, contents, strategy);
                }
            }
        }
        return false;
    }

    private static boolean matchesIsolated(IRecipeHandlePart route, GTRecipe recipe,
                                           Reference2ObjectOpenHashMap<RecipeCapability<?>, List<Object>> contents,
                                           boolean cached) {
        if (route instanceof MEPatternRecipeHandlePart pattern) {
            int result = pattern.handleRecipe(recipe, contents, true, false);
            return cached ? result != -1 : result >= 0;
        }
        return route instanceof RecipeHandlePart part &&
                AssemblyRecipeGate.run(true, () -> part.handleRecipe(IO.IN, recipe, contents, true).isEmpty());
    }

    private static boolean runIsolated(IRecipeHandlePart route, GTRecipe recipe,
                                       Reference2ObjectOpenHashMap<RecipeCapability<?>, List<Object>> contents,
                                       RecipeCacheStrategy strategy) {
        if (route instanceof MEPatternRecipeHandlePart pattern) {
            return pattern.handleRecipe(recipe, contents, false, strategy.cacheToMEInternal) != -1;
        }
        return route instanceof RecipeHandlePart part &&
                AssemblyRecipeGate.run(false, () -> part.handleRecipe(IO.IN, recipe, contents, false).isEmpty());
    }

    private static boolean matches(GTRecipe recipe, RecipeHandlePart fluidsPart, RecipeHandlePart itemsPart,
                                   List<Object> items, List<Object> fluids) {
        return AssemblyRecipeGate.run(true, () -> runRoute(recipe, fluidsPart, itemsPart, items, fluids, true));
    }

    private static boolean consume(GTRecipe recipe, RecipeHandlePart fluidsPart, RecipeHandlePart itemsPart,
                                   List<Object> items, List<Object> fluids) {
        return AssemblyRecipeGate.run(false, () -> runRoute(recipe, fluidsPart, itemsPart, items, fluids, false));
    }

    private static boolean runRoute(GTRecipe recipe, RecipeHandlePart fluidsPart, RecipeHandlePart itemsPart,
                                    List<Object> items, List<Object> fluids, boolean simulate) {
        return runPart(recipe, FluidRecipeCapability.CAP, fluidsPart, fluids, simulate) &&
                runPart(recipe, ItemRecipeCapability.CAP, itemsPart, items, simulate);
    }

    private static boolean runPart(GTRecipe recipe, RecipeCapability<?> capability, RecipeHandlePart part,
                                   List<Object> inputs, boolean simulate) {
        if (inputs.isEmpty()) {
            return true;
        }
        if (part == null) {
            return false;
        }
        List<?> remaining = part.handleRecipe(IO.IN, recipe, capability, inputs, simulate);
        return remaining == null || remaining.isEmpty();
    }
}
