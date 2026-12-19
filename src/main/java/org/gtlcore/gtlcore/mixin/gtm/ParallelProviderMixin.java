package org.gtlcore.gtlcore.mixin.gtm;

import org.gtlcore.gtlcore.api.machine.multiblock.IParallelInfo;
import org.gtlcore.gtlcore.api.recipe.IGTRecipe;
import org.gtlcore.gtlcore.common.machine.trait.MultipleRecipesLogic;
import org.gtlcore.gtlcore.utils.NumberUtils;

import com.gregtechceu.gtceu.api.blockentity.MetaMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.feature.IRecipeLogicMachine;
import com.gregtechceu.gtceu.api.machine.trait.RecipeLogic;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.integration.jade.provider.ParallelProvider;
import com.gregtechceu.gtceu.utils.FormattingUtil;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.ITooltip;
import snownee.jade.api.config.IPluginConfig;

@Mixin(ParallelProvider.class)
public abstract class ParallelProviderMixin {

    @Unique
    private static final String GTL_ACTUAL_PARALLEL = "gtlcore:actual_parallel";

    @Unique
    private static final String GTL_THEORETICAL_PARALLEL = "gtlcore:theoretical_parallel";

    @Unique
    private static final String GTL_PER_THREAD_PARALLEL = "gtlcore:per_thread_parallel";

    @Inject(method = "appendServerData(Lnet/minecraft/nbt/CompoundTag;Lsnownee/jade/api/BlockAccessor;)V",
            at = @At("TAIL"),
            remap = false)
    private void gtlcore$appendParallelInfo(CompoundTag data, BlockAccessor accessor, CallbackInfo ci) {
        if (!(accessor.getBlockEntity() instanceof MetaMachineBlockEntity blockEntity)) return;
        long theoretical = 0;
        long actual = 0;
        var machine = blockEntity.getMetaMachine();
        if (machine instanceof IParallelInfo parallelInfo) {
            theoretical = parallelInfo.getTheoreticalParallel();
            actual = parallelInfo.getActualParallel();
        }
        if (theoretical <= 0) theoretical = data.getLong("parallel");
        if (actual <= 0 && machine instanceof IRecipeLogicMachine recipeMachine) {
            RecipeLogic logic = recipeMachine.getRecipeLogic();
            GTRecipe recipe = logic.isWorking() ? logic.getLastRecipe() : null;
            if (recipe != null) {
                actual = logic instanceof MultipleRecipesLogic ?
                        recipe.data.getLong(MultipleRecipesLogic.ACTUAL_PARALLELS_KEY) :
                        IGTRecipe.of(recipe).getRealParallels();
            }
        }
        if (theoretical > 0 && machine instanceof IRecipeLogicMachine recipeMachine &&
                recipeMachine.getRecipeLogic() instanceof MultipleRecipesLogic) {
            data.putLong(GTL_PER_THREAD_PARALLEL, theoretical);
            theoretical *= MultipleRecipesLogic.MAX_THREADS;
        }
        if (theoretical > 0) data.putLong(GTL_THEORETICAL_PARALLEL, theoretical);
        if (actual > 0) data.putLong(GTL_ACTUAL_PARALLEL, actual);
    }

    @Inject(method = "appendTooltip(Lsnownee/jade/api/ITooltip;Lsnownee/jade/api/BlockAccessor;Lsnownee/jade/api/config/IPluginConfig;)V",
            at = @At("HEAD"),
            cancellable = true,
            remap = false)
    private void gtlcore$appendParallelTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config,
                                               CallbackInfo ci) {
        CompoundTag data = accessor.getServerData();
        long max = data.getLong(GTL_THEORETICAL_PARALLEL);
        if (max <= 0) max = data.getLong("parallel");
        if (max <= 0) return;

        Component maxText = Component.literal(FormattingUtil.formatNumbers(max)).withStyle(ChatFormatting.DARK_PURPLE);
        long actual = data.getLong(GTL_ACTUAL_PARALLEL);
        long perThread = data.getLong(GTL_PER_THREAD_PARALLEL);
        if (perThread > 0) {
            Component perThreadText = Component.literal(FormattingUtil.formatNumbers(perThread))
                    .withStyle(ChatFormatting.DARK_PURPLE);
            if (actual > 0) {
                Component actualText = Component.literal(NumberUtils.formatLong(actual))
                        .withStyle(ChatFormatting.DARK_PURPLE);
                tooltip.add(Component.translatable("tooltip.gtlcore.parallel.actual_limit_multiple",
                        actualText, maxText, perThreadText));
            } else {
                tooltip.add(Component.translatable("tooltip.gtlcore.parallel.per_thread_limit", perThreadText));
            }
            ci.cancel();
            return;
        }
        if (actual > 0) {
            Component actualText = Component.literal(NumberUtils.formatLong(actual))
                    .withStyle(ChatFormatting.DARK_PURPLE);
            tooltip.add(Component.translatable("tooltip.gtlcore.parallel.actual_limit", actualText, maxText));
        } else {
            tooltip.add(Component.translatable("gtceu.multiblock.parallel", maxText));
        }
        ci.cancel();
    }
}
