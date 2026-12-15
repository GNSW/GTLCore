package org.gtlcore.gtlcore.data.recipe;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.utils.Registries;

import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.recipe.chance.logic.ChanceLogic;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.recipe.ingredient.FluidIngredient;
import com.gregtechceu.gtceu.api.recipe.ingredient.SizedIngredient;
import com.gregtechceu.gtceu.common.data.GTRecipeTypes;
import com.gregtechceu.gtceu.core.mixins.IngredientAccessor;
import com.gregtechceu.gtceu.core.mixins.TagValueAccessor;
import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import net.minecraft.data.recipes.FinishedRecipe;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.common.crafting.conditions.ICondition;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static org.gtlcore.gtlcore.common.data.GTLRecipeTypes.DISASSEMBLY_RECIPES;
import static org.gtlcore.gtlcore.common.data.GTLRecipes.DISASSEMBLY_RECORD;

public class GenerateDisassembly {

    // Keep the base catalog read-only when a new world's native recipes are published.
    public static Consumer<FinishedRecipe> forWorld(ICondition.IContext context, Consumer<FinishedRecipe> sink) {
        return new WorldSink(sink, new HashSet<>(DISASSEMBLY_RECORD), context);
    }

    private record WorldSink(Consumer<FinishedRecipe> sink, Set<String> seen,
                             ICondition.IContext context)
            implements Consumer<FinishedRecipe> {

        @Override
        public void accept(FinishedRecipe recipe) {
            sink.accept(recipe);
        }
    }

    // During recipe loading the live registry still has the previous world's tags.
    // Resolve tag ingredients from Forge's current reload before taking the first match.
    private static ItemStack firstItem(Ingredient ingredient, Consumer<FinishedRecipe> sink) {
        if (sink instanceof WorldSink world) {
            int count = ingredient instanceof SizedIngredient sized ? sized.getAmount() : 1;
            var inner = ingredient instanceof SizedIngredient sized ? sized.getInner() : ingredient;
            if (inner.getClass() == Ingredient.class && inner instanceof IngredientAccessor access) {
                for (var value : access.getValues()) {
                    if (value instanceof TagValueAccessor tag) {
                        for (var holder : world.context().getTag(tag.getTag())) return new ItemStack(holder, count);
                    } else {
                        for (var stack : value.getItems()) return stack.copyWithCount(count);
                    }
                }
                return ItemStack.EMPTY;
            }
        }
        var items = ingredient.getItems();
        return items.length == 0 ? ItemStack.EMPTY : items[0];
    }

    private static final String[] inputItem = { "suprachronal_", "_circuit", "_processor", "_assembly",
            "_computer", "_mainframe", "circuit_resonatic_" };

    private static final String[] outputItem = { "_cable", "_frame", "_fence", "_electric_motor",
            "_electric_pump", "_conveyor_module", "_electric_piston", "_robot_arm", "_field_generator",
            "_emitter", "_sensor", "smd_", "_lamp", "_crate", "_drum", "_machine_casing",
            "ae2:blank_pattern", "gtceu:carbon_nanoswarm", "gtlcore:virtual_ingredient" };

    private static boolean isExcludeItems(String id, String[] excludeItems) {
        for (String pattern : excludeItems) {
            if (id.contains(pattern)) {
                return true;
            }
        }
        return false;
    }

    public static void generateDisassembly(GTRecipeBuilder r, Consumer<FinishedRecipe> p) {
        List<Content> c = r.output.getOrDefault(ItemRecipeCapability.CAP, null);
        if (c == null) {
            GTLCore.LOGGER.atError().log("配方{}没有输出", r.id);
            return;
        }
        ItemStack output = firstItem(ItemRecipeCapability.CAP.of(c.get(0).getContent()), p);
        if (output.isEmpty()) return;
        String id = Registries.getItemId(output);
        boolean cal = r.recipeType == GTRecipeTypes.get("circuit_assembly_line");
        if (isExcludeItems(id, outputItem)) return;
        GTRecipeBuilder builder = DISASSEMBLY_RECIPES.recipeBuilder(new ResourceLocation(id))
                .inputItems(output)
                .duration(1)
                .EUt(1);
        var seen = p instanceof WorldSink world ? world.seen() : DISASSEMBLY_RECORD;
        if (seen.add(id) || cal) {
            List<Content> itemList = r.input.getOrDefault(ItemRecipeCapability.CAP, null);
            List<Content> fluidList = r.input.getOrDefault(FluidRecipeCapability.CAP, null);
            if (itemList != null) {
                itemList.forEach(content -> {
                    ItemStack item = firstItem(ItemRecipeCapability.CAP.of(content.getContent()), p);
                    if (content.chance == ChanceLogic.getMaxChancedValue() && !item.isEmpty() && !item.hasTag()) {
                        if (cal || !isExcludeItems(Registries.getItemId(item), inputItem)) {
                            builder.outputItems(item);
                        }
                    }
                });
            }
            if (fluidList != null) {
                fluidList.forEach(content -> {
                    FluidIngredient fluid = FluidRecipeCapability.CAP
                            .of(content.getContent());
                    if (content.chance == ChanceLogic.getMaxChancedValue() && !fluid.isEmpty()) {
                        builder.outputFluids(fluid);
                    }
                });
            }
        }
        builder.save(p);
    }
}
