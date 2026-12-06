package org.gtlcore.gtlcore.common.machine.multiblock.part.assembly;

import org.gtlcore.gtlcore.integration.ae2.AEUtils;

import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.recipe.ingredient.FluidIngredient;
import com.gregtechceu.gtceu.common.data.GTItems;

import com.lowdragmc.lowdraglib.side.fluid.FluidStack;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluid;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 某个配方类型的输入索引：按物品/流体反查能够接受它的配方原料。
 * <p>
 * 总成按目标机器的配方类型筛选 ME 库存，只有出现在该类型配方输入里的材料才会进入候选列表。索引按服务器和配方类型缓存，数据包重载时整体失效。
 */
final class RecipeInputs {

    private static final Map<MinecraftServer, Map<GTRecipeType, RecipeInputs>> SERVERS = new WeakHashMap<>();

    private final Map<Item, Set<Ingredient>> items = new IdentityHashMap<>();
    private final Map<Fluid, Set<FluidIngredient>> fluids = new IdentityHashMap<>();
    private final Map<AEKey, Boolean> matches = new HashMap<>();

    static synchronized RecipeInputs get(MinecraftServer server, GTRecipeType type) {
        return SERVERS.computeIfAbsent(server, ignored -> new IdentityHashMap<>())
                .computeIfAbsent(type, ignored -> new RecipeInputs(server, type));
    }

    static synchronized void invalidate() {
        SERVERS.clear();
    }

    private RecipeInputs(MinecraftServer server, GTRecipeType type) {
        for (GTRecipe recipe : server.getRecipeManager().getAllRecipesFor(type)) {
            this.add(recipe);
        }
        for (Collection<GTRecipe> converted : type.getProxyRecipes().values()) {
            for (GTRecipe recipe : converted) {
                this.add(recipe);
            }
        }
    }

    private void add(GTRecipe recipe) {
        for (Content content : recipe.inputs.getOrDefault(ItemRecipeCapability.CAP, List.of())) {
            if (content.content instanceof Ingredient ingredient) {
                for (ItemStack stack : ingredient.getItems()) {
                    // 不消耗的编程电路不算配方输入，避免出现“任何电路都能供料”。
                    if (!stack.isEmpty() && (stack.getItem() != GTItems.INTEGRATED_CIRCUIT.get() || content.chance != 0)) {
                        add(this.items, stack.getItem(), ingredient);
                    }
                }
            }
        }
        for (Content content : recipe.inputs.getOrDefault(FluidRecipeCapability.CAP, List.of())) {
            if (content.content instanceof FluidIngredient ingredient) {
                for (FluidStack stack : ingredient.getStacks()) {
                    if (!stack.isEmpty()) {
                        add(this.fluids, stack.getFluid(), ingredient);
                    }
                }
            }
        }
    }

    private static <K, V> void add(Map<K, Set<V>> map, K key, V value) {
        map.computeIfAbsent(key, ignored -> Collections.newSetFromMap(new IdentityHashMap<>())).add(value);
    }

    boolean accepts(AEKey key) {
        if (this.matches.size() >= 32768) {
            this.matches.clear();
        }
        return this.matches.computeIfAbsent(key, this::test);
    }

    private boolean test(AEKey key) {
        if (key instanceof AEItemKey item) {
            for (Ingredient input : this.items.getOrDefault(item.getItem(), Set.of())) {
                if (item.matches(input)) {
                    return true;
                }
            }
        } else if (key instanceof AEFluidKey fluid) {
            for (FluidIngredient input : this.fluids.getOrDefault(fluid.getFluid(), Set.of())) {
                if (AEUtils.testFluidIngredient(input, fluid)) {
                    return true;
                }
            }
        }
        return false;
    }
}
