package org.gtlcore.gtlcore.integration.kjs.events;

import org.gtlcore.gtlcore.mixin.mc.ServerPlayerGameModeAccessor;

import com.gregtechceu.gtceu.api.capability.GTCapabilityHelper;
import com.gregtechceu.gtceu.api.machine.feature.IRecipeLogicMachine;
import com.gregtechceu.gtceu.api.machine.feature.ITieredMachine;
import com.gregtechceu.gtceu.api.recipe.RecipeHelper;
import com.gregtechceu.gtceu.common.data.GTRecipeTypes;
import com.gregtechceu.gtceu.utils.FormattingUtil;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.common.util.FakePlayer;

import com.hepdd.gtmthings.api.misc.WirelessEnergyManager;

import java.math.BigInteger;

import static org.gtlcore.gtlcore.integration.kjs.events.C2Events.*;

final class C2Tools {

    private C2Tools() {}

    private static BlockPos target(ServerPlayer player) {
        return ((BlockHitResult) player.pick(5, 1, false)).getBlockPos();
    }

    static void twist(ServerPlayer player, Item item, boolean wireless) {
        if (player instanceof FakePlayer || !player.isSteppingCarefully()) return;
        var logic = GTCapabilityHelper.getRecipeLogic(player.level(), target(player), null);
        if (logic == null || !logic.isWorking() || logic.getLastRecipe() == null) return;
        int duration = logic.getDuration();
        int progress = logic.getProgress();
        var machine = logic.getMachine();
        if (wireless) {
            int remaining = duration - progress;
            int skipped = remaining / 2;
            long eut = RecipeHelper.getInputEUt(logic.getLastRecipe());
            if (skipped <= 0 || eut <= 0) return;
            BigInteger cost = BigInteger.valueOf(eut).multiply(BigInteger.valueOf(skipped)).shiftLeft(3);
            if (WirelessEnergyManager.addEUToGlobalEnergyMap(player.getUUID(), cost.negate(), machine)) {
                logic.setProgress(progress + skipped);
                message(player, "kubejs.message.c2.time_twister.wireless_cost", FormattingUtil.formatNumbers(cost), skipped);
            }
            return;
        }
        if (player.isCreative()) {
            logic.setProgress(duration - progress - 20);
            return;
        }
        if (machine instanceof IRecipeLogicMachine recipeMachine &&
                recipeMachine.getRecipeType() == GTRecipeTypes.PRIMITIVE_BLAST_FURNACE_RECIPES) {
            logic.setProgress(progress + 100);
        } else if (machine instanceof ITieredMachine tiered && tiered.getTier() < 4 && duration > 40 &&
                RecipeHelper.getInputEUt(logic.getLastRecipe()) > 0) {
                    int ticks = duration > 400 ? 40 : duration > 200 ? 20 : 10;
                    logic.setProgress(progress + (4 - tiered.getTier()) * ticks);
                } else {
                    return;
                }
        var held = player.getMainHandItem();
        held.hurtAndBreak(1, player, owner -> {});
        if (held.isEmpty()) player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        var tag = data(player);
        int charges = tag.getInt("tt");
        tag.putInt("tt", charges - 1);
        if (charges > 0) {
            message(player, "kubejs.message.c2.time_twister.uses", charges - 1);
        } else {
            player.getCooldowns().addCooldown(item, 20);
        }
    }

    static void changeSpeed(ServerPlayer player) {
        if (!is(player.getMainHandItem(), VAJRA)) return;
        var tool = player.getMainHandItem().getOrCreateTagElement("GT.Tool");
        float speed = tool.getFloat("ToolSpeed");
        int step = player.isSteppingCarefully() ? 10 : 1;
        speed = speed < 100 ? speed + step : speed < 1000 ? speed + step * 10 : 10;
        tool.putFloat("ToolSpeed", speed);
        message(player, "kubejs.message.c2.vajra.speed", speed == (int) speed ? Integer.toString((int) speed) : Float.toString(speed));
    }

    static void toggleMagnet(ServerPlayer player, ItemStack stack) {
        if (!player.isSteppingCarefully() || ((ServerPlayerGameModeAccessor) player.gameMode).gtlcore$isDestroyingBlock()) return;
        var tag = stack.getOrCreateTagElement("GT.Behaviours");
        boolean enabled = tag.getByte("RelocateMinedBlocks") == 1;
        if (enabled) tag.remove("RelocateMinedBlocks");
        else tag.putByte("RelocateMinedBlocks", (byte) 1);
        message(player, enabled ? "kubejs.message.c2.vajra.magnet_off" : "kubejs.message.c2.vajra.magnet_on");
    }

    static void commandWand(ServerPlayer player) {
        BlockPos pos = target(player);
        var level = player.serverLevel();
        Block block = level.getBlockState(pos).getBlock();
        if (BuiltInRegistries.BLOCK.getKey(block).toString().equals(AGGREGATION_CORE) && level.isEmptyBlock(pos.above())) {
            var offhand = player.getOffhandItem();
            if (offhand.getItem() instanceof BlockItem item && isCommandBlock(item.getBlock()) &&
                    level.setBlockAndUpdate(pos.above(), item.getBlock().defaultBlockState())) {
                offhand.shrink(1);
            }
        } else if (player.isSteppingCarefully() && isCommandBlock(block) && level.removeBlock(pos, false)) {
            var drop = new ItemEntity(level, pos.getX(), pos.getY(), pos.getZ(), new ItemStack(block), 0, 0.2, 0);
            drop.setDefaultPickUpDelay();
            level.addFreshEntity(drop);
        }
    }

    static void removeCommandBlock(ServerPlayer player, BlockPos pos) {
        if (isCommandBlock(player.level().getBlockState(pos).getBlock())) {
            player.level().removeBlock(pos, false);
        }
    }

    private static boolean isCommandBlock(Block block) {
        return block == Blocks.COMMAND_BLOCK || block == Blocks.CHAIN_COMMAND_BLOCK || block == Blocks.REPEATING_COMMAND_BLOCK;
    }
}
