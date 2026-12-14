package org.gtlcore.gtlcore.integration.jade.provider;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.api.machine.trait.ILockRecipe;
import org.gtlcore.gtlcore.api.machine.trait.IRecipeCapabilityMachine;

import com.gregtechceu.gtceu.api.capability.IOpticalComputationProvider;
import com.gregtechceu.gtceu.api.capability.IOpticalComputationReceiver;
import com.gregtechceu.gtceu.api.gui.fancy.ConfiguratorPanel;
import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.feature.IRecipeLogicMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.machine.multiblock.WorkableElectricMultiblockMachine;
import com.gregtechceu.gtceu.common.machine.multiblock.electric.research.DataBankMachine;
import com.gregtechceu.gtceu.integration.jade.provider.CapabilityBlockProvider;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import org.jetbrains.annotations.Nullable;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.ITooltip;
import snownee.jade.api.config.IPluginConfig;

public final class MachineStateProvider extends CapabilityBlockProvider<IRecipeLogicMachine> {

    private static final String DISTINCT_TAG = "distinct";
    private static final String LOCK_TAG = "lock";

    public MachineStateProvider() {
        super(GTLCore.id("machine_state_provider"));
    }

    @Nullable
    @Override
    protected IRecipeLogicMachine getCapability(Level level, BlockPos pos, @Nullable Direction side) {
        return MetaMachine.getMachine(level, pos) instanceof IRecipeLogicMachine machine ? machine : null;
    }

    /**
     * 隔离/锁定按钮挂在 WorkableElectricMultiblockMachineMixin.attachConfigurators 里，只有没被机器覆写时
     * （直接继承该实现）或覆写后又显式调了 IRecipeCapabilityMachine.attachConfigurators 才有。
     * 覆写但不调 super 的机器（浮光号那种自绘配置器的）两者都没有，不能按接口是否实现来判断。
     */
    private static boolean usesDefaultConfigurators(MetaMachine machine) {
        if (machine instanceof IOpticalComputationReceiver || machine instanceof IOpticalComputationProvider ||
                machine instanceof DataBankMachine) {
            return false;
        }
        if (machine instanceof WorkableElectricMultiblockMachine electric && electric.isGenerator()) {
            return false;
        }
        try {
            var method = machine.getClass().getMethod("attachConfigurators", ConfiguratorPanel.class);
            return method.getDeclaringClass() == WorkableElectricMultiblockMachine.class;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    @Override
    protected void write(CompoundTag data, IRecipeLogicMachine capability) {
        var machine = capability.self();
        boolean byDefault = usesDefaultConfigurators(machine);
        if (machine instanceof IRecipeCapabilityMachine distinctMachine &&
                (byDefault || distinctMachine.hasDistinctConfigurator())) {
            data.putBoolean(DISTINCT_TAG, distinctMachine.isDistinct());
        }
        if (machine instanceof IMultiController && capability.getRecipeLogic() instanceof ILockRecipe lockRecipe &&
                (byDefault || lockRecipe.hasLockConfigurator())) {
            data.putBoolean(LOCK_TAG, lockRecipe.isLock());
        }
    }

    @Override
    protected void addTooltip(CompoundTag capData, ITooltip tooltip, Player player, BlockAccessor block,
                              BlockEntity blockEntity, IPluginConfig config) {
        if (capData.contains(DISTINCT_TAG, Tag.TAG_BYTE)) {
            tooltip.add(Component.translatable("gtceu.multiblock.universal.distinct.all")
                    .append(Component.translatable(capData.getBoolean(DISTINCT_TAG) ?
                            "gtceu.multiblock.universal.distinct.yes" : "gtceu.multiblock.universal.distinct.no"))
                    .withStyle(ChatFormatting.YELLOW));
        }
        if (capData.contains(LOCK_TAG, Tag.TAG_BYTE)) {
            tooltip.add(Component.translatable("config.gtceu.option.recipes")
                    .append("[").append(Component.translatable(capData.getBoolean(LOCK_TAG) ?
                            "gui.gtlcore.recipe_lock.locked" : "gui.gtlcore.recipe_lock.unlocked"))
                    .append("]")
                    .withStyle(ChatFormatting.YELLOW));
        }
    }
}
