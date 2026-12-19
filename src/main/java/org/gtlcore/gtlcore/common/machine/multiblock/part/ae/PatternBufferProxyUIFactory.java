package org.gtlcore.gtlcore.common.machine.multiblock.part.ae;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.wildcard.MEStockingWildcardPatternBufferPartMachine;

import com.gregtechceu.gtceu.api.block.IMachineBlock;
import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;

import com.lowdragmc.lowdraglib.gui.factory.UIFactory;
import com.lowdragmc.lowdraglib.gui.modular.ModularUI;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import org.jetbrains.annotations.Nullable;

/**
 * Opens a pattern buffer's own UI for its proxies, including when the client does not track the buffer's chunk.
 *
 * <p>
 * Keep this class in Java so {@code javac} copies {@link OnlyIn @OnlyIn(Dist.CLIENT)} onto the synthetic generic
 * bridge of {@link #readHolderFromSyncData(FriendlyByteBuf)}; otherwise Forge's {@code RuntimeDistCleaner} leaves that
 * bridge behind on dedicated servers.
 */
public final class PatternBufferProxyUIFactory extends UIFactory<MEPatternBufferPartMachineBase> {

    public static final PatternBufferProxyUIFactory INSTANCE = new PatternBufferProxyUIFactory();

    private PatternBufferProxyUIFactory() {
        super(GTLCore.id("pattern_buffer_proxy"));
    }

    @Nullable
    public static MEPatternBufferPartMachineBase getClientBuffer(@Nullable Level level, @Nullable BlockPos pos) {
        if (level == null || pos == null) {
            return null;
        }

        // Level.getBlockEntity can create and register a missing block entity.
        LevelChunk chunk = level.getChunkSource().getChunkNow(
                SectionPos.blockToSectionCoord(pos.getX()),
                SectionPos.blockToSectionCoord(pos.getZ()));
        if (chunk == null) {
            return null;
        }

        BlockEntity blockEntity = chunk.getBlockEntities().get(pos);
        if (blockEntity instanceof IMachineBlockEntity holder &&
                holder.getMetaMachine() instanceof MEPatternBufferPartMachineBase buffer &&
                !buffer.isInValid()) {
            return buffer;
        }

        return null;
    }

    @Override
    protected void writeHolderToSyncData(FriendlyByteBuf syncData, MEPatternBufferPartMachineBase holder) {
        syncData.writeBlockPos(holder.getPos());
        syncData.writeVarInt(Block.getId(holder.getBlockState()));

        if (holder instanceof MEStockingPatternBufferPartMachine stocking) {
            syncData.writeVarInt(stocking.getPage());
        } else if (holder instanceof MEStockingWildcardPatternBufferPartMachine stocking) {
            syncData.writeVarInt(stocking.getPage());
        }

        syncData.writeUtf(holder.getCustomName());
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    @Nullable
    protected MEPatternBufferPartMachineBase readHolderFromSyncData(FriendlyByteBuf syncData) {
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            return null;
        }

        BlockPos pos = syncData.readBlockPos();
        BlockState state = Block.stateById(syncData.readVarInt());

        MEPatternBufferPartMachineBase local = getClientBuffer(level, pos);
        if (local != null && local.getBlockState().getBlock() != state.getBlock()) {
            local = null;
        }

        MEPatternBufferPartMachineBase buffer = local;
        if (buffer == null) {
            if (!(state.getBlock() instanceof IMachineBlock machineBlock)) {
                return null;
            }

            BlockEntity blockEntity = machineBlock.newBlockEntity(pos, state);
            if (!(blockEntity instanceof IMachineBlockEntity machineHolder) ||
                    !(machineHolder.getMetaMachine() instanceof MEPatternBufferPartMachineBase virtualBuffer)) {
                return null;
            }

            blockEntity.setLevel(level);
            buffer = virtualBuffer;
        }

        // Widget data follows immediately, even when the client already tracks the buffer.
        if (buffer instanceof MEStockingPatternBufferPartMachine stocking) {
            int page = syncData.readVarInt();
            if (local == null) {
                stocking.setPage(page);
            }
        } else if (buffer instanceof MEStockingWildcardPatternBufferPartMachine stocking) {
            int page = syncData.readVarInt();
            if (local == null) {
                stocking.setPage(page);
            }
        }

        String customName = syncData.readUtf();
        if (local == null) {
            buffer.setCustomName(customName);
        }

        return buffer;
    }

    @Override
    @Nullable
    protected ModularUI createUITemplate(@Nullable MEPatternBufferPartMachineBase holder, Player entityPlayer) {
        if (holder == null) {
            return null;
        }

        ModularUI ui = holder.createUI(entityPlayer);
        if (ui == null) {
            return null;
        }

        if (holder instanceof MEPatternBufferPartMachine patternBuffer) {
            ui.widget(new PatternBufferProxySyncWidget(patternBuffer));
        }

        return ui;
    }
}
