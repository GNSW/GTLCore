package org.gtlcore.gtlcore.common.item.patternpacker;

import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.item.manipulator.ManipulatorSavedData;
import org.gtlcore.gtlcore.common.item.manipulator.ManipulatorSnapshot;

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
            BlockPos clientPos = context.getClickedPos();
            BlockState clientState = level.getBlockState(clientPos);
            BlockEntity clientBe = level.getBlockEntity(clientPos);
            if (PatternBufferPackUtil.isPackableBlock(clientState.getBlock()) && clientBe instanceof MetaMachineBlockEntity mmbe && PatternBufferPackUtil.isPackableMachine(mmbe.getMetaMachine())) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        }
        if (!(level instanceof ServerLevel serverLevel) || !(rawPlayer instanceof ServerPlayer player)) {
            return InteractionResult.PASS;
        }

        BlockPos pos = context.getClickedPos();
        BlockState state = serverLevel.getBlockState(pos);
        Block block = state.getBlock();
        ResourceLocation blockId = ForgeRegistries.BLOCKS.getKey(block);
        BlockEntity be = serverLevel.getBlockEntity(pos);
        if (blockId == null || !PatternBufferPackUtil.isPackableBlock(block) || !(be instanceof MetaMachineBlockEntity mmbe) || !PatternBufferPackUtil.isPackableMachine(mmbe.getMetaMachine())) {
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.not_pattern_buffer"),
                    true);
            return InteractionResult.FAIL;
        }

        if (player.isSpectator() || !player.mayBuild() || !serverLevel.mayInteract(player, pos)) {
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.no_permission"), true);
            return InteractionResult.FAIL;
        }

        MetaMachine machine = mmbe.getMetaMachine();
        ManipulatorSnapshot snapshot = ManipulatorSnapshot.capturePatternBuffer(serverLevel, pos, player);
        long snapshotBytes = snapshot.save().sizeInBytes();
        ManipulatorSavedData savedData = ManipulatorSavedData.get(serverLevel.getServer());
        if (!savedData.canStorePackedBuffer(snapshotBytes)) {
            player.displayClientMessage(Component.translatable("mm.error.snapshot_size"), true);
            return InteractionResult.FAIL;
        }

        // Capture read-only state and rollback snapshot before posting BreakEvent or touching world/proxies
        UUID wirelessFreq = PatternBufferPackUtil.captureWirelessFrequency(serverLevel, pos);
        CompoundTag fullTag = be.saveWithFullMetadata();
        int patternCount = PatternBufferPackUtil.countPatterns(machine, fullTag);
        String customName = PatternBufferPackUtil.extractCustomName(machine, fullTag);
        Runnable proxyReleaser = PatternBufferPackUtil.captureProxyReleaser(machine);

        Set<IMultiController> controllers = new LinkedHashSet<>();
        if (machine instanceof IMultiPart part && part.getControllers() != null) {
            for (IMultiController controller : part.getControllers()) {
                if (controller != null) {
                    controllers.add(controller);
                }
            }
        }

        BlockEvent.BreakEvent breakEvent = new BlockEvent.BreakEvent(serverLevel, pos, state, player);
        if (MinecraftForge.EVENT_BUS.post(breakEvent)) {
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.no_permission"), true);
            return InteractionResult.FAIL;
        }

        // Unload grid node/cover ticks and remove BE before setBlock so internal patterns/covers do not spill
        machine.onUnload();
        serverLevel.removeBlockEntity(pos);
        boolean removed = serverLevel.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        if (!removed || !serverLevel.getBlockState(pos).isAir()) {
            serverLevel.setBlock(pos, state, Block.UPDATE_ALL);
            CompoundTag rollbackTag = fullTag.copy();
            rollbackTag.putInt("x", pos.getX());
            rollbackTag.putInt("y", pos.getY());
            rollbackTag.putInt("z", pos.getZ());
            BlockEntity restoredBe = BlockEntity.loadStatic(pos, state, rollbackTag);
            if (restoredBe != null) {
                serverLevel.setBlockEntity(restoredBe);
            }
            if (wirelessFreq != null) {
                PatternBufferPackUtil.restoreWirelessFrequency(serverLevel, pos, wirelessFreq);
            }
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.no_permission"), true);
            return InteractionResult.FAIL;
        }

        proxyReleaser.run();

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

        UUID packId = savedData.putPackedBuffer(blockId, snapshot, wirelessFreq, snapshotBytes);

        // Client item NBT carries only the server reference UUID plus display-only tooltip hints
        ItemStack parcel = GTLItems.PACKED_PATTERN_BUFFER.asStack();
        CompoundTag itemTag = parcel.getOrCreateTag();
        itemTag.putUUID("PackId", packId);
        itemTag.putString("BlockId", blockId.toString());
        itemTag.putInt("PatternCount", patternCount);
        if (!customName.isEmpty()) {
            itemTag.putString("CustomName", customName);
        }
        if (wirelessFreq != null) {
            itemTag.putBoolean("HasWireless", true);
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
