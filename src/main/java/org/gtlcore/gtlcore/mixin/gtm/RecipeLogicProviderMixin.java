package org.gtlcore.gtlcore.mixin.gtm;

import org.gtlcore.gtlcore.api.machine.ISteamMachine;
import org.gtlcore.gtlcore.api.machine.trait.IRecipeStatus;
import org.gtlcore.gtlcore.api.utils.PowerUtils;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.monitor.MachineMonitorEntries;
import org.gtlcore.gtlcore.utils.NumberUtils;

import com.gregtechceu.gtceu.api.blockentity.MetaMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.trait.RecipeLogic;
import com.gregtechceu.gtceu.integration.jade.provider.CapabilityBlockProvider;
import com.gregtechceu.gtceu.integration.jade.provider.RecipeLogicProvider;
import com.gregtechceu.gtceu.utils.FormattingUtil;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.ITooltip;
import snownee.jade.api.config.IPluginConfig;

import static net.minecraft.ChatFormatting.*;

/**
 * @author EasterFG on 2024/12/10
 */
@Mixin(RecipeLogicProvider.class)
public abstract class RecipeLogicProviderMixin extends CapabilityBlockProvider<RecipeLogic> {

    protected RecipeLogicProviderMixin(ResourceLocation uid) {
        super(uid);
    }

    @Inject(method = "write(Lnet/minecraft/nbt/CompoundTag;Lcom/gregtechceu/gtceu/api/machine/trait/RecipeLogic;)V", at = @At("HEAD"), remap = false)
    protected void write(CompoundTag data, RecipeLogic capability, CallbackInfo ci) {
        if (capability instanceof IRecipeStatus status) {
            if (status.getRecipeStatus() != null && status.getRecipeStatus().reason() != null)
                data.putString("reason", Component.Serializer.toJson(status.getRecipeStatus().reason()));
            if (status.getWorkingStatus() != null && status.getWorkingStatus().reason() != null)
                data.putString("work_reason", Component.Serializer.toJson(status.getWorkingStatus().reason()));
        }
        MachineMonitorEntries.writeJadeMaxRecipeTier(data, capability.machine);
    }

    /**
     * @author gtlcore
     * @reason use PowerUtils MAX+n formatting for the Jade energy line.
     */
    @Overwrite(remap = false)
    protected void addTooltip(CompoundTag capData, ITooltip tooltip, Player player, BlockAccessor block,
                              BlockEntity blockEntity, IPluginConfig config) {
        if (capData.getBoolean("Working")) {
            var recipeInfo = capData.getCompound("Recipe");
            if (!recipeInfo.isEmpty()) {
                var EUt = recipeInfo.getLong("EUt");
                var isInput = recipeInfo.getBoolean("isInput");
                boolean isSteam = false;

                if (EUt != 0) {
                    if (blockEntity instanceof MetaMachineBlockEntity mbe) {
                        var machine = mbe.getMetaMachine();
                        if (machine instanceof ISteamMachine steamMachine) {
                            EUt = (long) Math.ceil(EUt * steamMachine.getConversionRate());
                            isSteam = true;
                        }
                    }

                    MutableComponent text;

                    if (isSteam) {
                        text = Component.literal(FormattingUtil.formatNumbers(EUt) + " mB/t").withStyle(GREEN);
                    } else {
                        long absEUt = Math.abs(EUt);
                        MutableComponent amps = null;
                        if (isInput && ConfigHolder.INSTANCE.jade.jadeAmpsByMaxRecipeTier &&
                                capData.contains(MachineMonitorEntries.JADE_MAX_RECIPE_TIER, Tag.TAG_INT)) {
                            amps = PowerUtils.approxAmpsTextAtTier((double) absEUt,
                                    capData.getInt(MachineMonitorEntries.JADE_MAX_RECIPE_TIER));
                        }
                        if (amps == null) amps = PowerUtils.ampsText(absEUt);
                        text = Component.literal(NumberUtils.formatLong(absEUt)).withStyle(RED)
                                .append(Component.literal(" EU/t").withStyle(RESET)
                                        .append(Component.literal(" (").withStyle(GREEN)
                                                .append(amps)
                                                .append(Component.literal(")").withStyle(GREEN))));
                    }

                    if (isInput) {
                        var component = isSteam ? Component.translatable("gtceu.jade.steam_consumption") :
                                Component.translatable("gtceu.top.energy_consumption");
                        tooltip.add(component.append(" ").append(text));
                    } else {
                        tooltip.add(Component.translatable("gtceu.top.energy_production").append(" ").append(text));
                    }
                }
            }
            String reason = capData.getString("work_reason");
            if (reason.isEmpty()) return;
            Component reasonComponent = Component.Serializer.fromJson(reason);
            if (reasonComponent == null) return;
            tooltip.add(Component.translatable("gtceu.recipe.fail.reason", reasonComponent).withStyle(RED));
        } else {
            String reason = capData.getString("reason");
            if (reason.isEmpty()) return;
            Component reasonComponent = Component.Serializer.fromJson(reason);
            if (reasonComponent == null) return;
            tooltip.add(Component.translatable("gtceu.recipe.fail.reason", reasonComponent).withStyle(RED));
        }
    }
}
