package org.gtlcore.gtlcore.common.item.patternpacker;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.item.manipulator.ManipulatorSavedData;
import org.gtlcore.gtlcore.common.item.manipulator.ManipulatorSettings;

import com.gregtechceu.gtceu.api.block.IMachineBlock;
import com.gregtechceu.gtceu.api.blockentity.MetaMachineBlockEntity;
import com.gregtechceu.gtceu.api.data.RotationState;
import com.gregtechceu.gtceu.api.machine.MetaMachine;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.registries.ForgeRegistries;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

public class PackedPatternBufferItem extends Item {

    public PackedPatternBufferItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level instanceof ServerLevel serverLevel) || !(context.getPlayer() instanceof ServerPlayer player)) {
            return InteractionResult.PASS;
        }

        ItemStack stack = context.getItemInHand();
        CompoundTag itemTag = stack.getTag();
        if (itemTag == null || !itemTag.hasUUID("PackId")) {
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.missing_data"), true);
            return InteractionResult.FAIL;
        }

        UUID packId = itemTag.getUUID("PackId");
        ManipulatorSavedData savedData = ManipulatorSavedData.get(serverLevel.getServer());
        ManipulatorSavedData.PackedPatternBuffer record = savedData.takePackedBuffer(packId);
        if (record == null) {
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.missing_data"), true);
            return InteractionResult.FAIL;
        }

        Block targetBlock = ForgeRegistries.BLOCKS.getValue(record.blockId());
        if (!(targetBlock instanceof IMachineBlock)) {
            savedData.restorePackedBuffer(packId, record);
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.missing_data"), true);
            return InteractionResult.FAIL;
        }

        BlockPos clickedPos = context.getClickedPos();
        BlockState clickedState = serverLevel.getBlockState(clickedPos);
        BlockPos placePos = clickedState.canBeReplaced() ? clickedPos : clickedPos.relative(context.getClickedFace());

        if (!serverLevel.isInWorldBounds(placePos) || !serverLevel.getBlockState(placePos).canBeReplaced()) {
            savedData.restorePackedBuffer(packId, record);
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.cannot_place"), true);
            return InteractionResult.FAIL;
        }

        if (player.isSpectator() || !player.mayBuild() || !serverLevel.mayInteract(player, placePos) || ForgeEventFactory.onBlockPlace(
                player, BlockSnapshot.create(serverLevel.dimension(), serverLevel, placePos),
                context.getClickedFace())) {
            savedData.restorePackedBuffer(packId, record);
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.no_permission"), true);
            return InteractionResult.FAIL;
        }

        BlockState originalState = serverLevel.getBlockState(placePos);
        Direction facing = resolvePlacementFacing(context, targetBlock);
        BlockState newState = buildOrientedState(targetBlock, facing);

        if (!serverLevel.setBlock(placePos, newState, Block.UPDATE_ALL) || !serverLevel.getBlockState(placePos).is(targetBlock)) {
            serverLevel.setBlock(placePos, originalState, Block.UPDATE_ALL);
            savedData.restorePackedBuffer(packId, record);
            player.displayClientMessage(Component.translatable("message.gtlcore.pattern_tape.cannot_place"), true);
            return InteractionResult.FAIL;
        }

        try {
            targetBlock.setPlacedBy(serverLevel, placePos, newState, player, new ItemStack(targetBlock.asItem()));
            record.snapshot().restore(serverLevel, placePos, player, new ManipulatorSettings());

            BlockEntity newBe = serverLevel.getBlockEntity(placePos);
            if (newBe instanceof MetaMachineBlockEntity mmbe) {
                MetaMachine machine = mmbe.getMetaMachine();
                if (machine != null) {
                    if (facing != null && machine.hasFrontFacing() && machine.isFacingValid(facing) && machine.getCoverContainer().getCoverAtSide(facing) == null) {
                        machine.setFrontFacing(facing);
                    }
                    PatternBufferPackUtil.onRestored(machine, player);
                }
            }

            // 与物操移动同源：优先消费快照里逐条带 Side 的 Wireless 绑定，旧包裹才退回单值 wirelessFreq
            if (!PatternBufferPackUtil.restoreWireless(serverLevel, placePos, record.snapshot().data()) &&
                    record.wirelessFreq() != null) {
                PatternBufferPackUtil.restoreWirelessFrequency(serverLevel, placePos, record.wirelessFreq());
            }
            // 打包时这些镜像被解除绑定；回放到新坐标，否则它们永久指向已消失的旧缓冲区
            PatternBufferPackUtil.rebindBoundProxies(serverLevel, placePos, itemTag.getLongArray("Proxies"));

            BlockEntity finalBe = serverLevel.getBlockEntity(placePos);
            if (finalBe != null) {
                finalBe.setChanged();
            }
            BlockState currentState = serverLevel.getBlockState(placePos);
            serverLevel.sendBlockUpdated(placePos, currentState, currentState, Block.UPDATE_ALL);
            serverLevel.updateNeighborsAt(placePos, targetBlock);
        } catch (RuntimeException exception) {
            GTLCore.LOGGER.error("Failed to restore packed pattern buffer {} at {}", packId, placePos, exception);
            serverLevel.removeBlockEntity(placePos);
            serverLevel.setBlock(placePos, originalState, Block.UPDATE_ALL);
            savedData.restorePackedBuffer(packId, record);
            player.displayClientMessage(Component.translatable("mm.error.restore"), true);
            return InteractionResult.FAIL;
        }

        // PackIds are strictly single-use, including in Creative mode, so copied stacks cannot dupe buffers
        stack.shrink(1);

        player.displayClientMessage(
                Component.translatable("message.gtlcore.pattern_tape.restored", targetBlock.getName()), true);
        return InteractionResult.CONSUME;
    }

    private static Direction resolvePlacementFacing(UseOnContext context, Block targetBlock) {
        if (context.getPlayer() != null && targetBlock instanceof IMachineBlock machineBlock) {
            Direction lookFacing = Direction.orderedByNearest(context.getPlayer())[0].getOpposite();
            RotationState rs = machineBlock.getRotationState();
            if (rs != RotationState.NONE && rs.test(lookFacing)) {
                return lookFacing;
            }
        }
        return context.getHorizontalDirection().getOpposite();
    }

    private static BlockState buildOrientedState(Block targetBlock, Direction facing) {
        BlockState state = targetBlock.defaultBlockState();
        if (targetBlock instanceof IMachineBlock machineBlock) {
            RotationState rs = machineBlock.getRotationState();
            if (rs != RotationState.NONE && rs.property != null && rs.test(facing) && state.hasProperty(rs.property)) {
                state = state.setValue(rs.property, facing);
            }
        }
        return state;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.hasUUID("PackId") || !tag.contains("BlockId")) {
            tooltip.add(Component.translatable("tooltip.gtlcore.packed_pattern_buffer.empty")
                    .withStyle(ChatFormatting.RED));
            return;
        }

        String rawBlockId = tag.getString("BlockId");
        ResourceLocation blockId = ResourceLocation.tryParse(rawBlockId);
        Block block = blockId != null ? ForgeRegistries.BLOCKS.getValue(blockId) : null;
        Component machineName = block != null ? block.getName() : Component.literal(rawBlockId);

        tooltip.add(Component.translatable("tooltip.gtlcore.packed_pattern_buffer.machine", machineName)
                .withStyle(ChatFormatting.GOLD));
        if (tag.contains("CustomName")) {
            String customName = tag.getString("CustomName");
            if (!customName.isEmpty()) {
                tooltip.add(Component.translatable("tooltip.gtlcore.packed_pattern_buffer.custom_name", customName)
                        .withStyle(ChatFormatting.YELLOW));
            }
        }
        int count = tag.getInt("PatternCount");
        tooltip.add(Component.translatable("tooltip.gtlcore.packed_pattern_buffer.count", count)
                .withStyle(ChatFormatting.AQUA));
        if (tag.getBoolean("HasWireless") || tag.hasUUID("WirelessFreq")) {
            tooltip.add(Component.translatable("tooltip.gtlcore.packed_pattern_buffer.wireless")
                    .withStyle(ChatFormatting.LIGHT_PURPLE));
        }
        tooltip.add(Component.translatable("tooltip.gtlcore.packed_pattern_buffer.tip")
                .withStyle(ChatFormatting.GRAY));
    }
}
