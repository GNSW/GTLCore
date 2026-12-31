package org.gtlcore.gtlcore.common.item;

import org.gtlcore.gtlcore.api.event.TerminalBuildEvent;
import org.gtlcore.gtlcore.api.pattern.AdvancedBlockPattern;
import org.gtlcore.gtlcore.integration.terminal.TerminalAccess;

import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.MultiblockMachineDefinition;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.*;
import com.gregtechceu.gtceu.api.machine.multiblock.WorkableMultiblockMachine;
import com.gregtechceu.gtceu.api.machine.multiblock.part.*;
import com.gregtechceu.gtceu.api.registry.GTRegistries;

import com.lowdragmc.lowdraglib.utils.BlockInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.common.MinecraftForge;

import it.unimi.dsi.fastutil.objects.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;

import static org.gtlcore.gtlcore.api.pattern.AdvancedBlockPattern.getAdvancedBlockPattern;
import static org.gtlcore.gtlcore.common.block.BlockMap.*;

/**
 * 代码参考自gtmthings
 * &#064;line <a href="https://github.com/liansishen/GTMThings">...</a>
 */

public final class TerminalBuildBehavior {

    private static final String ACTIVE_BLOCK_TYPE_TAG = "blocks";
    private static final String ACTIVE_TIER_TAG = "Tier";
    private static final String TIER_SELECTIONS_TAG = "TierSelections";

    private TerminalBuildBehavior() {}

    public static boolean canDetect(Player player) {
        return player.getMainHandItem().getItem() instanceof GtlTerminalItem && GtlTerminalConfig.get(player).buildActive();
    }

    public static InteractionResult useOnServer(UseOnContext context, Player player, CompoundTag tag) {
        var level = context.getLevel();
        var blockPos = context.getClickedPos();
        if (!TerminalAccess.canInteract(player, level, blockPos) || !TerminalAccess.canEdit(player, level, blockPos))
            return InteractionResult.PASS;
        var metaMachine = MetaMachine.getMachine(level, blockPos);
        if (!(metaMachine instanceof IMultiController controller)) return InteractionResult.PASS;
        var setting = getAutoBuildSetting(tag);
        if (MinecraftForge.EVENT_BUS.post(new TerminalBuildEvent(context, controller, setting))) return InteractionResult.CONSUME;
        var pattern = controller.getPattern();
        if (pattern == null) return InteractionResult.FAIL;
        AdvancedBlockPattern advancedPattern = getAdvancedBlockPattern(pattern);
        if (advancedPattern == null) return InteractionResult.FAIL;
        if (setting.isDismantleMode()) {
            advancedPattern.dismantleMultiblock(controller, player, setting);
        } else if (!controller.isFormed()) {
            advancedPattern.autoBuild(player, controller.getMultiblockState(), setting);
        } else if (metaMachine instanceof WorkableMultiblockMachine machine && setting.isReplaceMode()) {
            advancedPattern.autoBuild(player, controller.getMultiblockState(), setting);
            machine.onPartUnload();
        }
        return InteractionResult.CONSUME;
    }

    public static AutoBuildSetting getAutoBuildSetting(CompoundTag tag) {
        var autoBuildSetting = new AutoBuildSetting();
        if (!tag.isEmpty()) {
            autoBuildSetting.setRepeatCount(tag.getInt("RepeatCount"));
            autoBuildSetting.setNoHatchMode(tag.getBoolean("NoHatchMode"));
            autoBuildSetting.setReplaceMode(tag.getBoolean("ReplaceMode"));
            autoBuildSetting.setFlipped(tag.getBoolean("IsFlipped"));
            autoBuildSetting.setDismantleMode(tag.getBoolean("DismantleMode"));
            autoBuildSetting.setBoundAE(getBoundAE(tag));
            autoBuildSetting.setAeMode(tag.getBoolean("AeEnabled") && autoBuildSetting.getBoundAE() != null);
            for (var entry : tierBlockMap.object2ObjectEntrySet()) {
                Block selectedBlock = getSelectedTierBlock(tag, entry.getKey());
                if (selectedBlock != null) {
                    autoBuildSetting.addTierSelection(entry.getValue().get(), selectedBlock);
                }
            }
        }
        return autoBuildSetting;
    }

    @Nullable
    public static GlobalPos getBoundAE(CompoundTag tag) {
        if (!tag.contains("BoundAE", Tag.TAG_COMPOUND)) return null;
        CompoundTag node = tag.getCompound("BoundAE");
        if (!node.contains("dim", Tag.TAG_STRING) || !node.contains("X", Tag.TAG_INT) ||
                !node.contains("Y", Tag.TAG_INT) || !node.contains("Z", Tag.TAG_INT))
            return null;
        ResourceLocation dimension = ResourceLocation.tryParse(node.getString("dim"));
        if (dimension == null) return null;
        return GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dimension),
                new BlockPos(node.getInt("X"), node.getInt("Y"), node.getInt("Z")));
    }

    static Block getSelectedTierBlock(CompoundTag tag, String blockType) {
        var lazyTierBlocks = tierBlockMap.get(blockType);
        if (lazyTierBlocks == null) {
            return null;
        }
        Block[] tierBlocks = lazyTierBlocks.get();
        if (tierBlocks.length == 0) {
            return null;
        }

        if (tag.contains(TIER_SELECTIONS_TAG, Tag.TAG_COMPOUND)) {
            CompoundTag selections = tag.getCompound(TIER_SELECTIONS_TAG);
            if (selections.contains(blockType, Tag.TAG_STRING)) {
                ResourceLocation blockId = ResourceLocation.tryParse(selections.getString(blockType));
                if (blockId == null) {
                    return null;
                }
                Block selectedBlock = BuiltInRegistries.BLOCK.getOptional(blockId).orElse(null);
                return containsBlock(tierBlocks, selectedBlock) ? selectedBlock : null;
            }
        }

        if (!blockType.equals(tag.getString(ACTIVE_BLOCK_TYPE_TAG))) {
            return null;
        }
        int tier = Math.max(0, Math.min(tag.getInt(ACTIVE_TIER_TAG), tierBlocks.length - 1));
        return tierBlocks[tier];
    }

    private static boolean containsBlock(Block[] tierBlocks, Block selectedBlock) {
        if (selectedBlock == null) {
            return false;
        }
        for (Block tierBlock : tierBlocks) {
            if (tierBlock == selectedBlock) {
                return true;
            }
        }
        return false;
    }

    @Setter
    @Getter
    public static class AutoBuildSetting {

        @Getter(AccessLevel.NONE)
        private final Object2ObjectMap<Block, Block> tierReplacements = new Object2ObjectOpenHashMap<>();
        private final Set<Block> blocks = new ObjectOpenHashSet<>();
        private int repeatCount;
        private boolean noHatchMode, replaceMode, isFlipped, dismantleMode, aeMode;
        private GlobalPos boundAE;

        public AutoBuildSetting() {
            this.repeatCount = 0;
            this.noHatchMode = true;
            this.replaceMode = false;
            this.isFlipped = false;
            this.dismantleMode = false;
            this.aeMode = false;
        }

        private void addTierSelection(Block[] tierBlocks, Block selectedBlock) {
            for (Block tierBlock : tierBlocks) {
                this.tierReplacements.put(tierBlock, selectedBlock);
                this.blocks.add(tierBlock);
            }
        }

        public List<ItemStack> apply(BlockInfo[] blockInfos) {
            List<ItemStack> candidates = new ObjectArrayList<>();
            if (blockInfos != null) {
                for (var info : blockInfos) {
                    Block selectedTierBlock = this.tierReplacements.get(info.getBlockState().getBlock());
                    if (selectedTierBlock != null && blockInfos.length > 1) {
                        candidates.add(selectedTierBlock.asItem().getDefaultInstance());
                        return candidates;
                    }
                    if (info.getBlockState().getBlock() instanceof LiquidBlock liquidBlock) {
                        candidates.add(liquidBlock.getFluid().getBucket().getDefaultInstance());
                    } else if (info.getBlockState().getBlock() != Blocks.AIR) {
                        candidates.add(info.getItemStackForm());
                    }
                }
            }
            return candidates;
        }

        public boolean isPlaceHatch(BlockInfo[] blockInfos) {
            if (!this.noHatchMode) return true;
            if (blockInfos != null && blockInfos.length > 0) {
                var blockInfo = blockInfos[0];
                return !Hatch.Set.contains(blockInfo.getBlockState().getBlock());
            }
            return true;
        }

        public boolean shouldPreserveDuringDismantle(Block block) {
            return this.dismantleMode && this.noHatchMode && Hatch.Set.contains(block);
        }

        private static final class Hatch {

            public static final Set<Block> Set = new ObjectOpenHashSet<>();

            static {
                GTRegistries.MACHINES.forEach(d -> {
                    if (d.getRecipeTypes() != null || d instanceof MultiblockMachineDefinition) return;
                    var block = d.getBlock();
                    if (d.createMetaMachine((IMachineBlockEntity) d.getBlockEntityType().create(BlockPos.ZERO, block.defaultBlockState())) instanceof MultiblockPartMachine) Set.add(block);
                });
            }
        }
    }
}
