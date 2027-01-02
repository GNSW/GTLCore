package org.gtlcore.gtlcore.integration.monitor;

import org.gtlcore.gtlcore.api.recipe.ingredient.LongIngredient;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.utils.NumberUtils;

import com.gregtechceu.gtceu.api.GTValues;
import com.gregtechceu.gtceu.api.capability.recipe.*;
import com.gregtechceu.gtceu.api.machine.feature.IRecipeLogicMachine;
import com.gregtechceu.gtceu.api.machine.feature.ITieredMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiPart;
import com.gregtechceu.gtceu.api.machine.trait.IRecipeHandlerTrait;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.recipe.ingredient.*;

import net.minecraft.nbt.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.fluids.FluidStack;

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;

import java.util.*;

/** Shared recipe quantity serialization for Jade and the machine monitor. Never executes recipe IO. */
public final class MachineMonitorEntries {

    public static final String BATCH_INPUTS = "gtlcore_monitor_inputs";
    public static final String JADE_MAX_RECIPE_TIER = "gtlcore_max_recipe_tier";
    // 以下 Jade 输出折叠逻辑迁移自 GTLAdditions（原 MachineMonitorEntriesMixin，提交 b51b854）。
    public static final String JADE_OUTPUT_FOLDED = "gtlcore_output_folded";
    private static final String[] JADE_OUTPUT_TAGS = {
            "OutputItems", "OutputFluids", "ChancedOutputItems", "ChancedOutputFluids"
    };

    private MachineMonitorEntries() {}

    /** 写入 Jade 耗能显示用的最大配方等级；无法取得时不写，客户端保持原显示。 */
    public static void writeJadeMaxRecipeTier(CompoundTag data, IRecipeLogicMachine machine) {
        if (!(machine instanceof ITieredMachine tiered)) return;
        int tier = tiered.getTier();
        if (tier < GTValues.ULV || tier > GTValues.MAX) return;
        data.putInt(JADE_MAX_RECIPE_TIER, tier);
    }

    public static ListTag inputs(GTRecipe recipe) {
        if (recipe.data.contains(BATCH_INPUTS)) return recipe.data.getList(BATCH_INPUTS, Tag.TAG_COMPOUND).copy();
        return entries(recipe.inputs, recipe.tickInputs);
    }

    public static void appendInputs(ListTag rows, GTRecipe recipe) {
        if (recipe.data.contains(BATCH_INPUTS)) {
            rows.addAll(recipe.data.getList(BATCH_INPUTS, Tag.TAG_COMPOUND));
            return;
        }
        append(rows, recipe.inputs, false);
        append(rows, recipe.tickInputs, true);
    }

    public static ListTag outputs(GTRecipe recipe) {
        return entries(recipe.outputs, recipe.tickOutputs);
    }

    private static ListTag entries(Map<RecipeCapability<?>, List<Content>> once, Map<RecipeCapability<?>, List<Content>> ticking) {
        ListTag rows = new ListTag();
        append(rows, once, false);
        append(rows, ticking, true);
        return merge(rows);
    }

    private static void append(ListTag rows, Map<RecipeCapability<?>, List<Content>> contents, boolean tick) {
        for (var content : contents.getOrDefault(ItemRecipeCapability.CAP, List.of())) {
            Ingredient ingredient = (Ingredient) content.content;
            Ingredient icons = ingredient;
            var row = base(content, tick);
            long amount;
            if (ingredient instanceof LongIngredient sized) amount = sized.getActualAmount();
            else if (ingredient instanceof SizedIngredient sized) amount = sized.getAmount();
            else if (ingredient instanceof IntProviderIngredient range) {
                icons = range.getInner();
                amount = range.getCountProvider().getMinValue();
                row.putLong("MaxAmount", range.getCountProvider().getMaxValue());
            } else amount = 1;
            ItemStack[] stacks = icons.getItems();
            if (stacks.length == 0) continue;
            if (!(ingredient instanceof SizedIngredient) && !(ingredient instanceof IntProviderIngredient)) amount = stacks[0].getCount();
            ListTag alternatives = new ListTag();
            for (var stack : stacks) {
                if (!stack.isEmpty()) alternatives.add(stack.copyWithCount(1).save(new CompoundTag()));
            }
            if (alternatives.isEmpty()) continue;
            row.put("Items", alternatives);
            row.putLong("Amount", amount);
            rows.add(row);
        }
        for (var content : contents.getOrDefault(FluidRecipeCapability.CAP, List.of())) {
            var ingredient = (FluidIngredient) content.content;
            var stacks = ingredient.getStacks();
            if (stacks.length == 0) continue;
            var row = base(content, tick);
            ListTag alternatives = new ListTag();
            for (var fluid : stacks) if (!fluid.isEmpty()) alternatives.add(fluid.copy(1).saveToTag(new CompoundTag()));
            if (alternatives.isEmpty()) continue;
            row.put("Fluids", alternatives);
            row.putLong("Amount", ingredient.getAmount());
            rows.add(row);
        }
    }

    private static CompoundTag base(Content content, boolean tick) {
        var row = new CompoundTag();
        row.putBoolean("Tick", tick);
        row.putBoolean("NonConsumed", content.chance == 0);
        row.putInt("Chance", content.chance);
        row.putInt("MaxChance", content.maxChance);
        row.putInt("TierChanceBoost", content.tierChanceBoost);
        return row;
    }

    public static ListTag merge(ListTag rows) {
        Map<CompoundTag, CompoundTag> grouped = new Object2ObjectLinkedOpenHashMap<>();
        for (Tag tag : rows) {
            var row = (CompoundTag) tag;
            var key = new CompoundTag();
            key.putBoolean("Tick", row.getBoolean("Tick"));
            key.putBoolean("NonConsumed", row.getBoolean("NonConsumed"));
            key.putInt("Chance", row.getInt("Chance"));
            key.putInt("MaxChance", row.getInt("MaxChance"));
            key.putInt("TierChanceBoost", row.getInt("TierChanceBoost"));
            if (row.contains("Items")) key.put("Items", row.get("Items"));
            if (row.contains("Fluids")) key.put("Fluids", row.get("Fluids"));
            var previous = grouped.get(key);
            if (previous == null) grouped.put(key, row);
            else if (row.getBoolean("NonConsumed")) {
                // Shared catalysts are required, not consumed once per subrecipe.
                previous.putLong("Amount", Math.max(previous.getLong("Amount"), row.getLong("Amount")));
            } else {
                previous.putLong("Amount", NumberUtils.saturatedAdd(previous.getLong("Amount"), row.getLong("Amount")));
                if (row.contains("MaxAmount")) previous.putLong("MaxAmount", NumberUtils.saturatedAdd(previous.getLong("MaxAmount"), row.getLong("MaxAmount")));
            }
        }
        ListTag result = new ListTag();
        result.addAll(grouped.values());
        return result;
    }

    /** The controller's input handlers, so several recipes can share one traversal. */
    public static List<IRecipeHandler<?>> inputHandlers(IMultiController controller) {
        List<IRecipeHandler<?>> handlers = new ArrayList<>();
        for (IMultiPart part : controller.getParts()) {
            for (IRecipeHandlerTrait<?> trait : part.getRecipeHandlers()) {
                if (trait.getHandlerIO() == IO.IN) handlers.add(trait);
            }
        }
        return handlers;
    }

    public static void applyActualItems(IMultiController controller, ListTag inputs) {
        applyActualItems(inputHandlers(controller), inputs);
    }

    /**
     * Narrows every row's alternatives to the stacks the controller actually holds. Without this a
     * multi-choice ingredient keeps all of its variants and the monitor cycles between their icons.
     */
    public static void applyActualItems(List<IRecipeHandler<?>> handlers, ListTag inputs) {
        List<ItemStack> heldItems = null;
        List<FluidStack> heldFluids = null;
        for (Tag rowTag : inputs) {
            if (!(rowTag instanceof CompoundTag row)) continue;
            ListTag items = row.getList("Items", Tag.TAG_COMPOUND);
            if (items.size() > 1) {
                if (heldItems == null) heldItems = collectItems(handlers);
                ListTag matched = new ListTag();
                for (Tag alt : items) {
                    ItemStack stack = ItemStack.of((CompoundTag) alt);
                    if (!stack.isEmpty() && holdsItem(heldItems, stack)) matched.add(alt.copy());
                }
                if (!matched.isEmpty()) row.put("Items", matched);
            }
            ListTag fluids = row.getList("Fluids", Tag.TAG_COMPOUND);
            if (fluids.size() > 1) {
                if (heldFluids == null) heldFluids = collectFluids(handlers);
                ListTag matched = new ListTag();
                for (Tag alt : fluids) {
                    FluidStack stack = FluidStack.loadFluidStackFromNBT((CompoundTag) alt);
                    if (!stack.isEmpty() && holdsFluid(heldFluids, stack)) matched.add(alt.copy());
                }
                if (!matched.isEmpty()) row.put("Fluids", matched);
            }
        }
    }

    private static List<ItemStack> collectItems(List<IRecipeHandler<?>> handlers) {
        List<ItemStack> held = new ArrayList<>();
        for (IRecipeHandler<?> handler : handlers) {
            if (handler.getCapability() != ItemRecipeCapability.CAP) continue;
            for (Object content : handler.getContents()) {
                if (content instanceof ItemStack stack && !stack.isEmpty()) held.add(stack);
            }
        }
        return held;
    }

    private static List<FluidStack> collectFluids(List<IRecipeHandler<?>> handlers) {
        List<FluidStack> held = new ArrayList<>();
        for (IRecipeHandler<?> handler : handlers) {
            if (handler.getCapability() != FluidRecipeCapability.CAP) continue;
            for (Object content : handler.getContents()) {
                if (content instanceof FluidStack stack && !stack.isEmpty()) held.add(stack);
            }
        }
        return held;
    }

    private static boolean holdsItem(List<ItemStack> held, ItemStack stack) {
        for (ItemStack present : held) {
            if (ItemStack.isSameItemSameTags(present, stack)) return true;
        }
        return false;
    }

    private static boolean holdsFluid(List<FluidStack> held, FluidStack stack) {
        for (FluidStack present : held) {
            if (present.isFluidEqual(stack)) return true;
        }
        return false;
    }

    /** Keeps Jade's long-count wire format; the monitor retains the richer rows as well. */
    public static void writeJadeOutputs(CompoundTag data, GTRecipe recipe) {
        writeJadeOutputs(data, List.of(recipe));
    }

    public static void writeJadeOutputs(CompoundTag data, List<GTRecipe> recipes) {
        ListTag items = new ListTag(), fluids = new ListTag();
        ListTag chancedItems = new ListTag(), chancedFluids = new ListTag();
        ListTag rows = new ListTag();
        for (GTRecipe recipe : recipes) rows.addAll(outputs(recipe));
        for (var tag : merge(rows)) {
            var row = (CompoundTag) tag;
            if (row.getBoolean("Tick")) continue;
            boolean chanced = row.getInt("Chance") < row.getInt("MaxChance");
            var alternatives = row.getList("Items", Tag.TAG_COMPOUND);
            if (!alternatives.isEmpty()) {
                var item = alternatives.getCompound(0).copy();
                item.putLong("Count", row.getLong("Amount"));
                (chanced ? chancedItems : items).add(item);
            } else {
                var fluid = row.getList("Fluids", Tag.TAG_COMPOUND).getCompound(0).copy();
                fluid.putLong("Amount", row.getLong("Amount"));
                (chanced ? chancedFluids : fluids).add(fluid);
            }
        }
        if (!items.isEmpty()) data.put("OutputItems", items);
        if (!fluids.isEmpty()) data.put("OutputFluids", fluids);
        if (!chancedItems.isEmpty()) data.put("ChancedOutputItems", chancedItems);
        if (!chancedFluids.isEmpty()) data.put("ChancedOutputFluids", chancedFluids);
        truncateJadeOutputs(data);
    }

    /** Jade 的四类输出共用同一显示配额；超出的条目只计数，不传给客户端。迁移自 GTLAdditions。 */
    private static void truncateJadeOutputs(CompoundTag data) {
        if (!ConfigHolder.INSTANCE.jade.truncateJadeOutputs) return;
        int remaining = ConfigHolder.INSTANCE.jade.jadeOutputLimit;
        int folded = 0;
        for (String key : JADE_OUTPUT_TAGS) {
            if (!data.contains(key, Tag.TAG_LIST)) continue;
            ListTag list = data.getList(key, Tag.TAG_COMPOUND);
            int keep = Math.max(0, Math.min(remaining, list.size()));
            if (keep < list.size()) {
                folded += list.size() - keep;
                if (keep == 0) {
                    data.remove(key);
                } else {
                    ListTag truncated = new ListTag();
                    for (int i = 0; i < keep; i++) truncated.add(list.getCompound(i).copy());
                    data.put(key, truncated);
                }
            }
            remaining -= keep;
        }
        if (folded > 0) data.putInt(JADE_OUTPUT_FOLDED, folded);
    }
}
