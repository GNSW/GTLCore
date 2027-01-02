package org.gtlcore.gtlcore.api.pattern;

import org.gtlcore.gtlcore.common.item.TerminalBuildBehavior;
import org.gtlcore.gtlcore.integration.ae2.wireless.CuriosCompat;
import org.gtlcore.gtlcore.integration.terminal.StableBlockCandidates;
import org.gtlcore.gtlcore.integration.terminal.TerminalAccess;
import org.gtlcore.gtlcore.mixin.gtm.api.machine.IMultiblockStateInvoker;
import org.gtlcore.gtlcore.utils.DirectionalBlockStates;

import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.machine.multiblock.WorkableMultiblockMachine;
import com.gregtechceu.gtceu.api.pattern.BlockPattern;
import com.gregtechceu.gtceu.api.pattern.MultiblockState;
import com.gregtechceu.gtceu.api.pattern.TraceabilityPredicate;
import com.gregtechceu.gtceu.api.pattern.predicates.SimplePredicate;
import com.gregtechceu.gtceu.api.pattern.util.RelativeDirection;

import com.lowdragmc.lowdraglib.utils.BlockInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.PlayerInvWrapper;

import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.MEStorage;
import appeng.blockentity.grid.AENetworkBlockEntity;
import it.unimi.dsi.fastutil.ints.IntObjectPair;
import it.unimi.dsi.fastutil.objects.*;
import org.apache.commons.lang3.ArrayUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import oshi.util.tuples.Triplet;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.*;
import java.util.function.Supplier;

/**
 * 代码参考自gtmthings
 * &#064;line <a href="https://github.com/liansishen/GTMThings">...</a>
 */

public class AdvancedBlockPattern extends BlockPattern {

    public static final String MATCHED_REPETITIONS_CONTEXT = "gtlcore:matched_repetitions";
    public static final String MATCHED_MIN_Z_CONTEXT = "gtlcore:matched_min_z";

    static Direction[] FACINGS = { Direction.SOUTH, Direction.NORTH, Direction.WEST, Direction.EAST, Direction.UP,
            Direction.DOWN };
    static Direction[] FACINGS_H = { Direction.SOUTH, Direction.NORTH, Direction.WEST, Direction.EAST };

    protected final int[][] aisleRepetitions;
    protected final RelativeDirection[] structureDir;
    protected final TraceabilityPredicate[][][] blockMatches; // [z][y][x]
    protected final int fingerLength; // z size
    protected final int thumbLength; // y size
    protected final int palmLength; // x size
    protected final int[] centerOffset; // x, y, z, minZ, maxZ
    protected final PatternGroups groups;

    public AdvancedBlockPattern(TraceabilityPredicate[][][] predicatesIn, RelativeDirection[] structureDir, int[][] aisleRepetitions, int[] centerOffset) {
        this(predicatesIn, structureDir, aisleRepetitions, centerOffset, null);
    }

    public AdvancedBlockPattern(TraceabilityPredicate[][][] predicatesIn, RelativeDirection[] structureDir, int[][] aisleRepetitions, int[] centerOffset,
                                @Nullable PatternGroups groups) {
        super(predicatesIn, structureDir, aisleRepetitions, centerOffset);
        this.blockMatches = predicatesIn;
        this.fingerLength = predicatesIn.length;
        this.structureDir = structureDir;
        this.aisleRepetitions = aisleRepetitions;

        if (this.fingerLength > 0) {
            this.thumbLength = predicatesIn[0].length;

            if (this.thumbLength > 0) {
                this.palmLength = predicatesIn[0][0].length;
            } else {
                this.palmLength = 0;
            }
        } else {
            this.thumbLength = 0;
            this.palmLength = 0;
        }

        this.centerOffset = centerOffset;
        this.groups = groups == null || groups.aisleCount() != this.fingerLength ?
                PatternGroups.identity(aisleRepetitions) : groups;
    }

    public static AdvancedBlockPattern getAdvancedBlockPattern(BlockPattern blockPattern) {
        try {
            Class<?> clazz = BlockPattern.class;
            // blockMatches
            Field blockMatchesField = clazz.getDeclaredField("blockMatches");
            blockMatchesField.setAccessible(true);
            TraceabilityPredicate[][][] blockMatches = (TraceabilityPredicate[][][]) blockMatchesField.get(blockPattern);
            // structureDir
            Field structureDirField = clazz.getDeclaredField("structureDir");
            structureDirField.setAccessible(true);
            RelativeDirection[] structureDir = (RelativeDirection[]) structureDirField.get(blockPattern);
            // aisleRepetitions
            Field aisleRepetitionsField = clazz.getDeclaredField("aisleRepetitions");
            aisleRepetitionsField.setAccessible(true);
            int[][] aisleRepetitions = (int[][]) aisleRepetitionsField.get(blockPattern);
            // centerOffset
            Field centerOffsetField = clazz.getDeclaredField("centerOffset");
            centerOffsetField.setAccessible(true);
            int[] centerOffset = (int[]) centerOffsetField.get(blockPattern);

            PatternGroups groups = blockPattern instanceof BlockPatternAccessor accessor ? accessor.gtlcore$groups() : null;
            return new AdvancedBlockPattern(blockMatches, structureDir, aisleRepetitions, centerOffset, groups);
        } catch (Exception e) {
            return null;
        }
    }

    private net.minecraft.world.level.material.Fluid getFluid(ItemStack stack) {
        if (stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() instanceof LiquidBlock liquidBlock) {
            return sourceFluid(liquidBlock.getFluid());
        } else if (stack.getItem() instanceof BucketItem bucketItem) {
            return sourceFluid(bucketItem.getFluid());
        }
        return null;
    }

    private static net.minecraft.world.level.material.Fluid sourceFluid(net.minecraft.world.level.material.Fluid fluid) {
        return fluid instanceof FlowingFluid flowing ? flowing.getSource() : fluid;
    }

    public void autoBuild(Player player, MultiblockState worldState,
                          TerminalBuildBehavior.AutoBuildSetting autoBuildSetting) {
        Level world = player.level();
        // Terminal probes must not clear the state used by the asynchronous structure checker.
        MultiblockState buildState = new MultiblockState(world, worldState.controllerPos);
        clearWorldState(buildState);
        IMultiController controller = worldState.getController();
        BlockPos centerPos = controller.self().getPos();
        Direction facing = controller.self().getFrontFacing();
        Direction upwardsFacing = controller.self().getUpwardsFacing();
        boolean isFlipped = autoBuildSetting.isFlipped();
        boolean aeMode = autoBuildSetting.isAeMode();

        Map<Supplier<BlockInfo[]>, BlockInfo[]> candidateCache = new IdentityHashMap<>();
        // The original transform is linear; resolve the orientation once per build.
        BlockPos basisX = setActualRelativeOffset(1, 0, 0, facing, upwardsFacing, isFlipped);
        BlockPos basisY = setActualRelativeOffset(0, 1, 0, facing, upwardsFacing, isFlipped);
        BlockPos basisZ = setActualRelativeOffset(0, 0, 1, facing, upwardsFacing, isFlipped);

        GlobalPos boundCoord = autoBuildSetting.getBoundAE();
        IGrid grid = aeMode ? findBestGrid(world, player, boundCoord) : null;
        var aeInventory = grid != null ? grid.getStorageService().getInventory() : null;

        IActionSource source = IActionSource.ofPlayer(player);

        Object2IntOpenHashMap<SimplePredicate> cacheGlobal = new Object2IntOpenHashMap<>(buildState.getGlobalCount());
        Object2IntOpenHashMap<SimplePredicate> cacheLayer = new Object2IntOpenHashMap<>(buildState.getLayerCount());
        Object2ObjectOpenHashMap<BlockPos, Object> blocks = new Object2ObjectOpenHashMap<>();
        Object2ObjectOpenHashMap<BlockPos, BlockState> exactStates = new Object2ObjectOpenHashMap<>();
        ObjectOpenHashSet<BlockPos> placeBlockPos = new ObjectOpenHashSet<>();
        blocks.put(centerPos, controller);
        if (controller.isFormed() && autoBuildSetting.isReplaceMode()) controller.onStructureInvalid();

        int[] repeat = getConfiguredRepetitions(autoBuildSetting.getRepeatCount());

        int[] order = this.groups.sliceOrder(repeat);
        // Repeated slices before the controller affect its offset even without repeat groups.
        int startDepth = controllerDepth(order);
        int minZ = startDepth >= 0 ? -startDepth : -centerOffset[4];

        for (int step = 0, z = minZ; step < order.length; step++, z++) {
            int c = order[step];
            cacheLayer.clear();
            for (int b = 0, y = -centerOffset[1]; b < this.thumbLength; b++, y++) {
                for (int a = 0, x = -centerOffset[0]; a < this.palmLength; a++, x++) {
                    TraceabilityPredicate predicate = this.blockMatches[c][b][a];
                    if (predicate.isAny()) continue;
                    BlockPos pos = new BlockPos(
                            centerPos.getX() + basisX.getX() * x + basisY.getX() * y + basisZ.getX() * z,
                            centerPos.getY() + basisX.getY() * x + basisY.getY() * y + basisZ.getY() * z,
                            centerPos.getZ() + basisX.getZ() * x + basisY.getZ() * y + basisZ.getZ() * z);
                    if (!TerminalAccess.canEdit(player, world, pos)) continue;
                    updateWorldState(buildState, pos, predicate);
                    ItemStack itemStack = null;
                    if (!world.isEmptyBlock(pos)) {
                        Block block = world.getBlockState(pos).getBlock();
                        if (autoBuildSetting.getBlocks().contains(block) && autoBuildSetting.isReplaceMode()) {
                            itemStack = block.asItem().getDefaultInstance();
                        } else {
                            blocks.put(pos, world.getBlockState(pos));
                            for (SimplePredicate limit : predicate.limited) limit.testLimited(buildState);
                            continue;
                        }
                    }

                    boolean find = false;
                    BlockInfo[] infos = new BlockInfo[0];
                    for (var limit : predicate.limited) {
                        if (limit.candidates != null && !autoBuildSetting.isPlaceHatch(buildCandidates(candidateCache, limit.candidates))) continue;
                        if (limit.minLayerCount > 0) {
                            int curr = cacheLayer.getInt(limit);
                            if (curr < limit.minLayerCount &&
                                    (limit.maxLayerCount == -1 || curr < limit.maxLayerCount)) {
                                cacheLayer.addTo(limit, 1);
                                infos = buildCandidates(candidateCache, limit.candidates);
                                find = true;
                                break;
                            }
                        }
                    }
                    if (!find) {
                        for (var limit : predicate.limited) {
                            if (limit.candidates != null && !autoBuildSetting.isPlaceHatch(buildCandidates(candidateCache, limit.candidates))) continue;
                            if (limit.minCount > 0) {
                                int curr = cacheGlobal.getInt(limit);
                                if (curr < limit.minCount && (limit.maxCount == -1 || curr < limit.maxCount)) {
                                    cacheGlobal.addTo(limit, 1);
                                    infos = buildCandidates(candidateCache, limit.candidates);
                                    find = true;
                                    break;
                                }
                            }
                        }
                    }
                    if (!find) { // no limited
                        for (SimplePredicate limit : predicate.limited) {
                            if (limit.candidates != null && !autoBuildSetting.isPlaceHatch(buildCandidates(candidateCache, limit.candidates)))
                                continue;
                            if (limit.maxLayerCount != -1 &&
                                    cacheLayer.getOrDefault(limit, Integer.MAX_VALUE) == limit.maxLayerCount) {
                                continue;
                            }
                            if (limit.maxCount != -1 &&
                                    cacheGlobal.getOrDefault(limit, Integer.MAX_VALUE) == limit.maxCount) {
                                continue;
                            }
                            cacheLayer.addTo(limit, 1);
                            cacheGlobal.addTo(limit, 1);
                            infos = ArrayUtils.addAll(infos, buildCandidates(candidateCache, limit.candidates));
                        }
                        for (SimplePredicate common : predicate.common) {
                            if (common.candidates != null && predicate.common.size() > 1 && !autoBuildSetting.isPlaceHatch(buildCandidates(candidateCache, common.candidates))) {
                                continue;
                            }
                            infos = ArrayUtils.addAll(infos, buildCandidates(candidateCache, common.candidates));
                        }
                    }

                    List<ItemStack> candidates = autoBuildSetting.apply(infos);

                    if (autoBuildSetting.isReplaceMode() && itemStack != null) {
                        ItemStack finalItemStack = itemStack;
                        if (candidates.stream().anyMatch(cand -> ItemStack.isSameItem(cand, finalItemStack)))
                            continue;
                    }

                    ItemStack found = null;
                    ItemStack aeItemToExtract = ItemStack.EMPTY;
                    net.minecraft.world.level.material.Fluid fluidToPlace = null;
                    boolean foundFromAE = false;
                    boolean fluidFromAE = false;
                    IItemHandler handler = null;
                    int foundSlot = -1;
                    for (ItemStack candidate : candidates) {
                        if (candidate.isEmpty()) continue;
                        net.minecraft.world.level.material.Fluid fluid = getFluid(candidate);
                        if (fluid != null) {
                            if (!TerminalAccess.canEditFluid(player, world, pos)) continue;
                            if (aeMode && aeInventory != null &&
                                    aeInventory.extract(AEFluidKey.of(fluid), FluidType.BUCKET_VOLUME, Actionable.SIMULATE, source) >= FluidType.BUCKET_VOLUME) {
                                fluidToPlace = fluid;
                                fluidFromAE = true;
                                break;
                            }
                            if (extractFluidFromPlayerRecursively(player, fluid)) {
                                fluidToPlace = fluid;
                                break;
                            }
                        } else {
                            if (aeMode && aeInventory != null &&
                                    aeInventory.extract(AEItemKey.of(candidate), 1, Actionable.SIMULATE, source) > 0) {
                                found = candidate.copy();
                                aeItemToExtract = candidate.copy();
                                foundFromAE = true;
                                break;
                            }
                            var result = foundItem(player, List.of(candidate), item -> true);
                            if (result.getA() != null) {
                                found = result.getA();
                                handler = result.getB();
                                foundSlot = result.getC();
                                break;
                            }
                        }
                    }

                    if (found == null && fluidToPlace == null) continue;

                    BlockInfo exactInfo = null;
                    if (found != null) {
                        for (BlockInfo info : infos) {
                            if (info.getItemStackForm().is(found.getItem())) {
                                exactInfo = info;
                                break;
                            }
                        }
                    }

                    // check can get old coilBlock
                    IItemHandler holderHandler = null;
                    int holderSlot = -1;
                    if (autoBuildSetting.isReplaceMode() && itemStack != null) {
                        if (!aeMode || !canInsertItemIntoAE(aeInventory, itemStack, source)) {
                            var holderResult = foundHolderSlot(player, itemStack);
                            holderHandler = holderResult.first();
                            holderSlot = holderResult.rightInt();

                            if (holderHandler != null && holderSlot < 0) {
                                continue;
                            }
                        }
                    }

                    if (autoBuildSetting.isReplaceMode() && itemStack != null) {
                        if (!world.removeBlock(pos, true)) continue;
                        if (!insertItemIntoAE(aeInventory, itemStack, source) && holderHandler != null) {
                            holderHandler.insertItem(holderSlot, itemStack, false);
                        }
                    }

                    if (fluidToPlace != null) {
                        BlockState state = fluidToPlace.defaultFluidState().createLegacyBlock();
                        if (!state.isAir() && world.setBlock(pos, state, 3)) {
                            placeBlockPos.add(pos);
                            blocks.put(pos, state);
                            if (fluidFromAE) {
                                aeInventory.extract(AEFluidKey.of(fluidToPlace), FluidType.BUCKET_VOLUME, Actionable.MODULATE, source);
                            }
                        }
                    } else if (found != null && found.getItem() instanceof BlockItem itemBlock) {
                        BlockPlaceContext context = new BlockPlaceContext(world, player, InteractionHand.MAIN_HAND,
                                found, BlockHitResult.miss(player.getEyePosition(0), Direction.UP, pos));
                        if (!pos.equals(context.getClickedPos())) continue;
                        InteractionResult interactionResult = itemBlock.place(context);
                        if (interactionResult.consumesAction()) {
                            placeBlockPos.add(pos);
                            if (foundFromAE) {
                                aeInventory.extract(AEItemKey.of(aeItemToExtract), 1, Actionable.MODULATE, source);
                            } else if (handler != null) handler.extractItem(foundSlot, 1, false);
                        }
                        if (world.getBlockEntity(pos) instanceof IMachineBlockEntity machineBlockEntity) {
                            blocks.put(pos, machineBlockEntity.getMetaMachine());
                        } else blocks.put(pos, world.getBlockState(pos));
                        if (exactInfo != null && isExactState(exactInfo) &&
                                world.getBlockState(pos).getBlock() == exactInfo.getBlockState().getBlock()) {
                            exactStates.put(pos, exactInfo.getBlockState());
                        }
                    }
                }
            }
        }
        Direction frontFacing = controller.self().getFrontFacing();
        blocks.object2ObjectEntrySet().fastForEach((entry -> {
            // adjust facing
            var pos = entry.getKey();
            var block = entry.getValue();
            if (!(block instanceof IMultiController) && TerminalAccess.canEdit(player, world, pos)) {
                if (block instanceof BlockState && placeBlockPos.contains(pos)) {
                    resetFacing(pos, (BlockState) block, frontFacing, (p, f) -> {
                        Object object = blocks.get(p.relative(f));
                        return object == null ||
                                (object instanceof BlockState && ((BlockState) object).getBlock() == Blocks.AIR);
                    }, state -> world.setBlock(pos, state, 3));
                } else if (block instanceof MetaMachine machine) {
                    resetFacing(pos, machine.getBlockState(), frontFacing, (p, f) -> {
                        Object object = blocks.get(p.relative(f));
                        if (object == null || (object instanceof BlockState blockState && blockState.isAir())) {
                            return machine.isFacingValid(f);
                        }
                        return false;
                    }, state -> world.setBlock(pos, state, 3));
                }
            }
        }));
        // 精确 state 的候选（楼梯/活板门/灯）要在 resetFacing 之后再落一次，否则朝向会被按控制器重算。
        exactStates.forEach((pos, state) -> {
            if (TerminalAccess.canEdit(player, world, pos)) {
                world.setBlock(pos, DirectionalBlockStates.toActualState(state, frontFacing), 3);
            }
        });
    }

    public void dismantleMultiblock(IMultiController controller, Player player,
                                    TerminalBuildBehavior.AutoBuildSetting autoBuildSetting) {
        var level = player.level();
        // 仅在服务端执行
        if (level.isClientSide()) return;

        BlockPos centerPos = controller.self().getPos();
        Direction facing = controller.self().getFrontFacing();
        Direction upwardsFacing = controller.self().getUpwardsFacing();

        boolean aeMode = autoBuildSetting.isAeMode();
        GlobalPos boundAE = autoBuildSetting.getBoundAE();
        IGrid grid = aeMode ? findBestGrid(level, player, boundAE) : null;
        var aeInventory = grid != null ? grid.getStorageService().getInventory() : null;
        IActionSource source = IActionSource.ofPlayer(player);

        // Dismantle matching also needs its own cursor, counts and match context.
        MultiblockState worldState = new MultiblockState(level, centerPos);
        DismantleLayout layout = null;
        if (controller.getPattern().checkPatternAt(worldState, true)) {
            var matchContext = worldState.getMatchContext();
            int[] repetitions = matchContext.get(MATCHED_REPETITIONS_CONTEXT);
            if (repetitions != null && repetitions.length == this.fingerLength &&
                    matchContext.containsKey(MATCHED_MIN_Z_CONTEXT)) {
                layout = new DismantleLayout(matchContext.getInt(MATCHED_MIN_Z_CONTEXT), repetitions,
                        worldState.isNeededFlip(), Integer.MAX_VALUE);
            }
        }
        if (layout == null) {
            layout = findBestPartialDismantleLayout(level, centerPos, facing, upwardsFacing,
                    controller.self().allowFlip());
        }

        int[] repeat = layout.repetitions();
        int minZ = layout.minZ();
        boolean isFlipped = layout.isFlipped();

        // 遍历模式中的每一个位置
        int[] order = this.groups.sliceOrder(repeat);
        for (int step = 0, z = minZ; step < order.length; step++, z++) {
            int c = order[step];
            for (int b = 0, y = -this.centerOffset[1]; b < this.thumbLength; b++, y++) {
                for (int a = 0, x = -this.centerOffset[0]; a < this.palmLength; a++, x++) {
                    // 获取当前位置的判定谓词
                    TraceabilityPredicate predicate = this.blockMatches[c][b][a];
                    // 跳过 "Any" 类型的匹配
                    if (predicate.isAny()) continue;

                    BlockPos pos = setActualRelativeOffset(x, y, z, facing, upwardsFacing, isFlipped)
                            .offset(centerPos.getX(), centerPos.getY(), centerPos.getZ());

                    // 避开控制器本身
                    if (pos.equals(centerPos) || !TerminalAccess.canEdit(player, level, pos)) continue;

                    BlockState blockState = level.getBlockState(pos);
                    if (blockState.isAir()) continue;

                    if (!isBlockValid(blockState, pos, predicate, worldState)) continue;

                    if (autoBuildSetting.shouldPreserveDuringDismantle(blockState.getBlock())) continue;

                    if (!blockState.isAir()) {
                        if (level instanceof ServerLevel serverLevel) {
                            if (blockState.getBlock() instanceof LiquidBlock) {
                                if (!TerminalAccess.canEditFluid(player, level, pos)) continue;
                                if (level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3) &&
                                        aeInventory != null && blockState.getFluidState().isSource()) {
                                    aeInventory.insert(AEFluidKey.of(sourceFluid(blockState.getFluidState().getType())),
                                            FluidType.BUCKET_VOLUME, Actionable.MODULATE, source);
                                }
                                continue;
                            }

                            // 1. 获取方块原本应掉落的物品列表
                            List<ItemStack> drops = Block.getDrops(blockState, serverLevel, pos, serverLevel.getBlockEntity(pos), player, player.getMainHandItem());
                            // 2. 直接移除方块
                            if (!level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3)) continue;
                            // 3. 将物品存入玩家物品栏（优先嵌套容器，其次原生背包，最后掉落）
                            for (ItemStack drop : drops) {
                                if (drop.isEmpty()) continue;
                                ItemStack remainder = drop;
                                if (aeInventory != null) {
                                    long inserted = aeInventory.insert(AEItemKey.of(remainder), remainder.getCount(), Actionable.MODULATE, source);
                                    if (inserted > 0) {
                                        remainder.shrink((int) inserted);
                                    }
                                }
                                if (remainder.isEmpty()) continue;
                                // 3.1 尝试放入嵌套容器（如背包袋）
                                remainder = insertIntoNestedItemHandler(player, remainder);
                                // 3.2 尝试放入玩家原生背包
                                if (!remainder.isEmpty()) {
                                    if (player.getInventory().add(remainder)) {
                                        remainder = ItemStack.EMPTY;
                                    }
                                }
                                // 3.3 掉落剩余物品
                                if (!remainder.isEmpty()) {
                                    player.drop(remainder, false);
                                }
                            }
                        }
                    }
                }
            }
        }

        // 如果是工作中的多方块，调用卸载
        if (controller instanceof WorkableMultiblockMachine machine) {
            machine.onPartUnload();
        }
    }

    private DismantleLayout findBestPartialDismantleLayout(Level level, BlockPos centerPos, Direction facing,
                                                           Direction upwardsFacing, boolean allowsFlip) {
        DismantleLayout normal = findPartialDismantleLayout(level, centerPos, facing, upwardsFacing, false);
        if (!allowsFlip) return normal;
        DismantleLayout flipped = findPartialDismantleLayout(level, centerPos, facing, upwardsFacing, true);
        return flipped.score() > normal.score() ? flipped : normal;
    }

    private DismantleLayout findPartialDismantleLayout(Level level, BlockPos centerPos, Direction facing,
                                                       Direction upwardsFacing, boolean isFlipped) {
        // 组重复的片必须在组边界上对齐，逐片估计会把整段 z 算错，所以分成两条路。
        return this.groups.isGrouped() ?
                findGroupedPartialLayout(level, centerPos, facing, upwardsFacing, isFlipped) :
                findPerAislePartialLayout(level, centerPos, facing, upwardsFacing, isFlipped);
    }

    /**
     * 有组时从控制器那片向两侧按"整份"数，只统计落在组边界上的份。
     *
     * <p>
     * z=0 是控制器那片：先往 +z 数整份，再往 -z 数整份，最后按前面的份数反推 minZ。
     * 控制器所在组和更靠后的组只数连续存在的份；更早的组至少凑够 min——中间有断档时若把前面的组数成 0，
     * 反推出来的 minZ 会整体前移，已摆好的方块就漏在拆除范围外。
     */
    private DismantleLayout findGroupedPartialLayout(Level level, BlockPos centerPos, Direction facing,
                                                     Direction upwardsFacing, boolean isFlipped) {
        int group = this.groups.groupOf(this.centerOffset[2]);
        int offsetInGroup = this.centerOffset[2] - this.groups.start(group);
        int size = this.groups.size(group);
        int first = this.groups.start(group);
        int[] repetitions = new int[this.groups.count()];
        MultiblockState probeState = new MultiblockState(level, centerPos);
        int score = 0;

        for (int offset = offsetInGroup; offset < size; offset++) {
            score += scoreSlice(level, centerPos, facing, upwardsFacing, isFlipped, probeState,
                    first + offset, offset - offsetInGroup);
        }
        for (int offset = offsetInGroup - 1; offset >= 0; offset--) {
            score += scoreSlice(level, centerPos, facing, upwardsFacing, isFlipped, probeState,
                    first + offset, offset - offsetInGroup);
        }
        int forward = 0;
        int forwardZ = size - offsetInGroup;
        while (1 + forward < this.groups.max(group)) {
            int unitScore = scoreUnit(level, centerPos, facing, upwardsFacing, isFlipped, probeState,
                    group, forwardZ);
            if (unitScore == 0) break;
            score += unitScore;
            forwardZ += size;
            forward++;
        }
        int backward = 0;
        int lowestZ = -offsetInGroup;
        while (1 + forward + backward < this.groups.max(group)) {
            int base = lowestZ - size;
            int unitScore = scoreUnit(level, centerPos, facing, upwardsFacing, isFlipped, probeState,
                    group, base);
            if (unitScore == 0) break;
            score += unitScore;
            lowestZ = base;
            backward++;
        }
        repetitions[group] = 1 + forward + backward;

        for (int g = group + 1; g < this.groups.count(); g++) {
            int count = 0;
            while (count < this.groups.max(g)) {
                int unitScore = scoreUnit(level, centerPos, facing, upwardsFacing, isFlipped, probeState, g,
                        forwardZ);
                if (unitScore == 0) break;
                score += unitScore;
                forwardZ += this.groups.size(g);
                count++;
            }
            repetitions[g] = count;
        }

        for (int g = group - 1; g >= 0; g--) {
            int gSize = this.groups.size(g);
            int count = 0;
            while (count < this.groups.max(g)) {
                int base = lowestZ - gSize;
                int unitScore = 0;
                for (int offset = 0; offset < gSize; offset++) {
                    unitScore += scoreSlice(level, centerPos, facing, upwardsFacing, isFlipped, probeState,
                            this.groups.start(g) + offset, base + offset);
                }
                if (unitScore == 0 && count >= this.groups.min(g)) break;
                score += unitScore;
                lowestZ = base;
                count++;
            }
            repetitions[g] = count;
        }

        int depth = offsetInGroup + backward * size;
        for (int g = 0; g < group; g++) {
            depth += this.groups.size(g) * repetitions[g];
        }
        return new DismantleLayout(-depth, this.groups.expand(repetitions), isFlipped, score);
    }

    private int scoreUnit(Level level, BlockPos centerPos, Direction facing, Direction upwardsFacing,
                          boolean isFlipped, MultiblockState probeState, int group, int z) {
        int unitScore = 0;
        for (int offset = 0; offset < this.groups.size(group); offset++) {
            unitScore += scoreSlice(level, centerPos, facing, upwardsFacing, isFlipped, probeState,
                    this.groups.start(group) + offset, z + offset);
        }
        return unitScore;
    }

    private DismantleLayout findPerAislePartialLayout(Level level, BlockPos centerPos, Direction facing,
                                                      Direction upwardsFacing, boolean isFlipped) {
        int controllerAisle = this.centerOffset[2];
        int[] repetitions = new int[this.fingerLength];
        MultiblockState probeState = new MultiblockState(level, centerPos);
        int score = 0;

        int z = 0;
        for (int aisle = controllerAisle; aisle < this.fingerLength; aisle++) {
            int count = findPartialRepetitions(level, centerPos, facing, upwardsFacing, isFlipped, probeState,
                    aisle, z, 1);
            repetitions[aisle] = count;
            for (int repeat = 0; repeat < count; repeat++) {
                score += scoreSlice(level, centerPos, facing, upwardsFacing, isFlipped, probeState, aisle,
                        z + repeat);
            }
            z += count;
        }

        z = -1;
        for (int aisle = controllerAisle - 1; aisle >= 0; aisle--) {
            int count = findPartialRepetitions(level, centerPos, facing, upwardsFacing, isFlipped, probeState,
                    aisle, z, -1);
            repetitions[aisle] = count;
            for (int repeat = 0; repeat < count; repeat++) {
                score += scoreSlice(level, centerPos, facing, upwardsFacing, isFlipped, probeState, aisle,
                        z - repeat);
            }
            z -= count;
        }
        return new DismantleLayout(z + 1, repetitions, isFlipped, score);
    }

    private int findPartialRepetitions(Level level, BlockPos centerPos, Direction facing, Direction upwardsFacing,
                                       boolean isFlipped, MultiblockState probeState, int aisle, int startZ,
                                       int step) {
        int min = this.aisleRepetitions[aisle][0];
        int max = this.aisleRepetitions[aisle][1];
        if (min == max) return min;

        int adjacentAisle = aisle + step;
        int count = 0;
        while (count < max) {
            int z = startZ + count * step;
            int currentScore = scoreSlice(level, centerPos, facing, upwardsFacing, isFlipped, probeState, aisle, z);
            int adjacentScore = adjacentAisle >= 0 && adjacentAisle < this.fingerLength ?
                    scoreSlice(level, centerPos, facing, upwardsFacing, isFlipped, probeState, adjacentAisle, z) : 0;
            if (adjacentScore > currentScore || currentScore == 0 && count >= min) break;
            count++;
        }
        return count;
    }

    private int scoreSlice(Level level, BlockPos centerPos, Direction facing, Direction upwardsFacing,
                           boolean isFlipped, MultiblockState probeState, int aisle, int z) {
        int score = 0;
        for (int b = 0, y = -this.centerOffset[1]; b < this.thumbLength; b++, y++) {
            for (int a = 0, x = -this.centerOffset[0]; a < this.palmLength; a++, x++) {
                TraceabilityPredicate predicate = this.blockMatches[aisle][b][a];
                if (predicate.isAny()) continue;
                BlockPos pos = setActualRelativeOffset(x, y, z, facing, upwardsFacing, isFlipped)
                        .offset(centerPos.getX(), centerPos.getY(), centerPos.getZ());
                if (!level.hasChunkAt(pos) || level.isOutsideBuildHeight(pos)) continue;
                BlockState blockState = level.getBlockState(pos);
                if (!blockState.isAir() && isBlockValid(blockState, pos, predicate, probeState)) score++;
            }
        }
        return score;
    }

    private record DismantleLayout(int minZ, int[] repetitions, boolean isFlipped, int score) {}

    private int[] getConfiguredRepetitions(int repeatCount) {
        int[] repetitions = new int[this.fingerLength];
        for (int aisle = 0; aisle < this.fingerLength; aisle++) {
            int min = this.aisleRepetitions[aisle][0];
            int max = this.aisleRepetitions[aisle][1];
            repetitions[aisle] = min == max ? min : Math.max(min, Math.min(max, repeatCount));
        }
        return repetitions;
    }

    private boolean isBlockValid(BlockState current, BlockPos pos, TraceabilityPredicate predicate, MultiblockState tempState) {
        // 合并 common 和 limited 谓词进行检查
        List<SimplePredicate> allPreds = new ArrayList<>();
        if (predicate.common != null) allPreds.addAll(predicate.common);
        if (predicate.limited != null) allPreds.addAll(predicate.limited);

        for (SimplePredicate p : allPreds) {
            BlockInfo[] infos = p.candidates == null ? null : p.candidates.get();
            if (infos != null && infos.length > 0) {
                for (BlockInfo info : infos) {
                    if (info.getBlockState().is(current.getBlock())) {
                        return true;
                    }
                }
            } else {
                clearWorldState(tempState);
                updateWorldState(tempState, pos, predicate);
                if (p.test(tempState)) return true;
            }
        }
        return false;
    }

    private boolean extractFluidFromPlayerRecursively(Player player, net.minecraft.world.level.material.Fluid fluid) {
        if (player.isCreative()) return true;
        LazyOptional<IItemHandler> cap = player.getCapability(ForgeCapabilities.ITEM_HANDLER);
        if (cap.isPresent() && extractFluidRecursive(cap.resolve().orElse(null), fluid)) return true;

        for (IItemHandler curioHandler : curioItemHandlers(player)) {
            if (extractFluidRecursive(curioHandler, fluid)) return true;
        }
        return false;
    }

    private boolean extractFluidRecursive(IItemHandler handler, net.minecraft.world.level.material.Fluid fluid) {
        if (handler == null) return false;

        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack stack = handler.getStackInSlot(i);
            if (stack.isEmpty()) continue;

            // 1. Check for Fluid Capability
            LazyOptional<IFluidHandlerItem> fluidCap = stack.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM);
            if (fluidCap.isPresent()) {
                IFluidHandlerItem fluidHandler = fluidCap.resolve().orElse(null);
                if (fluidHandler != null) {
                    FluidStack simulated = fluidHandler.drain(new FluidStack(fluid, FluidType.BUCKET_VOLUME), IFluidHandler.FluidAction.SIMULATE);
                    if (simulated.getAmount() == FluidType.BUCKET_VOLUME) {
                        fluidHandler.drain(new FluidStack(fluid, FluidType.BUCKET_VOLUME), IFluidHandler.FluidAction.EXECUTE);
                        if (handler instanceof IItemHandlerModifiable modifiable) {
                            modifiable.setStackInSlot(i, fluidHandler.getContainer());
                        }
                        return true;
                    }
                }
            }

            // 2. Recursive Check
            LazyOptional<IItemHandler> subItemCap = stack.getCapability(ForgeCapabilities.ITEM_HANDLER);
            if (subItemCap.isPresent()) {
                if (extractFluidRecursive(subItemCap.resolve().orElse(null), fluid)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private IGrid findBestGrid(Level level, Player player, @Nullable GlobalPos boundCoord) {
        if (boundCoord != null && boundCoord.dimension().equals(level.dimension()) &&
                TerminalAccess.canInteract(player, level, boundCoord.pos())) {
            IGridNode node = getGridNode(level.getBlockEntity(boundCoord.pos()));
            if (node != null && node.isActive()) return node.getGrid();
        }
        return null;
    }

    private boolean canInsertItemIntoAE(@Nullable MEStorage aeInventory, ItemStack stack, IActionSource source) {
        return aeInventory != null && aeInventory.insert(AEItemKey.of(stack), stack.getCount(), Actionable.SIMULATE, source) >= stack.getCount();
    }

    private boolean insertItemIntoAE(@Nullable MEStorage aeInventory, ItemStack stack, IActionSource source) {
        if (!canInsertItemIntoAE(aeInventory, stack, source)) {
            return false;
        }
        return aeInventory.insert(AEItemKey.of(stack), stack.getCount(), Actionable.MODULATE, source) >= stack.getCount();
    }

    public static IGridNode getGridNode(BlockEntity be) {
        if (be == null) return null;
        if (be instanceof AENetworkBlockEntity networkBlock) {
            return networkBlock.getMainNode().getNode();
        }
        try {
            Method m = be.getClass().getMethod("getGridNode", Direction.class);
            for (Direction direction : Direction.values()) {
                IGridNode node = (IGridNode) m.invoke(be, direction);
                if (node != null) return node;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private ItemStack insertIntoNestedItemHandler(Player player, ItemStack stack) {
        LazyOptional<IItemHandler> cap = player.getCapability(ForgeCapabilities.ITEM_HANDLER);
        if (cap.isPresent()) {
            stack = insertIntoNestedItemHandlerRecursion(cap.resolve().orElse(null), stack);
        }
        for (IItemHandler curioHandler : curioItemHandlers(player)) {
            if (stack.isEmpty()) break;
            stack = insertIntoNestedItemHandlerRecursion(curioHandler, stack);
        }
        return stack;
    }

    private ItemStack insertIntoNestedItemHandlerRecursion(IItemHandler handler, ItemStack stack) {
        if (handler == null) return stack;
        for (int i = 0; i < handler.getSlots(); i++) {
            if (stack.isEmpty()) return stack;
            ItemStack inSlot = handler.getStackInSlot(i);
            if (inSlot.isEmpty()) continue;

            // 检查槽位物品是否具有ItemHandler能力（即是否为容器）
            LazyOptional<IItemHandler> subCap = inSlot.getCapability(ForgeCapabilities.ITEM_HANDLER);
            if (subCap.isPresent()) {
                IItemHandler subHandler = subCap.resolve().orElse(null);
                if (subHandler != null) {
                    // 递归尝试放入更深层的容器
                    stack = insertIntoNestedItemHandlerRecursion(subHandler, stack);
                    if (stack.isEmpty()) return stack;

                    // 尝试放入当前容器
                    stack = ItemHandlerHelper.insertItemStacked(subHandler, stack, false);
                }
            }
        }
        return stack;
    }

    public static Triplet<ItemStack, IItemHandler, Integer> foundItem(Player player,
                                                                      List<ItemStack> candidates,
                                                                      Predicate<Item> test) {
        ItemStack found = null;
        IItemHandler handler = null;
        int foundSlot = -1;
        if (!player.isCreative()) {
            var foundHandler = getMatchStackWithHandler(candidates,
                    player.getCapability(ForgeCapabilities.ITEM_HANDLER), test);
            if (foundHandler == null) {
                for (IItemHandler curioHandler : curioItemHandlers(player)) {
                    foundHandler = getMatchStackWithHandler(candidates,
                            LazyOptional.of(() -> curioHandler), test);
                    if (foundHandler != null) break;
                }
            }
            if (foundHandler != null) {
                foundSlot = foundHandler.firstInt();
                handler = foundHandler.second();
                found = handler.getStackInSlot(foundSlot).copy();
            }
        } else {
            for (ItemStack candidate : candidates) {
                found = candidate.copy();
                if (!found.isEmpty() && test.test(found.getItem())) break;
                found = null;
            }
        }
        return new Triplet<>(found, handler, foundSlot);
    }

    private ObjectIntPair<IItemHandler> foundHolderSlot(Player player, ItemStack coilItemStack) {
        if (!player.isCreative()) {
            var r = findFirstSlot(player.getCapability(ForgeCapabilities.ITEM_HANDLER), coilItemStack);
            if (r != null) return r;
            for (IItemHandler curioHandler : curioItemHandlers(player)) {
                r = findFirstSlot(LazyOptional.of(() -> curioHandler), coilItemStack);
                if (r != null) return r;
            }
        }
        return ObjectIntPair.of(null, -1);
    }

    private static List<IItemHandler> curioItemHandlers(Player player) {
        List<IItemHandler> handlers = new ArrayList<>();
        if (player.level().isClientSide) return handlers;
        for (CuriosCompat.CurioSlot slot : CuriosCompat.getCurioSlots(player)) {
            slot.stack().getCapability(ForgeCapabilities.ITEM_HANDLER).ifPresent(handlers::add);
        }
        return handlers;
    }

    private ObjectIntPair<IItemHandler> findFirstSlot(LazyOptional<IItemHandler> cap, ItemStack stack) {
        var handler = cap.resolve().orElse(null);
        if (handler == null) return null;
        int foundSlot = -1;
        for (int i = 0; i < handler.getSlots(); i++) {
            var inSlot = handler.getStackInSlot(i);
            var stackCap = inSlot.getCapability(ForgeCapabilities.ITEM_HANDLER);
            if (stackCap.isPresent()) {
                var rt = findFirstSlot(stackCap, stack);
                if (rt != null) return rt;
            } else {
                if (inSlot.isEmpty() && !((handler instanceof PlayerInvWrapper) && i >= 36)) {
                    if (foundSlot < 0) foundSlot = i;
                } else if (ItemStack.isSameItemSameTags(stack, inSlot) && (inSlot.getCount() + 1) <= inSlot.getMaxStackSize()) foundSlot = i;
                if (foundSlot > 0) break;
            }
        }
        return ObjectIntPair.of(handler, foundSlot);
    }

    private void clearWorldState(MultiblockState worldState) {
        ((IMultiblockStateInvoker) worldState).cleanState();
    }

    private void updateWorldState(MultiblockState worldState, BlockPos posIn, TraceabilityPredicate predicate) {
        ((IMultiblockStateInvoker) worldState).updateState(posIn, predicate);
    }

    private static BlockInfo[] buildCandidates(Map<Supplier<BlockInfo[]>, BlockInfo[]> cache,
                                               Supplier<BlockInfo[]> supplier) {
        if (supplier == null) return null;
        return StableBlockCandidates.contains(supplier) ? cache.computeIfAbsent(supplier, Supplier::get) : supplier.get();
    }

    private BlockPos setActualRelativeOffset(int x, int y, int z, Direction facing, Direction upwardsFacing,
                                             boolean isFlipped) {
        int[] c0 = new int[] { x, y, z }, c1 = new int[3];
        if (facing == Direction.UP || facing == Direction.DOWN) {
            Direction of = facing == Direction.DOWN ? upwardsFacing : upwardsFacing.getOpposite();
            for (int i = 0; i < 3; i++) {
                switch (structureDir[i].getActualFacing(of)) {
                    case UP -> c1[1] = c0[i];
                    case DOWN -> c1[1] = -c0[i];
                    case WEST -> c1[0] = -c0[i];
                    case EAST -> c1[0] = c0[i];
                    case NORTH -> c1[2] = -c0[i];
                    case SOUTH -> c1[2] = c0[i];
                }
            }
            int xOffset = upwardsFacing.getStepX();
            int zOffset = upwardsFacing.getStepZ();
            int tmp;
            if (xOffset == 0) {
                tmp = c1[2];
                c1[2] = zOffset > 0 ? c1[1] : -c1[1];
                c1[1] = zOffset > 0 ? -tmp : tmp;
            } else {
                tmp = c1[0];
                c1[0] = xOffset > 0 ? c1[1] : -c1[1];
                c1[1] = xOffset > 0 ? -tmp : tmp;
            }
            if (isFlipped) {
                if (upwardsFacing == Direction.NORTH || upwardsFacing == Direction.SOUTH) {
                    c1[0] = -c1[0]; // flip X-axis
                } else {
                    c1[2] = -c1[2]; // flip Z-axis
                }
            }
        } else {
            for (int i = 0; i < 3; i++) {
                switch (structureDir[i].getActualFacing(facing)) {
                    case UP -> c1[1] = c0[i];
                    case DOWN -> c1[1] = -c0[i];
                    case WEST -> c1[0] = -c0[i];
                    case EAST -> c1[0] = c0[i];
                    case NORTH -> c1[2] = -c0[i];
                    case SOUTH -> c1[2] = c0[i];
                }
            }
            if (upwardsFacing == Direction.WEST || upwardsFacing == Direction.EAST) {
                int xOffset = upwardsFacing == Direction.EAST ? facing.getClockWise().getStepX() :
                        facing.getClockWise().getOpposite().getStepX();
                int zOffset = upwardsFacing == Direction.EAST ? facing.getClockWise().getStepZ() :
                        facing.getClockWise().getOpposite().getStepZ();
                int tmp;
                if (xOffset == 0) {
                    tmp = c1[2];
                    c1[2] = zOffset > 0 ? -c1[1] : c1[1];
                    c1[1] = zOffset > 0 ? tmp : -tmp;
                } else {
                    tmp = c1[0];
                    c1[0] = xOffset > 0 ? -c1[1] : c1[1];
                    c1[1] = xOffset > 0 ? tmp : -tmp;
                }
            } else if (upwardsFacing == Direction.SOUTH) {
                c1[1] = -c1[1];
                if (facing.getStepX() == 0) {
                    c1[0] = -c1[0];
                } else {
                    c1[2] = -c1[2];
                }
            }
            if (isFlipped) {
                if (upwardsFacing == Direction.NORTH || upwardsFacing == Direction.SOUTH) {
                    if (facing == Direction.NORTH || facing == Direction.SOUTH) {
                        c1[0] = -c1[0]; // flip X-axis
                    } else c1[2] = -c1[2]; // flip Z-axis
                } else c1[1] = -c1[1]; // flip Y-axis
            }
        }
        return new BlockPos(c1[0], c1[1], c1[2]);
    }

    @Nullable
    private static IntObjectPair<IItemHandler> getMatchStackWithHandler(List<ItemStack> candidates,
                                                                        LazyOptional<IItemHandler> cap,
                                                                        Predicate<Item> test) {
        IItemHandler handler = cap.resolve().orElse(null);
        if (handler == null) return null;
        for (int i = 0; i < handler.getSlots(); i++) {
            @NotNull
            ItemStack stack = handler.getStackInSlot(i);
            if (stack.isEmpty()) continue;

            @NotNull
            LazyOptional<IItemHandler> stackCap = stack.getCapability(ForgeCapabilities.ITEM_HANDLER);
            if (stackCap.isPresent()) {
                var rt = getMatchStackWithHandler(candidates, stackCap, test);
                if (rt != null) return rt;
            } else if (candidates.stream().anyMatch(candidate -> ItemStack.isSameItemSameTags(candidate, stack)) &&
                    !stack.isEmpty() && test.test(stack.getItem())) {
                        return IntObjectPair.of(i, handler);
                    }
        }
        return null;
    }

    /** 控制器那片在铺片序列里的深度；找不到（控制器所在组次数为 0）返回 -1。 */
    private int controllerDepth(int[] order) {
        for (int step = 0; step < order.length; step++) {
            if (order[step] == this.centerOffset[2]) {
                return step;
            }
        }
        return -1;
    }

    /** 候选是否明确指定了非默认状态；只有这种候选才需要覆盖放置结果。 */
    private static boolean isExactState(BlockInfo info) {
        return !info.hasBlockEntity() &&
                info.getBlockState() != info.getBlockState().getBlock().defaultBlockState();
    }

    private void resetFacing(BlockPos pos, BlockState blockState, Direction facing,
                             BiPredicate<BlockPos, Direction> checker, Consumer<BlockState> consumer) {
        if (blockState.hasProperty(BlockStateProperties.FACING)) {
            tryFacings(blockState, pos, checker, consumer, BlockStateProperties.FACING,
                    facing == null ? FACINGS : ArrayUtils.addAll(new Direction[] { facing }, FACINGS));
        } else if (blockState.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            tryFacings(blockState, pos, checker, consumer, BlockStateProperties.HORIZONTAL_FACING,
                    facing == null || facing.getAxis() == Direction.Axis.Y ? FACINGS_H :
                            ArrayUtils.addAll(new Direction[] { facing }, FACINGS_H));
        }
    }

    private void tryFacings(BlockState blockState, BlockPos pos, BiPredicate<BlockPos, Direction> checker,
                            Consumer<BlockState> consumer, Property<Direction> property, Direction[] facings) {
        Direction found = null;
        for (Direction facing : facings) {
            if (checker.test(pos, facing)) {
                found = facing;
                break;
            }
        }
        if (found == null) found = Direction.NORTH;
        consumer.accept(blockState.setValue(property, found));
    }
}
