package org.gtlcore.gtlcore.common.item.patternpacker;

import org.gtlcore.gtlcore.common.data.GTLItems;

import com.gregtechceu.gtceu.api.blockentity.MetaMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiPart;
import com.gregtechceu.gtceu.api.pattern.MultiblockWorldSavedData;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.registries.ForgeRegistries;

import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class PatternTapeItem extends Item {

    public PatternTapeItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null || !player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        BlockEntity be = context.getLevel().getBlockEntity(context.getClickedPos());
        if (be instanceof MetaMachineBlockEntity) {
            return useOn(context);
        }
        return InteractionResult.PASS;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player rawPlayer = context.getPlayer();
        if (rawPlayer == null || !rawPlayer.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }

        Level level = context.getLevel();
        if (level.isClientSide) {
            BlockEntity clientBe = level.getBlockEntity(context.getClickedPos());
            if (clientBe instanceof MetaMachineBlockEntity mmbe && PatternBufferPackUtil.isPackablePatternBuffer(mmbe.getMetaMachine())) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        }
        if (!(level instanceof ServerLevel serverLevel) || !(rawPlayer instanceof ServerPlayer player)) {
            return InteractionResult.PASS;
        }

        BlockPos pos = context.getClickedPos();
        BlockEntity be = serverLevel.getBlockEntity(pos);
        if (!(be instanceof MetaMachineBlockEntity mmbe)) {
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.not_pattern_buffer"),
                    true);
            return InteractionResult.FAIL;
        }

        MetaMachine machine = mmbe.getMetaMachine();
        if (!PatternBufferPackUtil.isPackablePatternBuffer(machine)) {
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.not_pattern_buffer"),
                    true);
            return InteractionResult.FAIL;
        }

        BlockState state = be.getBlockState();
        Block block = state.getBlock();
        ResourceLocation blockId = ForgeRegistries.BLOCKS.getKey(block);
        if (blockId == null) {
            return InteractionResult.FAIL;
        }

        if (player.isSpectator() || !player.mayBuild() || !serverLevel.mayInteract(player, pos)) {
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.no_permission"), true);
            return InteractionResult.FAIL;
        }

        // Capture wireless ME binding before BreakEvent triggers WirelessAeNetworkRuntime cleanup
        UUID wirelessFreq = PatternBufferPackUtil.captureWirelessFrequency(serverLevel, pos);

        BlockEvent.BreakEvent breakEvent = new BlockEvent.BreakEvent(serverLevel, pos, state, player);
        if (MinecraftForge.EVENT_BUS.post(breakEvent)) {
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.no_permission"), true);
            return InteractionResult.FAIL;
        }

        // Release bound proxy mirrors cleanly before capturing snapshot
        PatternBufferPackUtil.releaseAllProxies(machine);

        CompoundTag fullTag = be.saveWithFullMetadata();
        int patternCount = PatternBufferPackUtil.countPatterns(machine, fullTag);
        String customName = PatternBufferPackUtil.extractCustomName(machine, fullTag);
        PatternBufferPackUtil.sanitizeForStorage(fullTag);

        UUID packId = PackedBufferStorage.save(serverLevel.getServer(), fullTag);

        Set<IMultiController> controllers = new LinkedHashSet<>();
        if (machine instanceof IMultiPart part && part.getControllers() != null) {
            for (IMultiController controller : part.getControllers()) {
                if (controller != null) {
                    controllers.add(controller);
                }
            }
        }

        // Unload grid node/cover ticks cleanly and remove BE before setBlock so internal patterns/covers do not spill
        machine.onUnload();
        serverLevel.removeBlockEntity(pos);
        serverLevel.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);

        if (!controllers.isEmpty()) {
            MultiblockWorldSavedData mwsd = MultiblockWorldSavedData.getOrCreate(serverLevel);
            for (IMultiController controller : controllers) {
                if (controller != null && controller.self() != null && !controller.self().isInValid()) {
                    controller.onStructureInvalid();
                    mwsd.removeMapping(controller.getMultiblockState());
                    mwsd.addAsyncLogic(controller);
                }
            }
        }

        ItemStack parcel = GTLItems.PACKED_PATTERN_BUFFER.asStack();
        CompoundTag itemTag = parcel.getOrCreateTag();
        itemTag.putUUID("PackId", packId);
        itemTag.putString("BlockId", blockId.toString());
        itemTag.putInt("PatternCount", patternCount);
        if (!customName.isEmpty()) {
            itemTag.putString("CustomName", customName);
        }
        if (wirelessFreq != null) {
            itemTag.putUUID("WirelessFreq", wirelessFreq);
        }

        if (!player.getInventory().add(parcel)) {
            player.drop(parcel, false);
        }

        player.displayClientMessage(
                Component.translatable("message.gtlcore.pattern_tape.packed", block.getName(), patternCount), true);
        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.gtlcore.pattern_tape.usage").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.gtlcore.pattern_tape.unlimited").withStyle(ChatFormatting.AQUA));
    }
}
