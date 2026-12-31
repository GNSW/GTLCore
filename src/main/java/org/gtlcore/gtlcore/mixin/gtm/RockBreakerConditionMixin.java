package org.gtlcore.gtlcore.mixin.gtm;

import org.gtlcore.gtlcore.api.recipe.RecipeResult;
import org.gtlcore.gtlcore.utils.Registries;

import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.IO;
import com.gregtechceu.gtceu.api.capability.recipe.IRecipeHandler;
import com.gregtechceu.gtceu.api.machine.multiblock.WorkableElectricMultiblockMachine;
import com.gregtechceu.gtceu.api.machine.trait.NotifiableFluidTank;
import com.gregtechceu.gtceu.api.machine.trait.RecipeLogic;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.RecipeCondition;
import com.gregtechceu.gtceu.common.recipe.condition.RockBreakerCondition;
import com.gregtechceu.gtceu.utils.GTUtil;

import net.minecraft.core.Direction;
import net.minecraft.world.level.material.Fluid;

import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import java.util.Objects;

@Mixin(RockBreakerCondition.class)
public abstract class RockBreakerConditionMixin extends RecipeCondition {

    /**
     * @author .
     * @reason .
     */
    @Overwrite(remap = false)
    public boolean test(@NotNull GTRecipe recipe, @NotNull RecipeLogic recipeLogic) {
        var fluidA = Registries.getFluid(recipe.data.getString("fluidA"));
        var fluidB = Registries.getFluid(recipe.data.getString("fluidB"));
        boolean hasFluidA = false, hasFluidB = false;
        if (recipeLogic.machine instanceof WorkableElectricMultiblockMachine MMachine) {
            var handlers = MMachine.getCapabilitiesProxy().get(IO.IN, FluidRecipeCapability.CAP);
            if (handlers != null) {
                for (IRecipeHandler<?> handler : handlers) {
                    if (!(handler instanceof NotifiableFluidTank tank)) continue;
                    for (int i = 0; i < tank.getTanks(); i++) {
                        Fluid fluid = tank.getFluidInTank(i).getFluid();
                        if (fluid == fluidA) hasFluidA = true;
                        if (fluid == fluidB) hasFluidB = true;
                    }
                    if (hasFluidA && hasFluidB) return true;
                }
            }
            RecipeResult.of(recipeLogic.machine, RecipeResult.FAIL_LACK_FLUID_MULTIBLOCK);
            return false;
        } else {
            var level = recipeLogic.machine.self().getLevel();
            var pos = recipeLogic.machine.self().getPos();
            for (Direction side : GTUtil.DIRECTIONS) {
                if (side.getAxis() != Direction.Axis.Y) {
                    var fluid = Objects.requireNonNull(level).getFluidState(pos.relative(side));
                    if (fluid.getType() == fluidA) hasFluidA = true;
                    if (fluid.getType() == fluidB) hasFluidB = true;
                    if (hasFluidA && hasFluidB) return true;
                }
            }
            RecipeResult.of(recipeLogic.machine, RecipeResult.FAIL_LACK_FLUID);
            return false;
        }
    }
}
