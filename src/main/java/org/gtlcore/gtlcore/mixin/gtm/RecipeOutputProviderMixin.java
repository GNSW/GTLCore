package org.gtlcore.gtlcore.mixin.gtm;

import org.gtlcore.gtlcore.integration.monitor.MachineMonitorEntries;
import org.gtlcore.gtlcore.utils.GTLUtil;
import org.gtlcore.gtlcore.utils.NumberUtils;

import com.gregtechceu.gtceu.api.machine.trait.RecipeLogic;
import com.gregtechceu.gtceu.integration.jade.GTElementHelper;
import com.gregtechceu.gtceu.integration.jade.provider.CapabilityBlockProvider;
import com.gregtechceu.gtceu.integration.jade.provider.RecipeOutputProvider;

import com.lowdragmc.lowdraglib.side.fluid.FluidStack;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.ITooltip;
import snownee.jade.api.config.IPluginConfig;
import snownee.jade.api.fluid.JadeFluidObject;
import snownee.jade.api.ui.IElementHelper;
import snownee.jade.util.FluidTextHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * @author EasterFG on 2025/3/8
 */
@Mixin(RecipeOutputProvider.class)
public abstract class RecipeOutputProviderMixin extends CapabilityBlockProvider<RecipeLogic> {

    @Shadow(remap = false)
    protected abstract void addFluidTooltips(ITooltip iTooltip, List<FluidStack> outputFluids);

    @Shadow(remap = false)
    protected abstract Component getItemName(ItemStack stack);

    protected RecipeOutputProviderMixin(ResourceLocation uid) {
        super(uid);
    }

    @Override
    protected void write(CompoundTag data, RecipeLogic recipeLogic) {
        if (recipeLogic.isWorking()) {
            data.putBoolean("Working", true);
            var recipe = recipeLogic.getLastRecipe();
            if (recipe != null) MachineMonitorEntries.writeJadeOutputs(data, recipe);
        }
    }

    @Override
    protected void addTooltip(CompoundTag capData, ITooltip tooltip, Player player, BlockAccessor block,
                              BlockEntity blockEntity, IPluginConfig config) {
        if (capData.getBoolean("Working")) {
            List<CompoundTag> outputItems = new ArrayList<>();
            if (capData.contains("OutputItems", Tag.TAG_LIST)) {
                ListTag itemTags = capData.getList("OutputItems", Tag.TAG_COMPOUND);
                for (Tag tag : itemTags) {
                    if (tag instanceof CompoundTag tCompoundTag) {
                        outputItems.add(tCompoundTag);
                    }
                }
            }
            List<CompoundTag> chancedItems = new ArrayList<>();
            if (capData.contains("ChancedOutputItems", Tag.TAG_LIST)) {
                ListTag itemTags = capData.getList("ChancedOutputItems", Tag.TAG_COMPOUND);
                for (Tag tag : itemTags) {
                    if (tag instanceof CompoundTag tCompoundTag) {
                        chancedItems.add(tCompoundTag);
                    }
                }
            }
            List<FluidStack> outputFluids = new ArrayList<>();
            if (capData.contains("OutputFluids", Tag.TAG_LIST)) {
                ListTag fluidTags = capData.getList("OutputFluids", Tag.TAG_COMPOUND);
                for (Tag tag : fluidTags) {
                    if (tag instanceof CompoundTag tCompoundTag) {
                        var stack = FluidStack.loadFromTag(tCompoundTag);
                        if (!stack.isEmpty()) {
                            outputFluids.add(stack);
                        }
                    }
                }
            }
            List<FluidStack> chancedFluids = new ArrayList<>();
            if (capData.contains("ChancedOutputFluids", Tag.TAG_LIST)) {
                ListTag fluidTags = capData.getList("ChancedOutputFluids", Tag.TAG_COMPOUND);
                for (Tag tag : fluidTags) {
                    if (tag instanceof CompoundTag tCompoundTag) {
                        var stack = FluidStack.loadFromTag(tCompoundTag);
                        if (!stack.isEmpty()) {
                            chancedFluids.add(stack);
                        }
                    }
                }
            }
            if (!outputItems.isEmpty() || !outputFluids.isEmpty() ||
                    !chancedItems.isEmpty() || !chancedFluids.isEmpty()) {
                tooltip.add(Component.translatable("gtceu.top.recipe_output"));
            }
            gTLCore$addItemTooltips(tooltip, outputItems, false);
            addFluidTooltips(tooltip, outputFluids);
            gTLCore$addItemTooltips(tooltip, chancedItems, true);
            gTLCore$addChancedFluidTooltips(tooltip, chancedFluids);
        }
        // 折叠计数与提示迁移自 GTLAdditions 的 RecipeOutputProviderMixin。
        int folded = capData.getInt(MachineMonitorEntries.JADE_OUTPUT_FOLDED);
        if (folded > 0) {
            tooltip.add(Component.translatable("gtlcore.jade.outputs_folded", folded).withStyle(ChatFormatting.GRAY));
        }
    }

    @Unique
    private void gTLCore$addItemTooltips(ITooltip iTooltip, List<CompoundTag> outputItems, boolean chanced) {
        IElementHelper helper = iTooltip.getElementHelper();
        for (CompoundTag tag : outputItems) {
            if (tag != null && !tag.isEmpty()) {
                ItemStack stack = GTLUtil.loadItemStack(tag);
                long count = tag.getLong("Count");
                iTooltip.add(helper.smallItem(stack));
                MutableComponent text = Component.literal((chanced ? " ~" : " ") + NumberUtils.formatLong(count) + "× ")
                        .append(getItemName(stack))
                        .withStyle(ChatFormatting.WHITE);
                iTooltip.append(text);
            }
        }
    }

    @Unique
    private static void gTLCore$addChancedFluidTooltips(ITooltip iTooltip, List<FluidStack> outputFluids) {
        for (FluidStack fluidOutput : outputFluids) {
            if (fluidOutput == null || fluidOutput.isEmpty()) continue;
            long amount = fluidOutput.getAmount();
            iTooltip.add(GTElementHelper.smallFluid(JadeFluidObject.of(fluidOutput.getFluid(), amount)));
            MutableComponent text = Component.literal(" ~" + FluidTextHelper.getUnicodeMillibuckets(amount, true) + " ")
                    .append(ComponentUtils.wrapInSquareBrackets(fluidOutput.getDisplayName()).withStyle(ChatFormatting.WHITE))
                    .withStyle(ChatFormatting.WHITE);
            iTooltip.append(text);
        }
    }
}
