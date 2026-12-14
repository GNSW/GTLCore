package org.gtlcore.gtlcore.integration.jade.provider;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.api.machine.trait.ILockRecipe;
import org.gtlcore.gtlcore.api.machine.trait.IRecipeCapabilityMachine;

import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.feature.IRecipeLogicMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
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

    @Override
    protected void write(CompoundTag data, IRecipeLogicMachine capability) {
        var machine = capability.self();
        if (machine instanceof IRecipeCapabilityMachine distinctMachine) {
            data.putBoolean(DISTINCT_TAG, distinctMachine.isDistinct());
        }
        if (machine instanceof IMultiController && capability.getRecipeLogic() instanceof ILockRecipe lockRecipe) {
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
