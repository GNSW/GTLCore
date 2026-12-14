package org.gtlcore.gtlcore.integration.ae2.pattern;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.api.machine.trait.IRecipeCapabilityMachine;
import org.gtlcore.gtlcore.api.machine.trait.MEPatternRecipeHandlePart;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEIOPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEMolecularAssemblerIOPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferPartMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferProxyPartMachine;

import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.feature.IRecipeLogicMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiPart;
import com.gregtechceu.gtceu.api.machine.trait.MachineTrait;
import com.gregtechceu.gtceu.api.pattern.MultiblockState;
import com.gregtechceu.gtceu.api.pattern.MultiblockWorldSavedData;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.crafting.IMolecularAssemblerSupportedPattern;
import appeng.crafting.pattern.AEProcessingPattern;
import appeng.helpers.patternprovider.PatternContainer;
import appeng.menu.me.common.MEStorageMenu;
import com.glodblock.github.extendedae.common.tileentities.matrix.TileAssemblerMatrixPattern;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.*;

public final class PatternQuickUploadService {

    private static final String LOG_PREFIX = "[PatternQuickUpload]";
    private static final String MULTI_RECIPE_TYPE_METHOD = "getMultiRecipeType";
    private static final String COMPOSITE_RECIPE_TYPES_METHOD = "getTypeList";

    private PatternQuickUploadService() {}

    public static SearchResult findTargets(ServerPlayer player, @Nullable IGridNode node, ItemStack patternStack) {
        GTLCore.LOGGER.debug("{} findTargets stack={}", LOG_PREFIX, patternStack.getHoverName().getString());
        if (patternStack.isEmpty()) {
            GTLCore.LOGGER.debug("{} rejected: empty pattern stack", LOG_PREFIX);
            return SearchResult.fail(Component.translatable("message.gtlcore.pattern_quick_upload_invalid_pattern"));
        }
        IPatternDetails patternDetails = PatternDetailsHelper.decodePattern(patternStack, player.level());
        if (!isQuickUploadPattern(patternDetails)) {
            GTLCore.LOGGER.debug("{} rejected: unsupported pattern", LOG_PREFIX);
            return SearchResult.fail(Component.translatable("message.gtlcore.pattern_quick_upload_processing_only"));
        }
        if (node == null || node.getGrid() == null) {
            GTLCore.LOGGER.debug("{} rejected: missing ME network node", LOG_PREFIX);
            return SearchResult.fail(Component.translatable("message.gtlcore.pattern_quick_upload_no_network"));
        }

        Set<ResourceLocation> recipeTypeIds = PatternQuickUploadRecipeTypeResolver.resolve(player, patternStack, patternDetails, null);
        GTLCore.LOGGER.debug("{} pattern recipe types={}", LOG_PREFIX, recipeTypeIds);
        IGrid grid = node.getGrid();
        var assemblies = new AssemblySearch(grid, patternStack, patternDetails, recipeTypeIds);
        if (!recipeTypeIds.isEmpty()) {
            assemblies.collect(player.serverLevel());
            if (!assemblies.targets.isEmpty()) return SearchResult.success(selectTargets(assemblies.targets));
        }
        var providers = PatternProviderTargets.find(grid, patternStack, patternDetails, recipeTypeIds);
        if (assemblies.unavailable != null) {
            if (providers.candidates().isEmpty()) return SearchResult.fail(assemblies.unavailable);
            var choices = providers.candidates().stream().map(target -> target.withWarning(assemblies.unavailable)).toList();
            return SearchResult.success(new PatternQuickUploadMatch<>(PatternQuickUploadMatch.Status.MANUAL, choices));
        }
        if (providers.status() != PatternQuickUploadMatch.Status.NONE) return SearchResult.success(providers);
        return SearchResult.fail(Component.translatable(recipeTypeIds.isEmpty() ?
                "message.gtlcore.pattern_quick_upload_no_recipe_type" : "message.gtlcore.pattern_quick_upload_no_target"));
    }

    public static boolean insertIntoTarget(ServerPlayer player, ItemStack patternStack, BlockPos targetPos) {
        return insertIntoTargetSlot(player, patternStack, player.level().dimension(), targetPos) >= 0;
    }

    public static boolean insertIntoTarget(ServerPlayer player, ItemStack patternStack, Target target) {
        return insertIntoTargetSlotResult(player, patternStack, target).status() == UploadStatus.INSERTED;
    }

    public static int insertIntoTargetSlot(ServerPlayer player, ItemStack patternStack, Target target) {
        UploadResult result = insertIntoTargetSlotResult(player, patternStack, target);
        return result.status() == UploadStatus.INSERTED ? result.slot() : -1;
    }

    public static UploadResult insertIntoTargetSlotResult(ServerPlayer player, ItemStack patternStack, Target target) {
        if (target.provider() != null) {
            var provider = target.provider().resolve(player, target);
            if (provider == null || !provider.isVisibleInTerminal()) return new UploadResult(UploadStatus.FAILED, target, -1);
            if (containsPattern(provider, patternStack)) return new UploadResult(UploadStatus.DUPLICATE, target, -1);
            int slot = insertPattern(provider, patternStack.copy());
            return new UploadResult(slot >= 0 ? UploadStatus.INSERTED : UploadStatus.FAILED, target, slot);
        }
        for (BlockPos bufferPos : target.bufferPositions()) {
            PatternContainer container = resolveVisiblePatternContainer(player, target.levelKey(), bufferPos);
            if (container != null && containsPattern(container, patternStack)) {
                GTLCore.LOGGER.debug("{} upload skipped: duplicate pattern in target={} {}",
                        LOG_PREFIX,
                        target.levelKey().location(),
                        bufferPos);
                return new UploadResult(UploadStatus.DUPLICATE, target.withSingleBufferPos(bufferPos), -1);
            }
        }
        for (BlockPos bufferPos : target.bufferPositions()) {
            int slot = insertIntoTargetSlot(player, patternStack, target.levelKey(), bufferPos);
            if (slot >= 0) {
                return new UploadResult(UploadStatus.INSERTED, target.withSingleBufferPos(bufferPos), slot);
            }
        }
        return new UploadResult(UploadStatus.FAILED, target, -1);
    }

    @Nullable
    private static PatternContainer resolveVisiblePatternContainer(ServerPlayer player,
                                                                   ResourceKey<Level> targetLevelKey,
                                                                   BlockPos targetPos) {
        PatternContainer container = resolvePatternContainer(player.server.getLevel(targetLevelKey), targetPos);
        if (container == null || !container.isVisibleInTerminal() || !active(container)) return null;
        if (player.containerMenu instanceof MEStorageMenu menu) {
            var node = menu.getNetworkNode();
            if (node == null || container.getGrid() != node.getGrid()) return null;
        }
        return container;
    }

    public static boolean removeFromTarget(ServerPlayer player, ItemStack patternStack, Target target) {
        if (target.provider() != null) {
            var provider = target.provider().resolve(player, target);
            return provider != null && removePattern(provider, patternStack);
        }
        for (BlockPos bufferPos : target.bufferPositions()) {
            if (removeFromTarget(player, patternStack, target.levelKey(), bufferPos)) {
                return true;
            }
        }
        return false;
    }

    public static boolean removeFromTarget(ServerPlayer player, ItemStack patternStack, Target target, int slot) {
        if (target.provider() != null) {
            var provider = target.provider().resolve(player, target);
            return provider != null && removePattern(provider, patternStack, slot);
        }
        for (BlockPos bufferPos : target.bufferPositions()) {
            if (removeFromTarget(player, patternStack, target.levelKey(), bufferPos, slot)) {
                return true;
            }
        }
        return false;
    }

    private static int insertIntoTargetSlot(ServerPlayer player, ItemStack patternStack,
                                            ResourceKey<Level> targetLevelKey, BlockPos targetPos) {
        if (patternStack.isEmpty()) {
            return -1;
        }
        PatternContainer container = resolveVisiblePatternContainer(player, targetLevelKey, targetPos);
        if (container == null) {
            GTLCore.LOGGER.debug("{} insert rejected: no pattern container at {} {}",
                    LOG_PREFIX,
                    targetLevelKey.location(),
                    targetPos);
            return -1;
        }
        int slot = insertPattern(container, patternStack.copy());
        GTLCore.LOGGER.debug("{} insert slot={} target={} {}",
                LOG_PREFIX,
                slot,
                targetLevelKey.location(),
                targetPos);
        return slot;
    }

    private static boolean removeFromTarget(ServerPlayer player, ItemStack patternStack,
                                            ResourceKey<Level> targetLevelKey, BlockPos targetPos) {
        if (patternStack.isEmpty()) {
            return false;
        }
        PatternContainer container = resolvePatternContainer(player.server.getLevel(targetLevelKey), targetPos);
        if (container == null) {
            GTLCore.LOGGER.debug("{} undo rejected: no pattern container at {} {}",
                    LOG_PREFIX,
                    targetLevelKey.location(),
                    targetPos);
            return false;
        }
        boolean removed = removePattern(container, patternStack.copy());
        GTLCore.LOGGER.debug("{} undo result={} target={} {}",
                LOG_PREFIX,
                removed,
                targetLevelKey.location(),
                targetPos);
        return removed;
    }

    private static boolean removeFromTarget(ServerPlayer player, ItemStack patternStack,
                                            ResourceKey<Level> targetLevelKey, BlockPos targetPos, int slot) {
        if (patternStack.isEmpty() || slot < 0) {
            return false;
        }
        PatternContainer container = resolvePatternContainer(player.server.getLevel(targetLevelKey), targetPos);
        if (container == null) {
            GTLCore.LOGGER.debug("{} undo rejected: no pattern container at {} {}",
                    LOG_PREFIX,
                    targetLevelKey.location(),
                    targetPos);
            return false;
        }
        boolean removed = removePattern(container, patternStack.copy(), slot);
        GTLCore.LOGGER.debug("{} undo result={} target={} {} slot={}",
                LOG_PREFIX,
                removed,
                targetLevelKey.location(),
                targetPos,
                slot);
        return removed;
    }

    private static PatternQuickUploadMatch<Target> selectTargets(List<Target> targets) {
        return PatternQuickUploadMatch.select(collapseEquivalentAssemblyTargetsByGroup(targets));
    }

    private static List<Target> collapseEquivalentAssemblyTargetsByGroup(List<Target> targets) {
        if (targets.size() <= 1) {
            return targets;
        }

        Map<TargetGroupKey, List<Target>> targetsByGroup = new LinkedHashMap<>();
        List<List<Target>> orderedGroups = new ArrayList<>();
        for (Target target : targets) {
            TargetGroupKey groupKey = groupKey(target);
            if (groupKey == null) {
                orderedGroups.add(new ArrayList<>(List.of(target)));
                continue;
            }
            List<Target> groupTargets = targetsByGroup.get(groupKey);
            if (groupTargets == null) {
                groupTargets = new ArrayList<>();
                targetsByGroup.put(groupKey, groupTargets);
                orderedGroups.add(groupTargets);
            }
            groupTargets.add(target);
        }

        List<Target> collapsedTargets = new ArrayList<>(orderedGroups.size());
        for (List<Target> groupTargets : orderedGroups) {
            Target collapsedTarget = groupTargets.size() == 1 ? groupTargets.get(0) : mergeTargets(groupTargets);
            if (groupTargets.size() > 1) {
                GTLCore.LOGGER.debug("{} collapsed {} equivalent targets into {} buffer positions for recipeType={} name={}",
                        LOG_PREFIX,
                        groupTargets.size(),
                        collapsedTarget.bufferPositions().size(),
                        collapsedTarget.recipeTypeId(),
                        collapsedTarget.targetName().getString());
            }
            collapsedTargets.add(collapsedTarget);
        }
        return collapsedTargets;
    }

    @Nullable
    private static TargetGroupKey groupKey(Target target) {
        if (target.targetMachineId() == null) {
            return null;
        }
        return new TargetGroupKey(
                target.levelKey(),
                target.recipeTypeId(),
                target.targetName().getString(),
                target.targetMachineId());
    }

    private static Target mergeTargets(List<Target> targets) {
        Target firstTarget = targets.get(0);
        LinkedHashSet<BlockPos> bufferPositions = new LinkedHashSet<>();
        for (Target target : targets) {
            bufferPositions.addAll(target.bufferPositions());
        }
        return new Target(
                firstTarget.levelKey(),
                firstTarget.bufferPos(),
                firstTarget.targetName(),
                firstTarget.recipeTypeId(),
                firstTarget.recipeTypeName(),
                firstTarget.targetIcon(),
                firstTarget.targetMachineId(),
                List.copyOf(bufferPositions), null);
    }

    // A proxy's self() can point to the buffer. Controller ownership belongs to the physical part.
    static List<IMultiController> formedControllers(IMultiPart part) {
        var controllers = part.getControllers().stream().filter(IMultiController::isFormed).toList();
        if (!controllers.isEmpty()) return controllers;
        MetaMachine machine = part instanceof MetaMachine physical ? physical : part.self();
        if (!(machine.getLevel() instanceof ServerLevel level)) return List.of();
        // The local MultiblockWorldSavedData mixin disables getControllerInChunk. Use its live chunk index.
        var data = MultiblockWorldSavedData.getOrCreate(level);
        List<IMultiController> owners = new ArrayList<>();
        for (var state : data.chunkPosMapping.getOrDefault(new ChunkPos(machine.getPos()), Collections.emptySet())) {
            if (!level.hasChunkAt(state.controllerPos)) continue;
            var owner = state.getController();
            if (owner != null && owner.isFormed() && owner.getParts().contains(part)) owners.add(owner);
        }
        return owners;
    }

    private static boolean active(PatternContainer container) {
        if (container instanceof MEIOPartMachine machine) return machine.getMainNode().isActive();
        return container instanceof TileAssemblerMatrixPattern matrix && matrix.getMainNode().isActive();
    }

    private static final class AssemblySearch {

        private final IGrid grid;
        private final ItemStack stack;
        private final Set<ResourceLocation> types;
        private final boolean processing;
        private final Map<MEIOPartMachine, Set<IMultiController>> owners = new LinkedHashMap<>();
        private final List<Target> targets = new ArrayList<>();
        @Nullable
        private Component unavailable;

        private AssemblySearch(IGrid grid, ItemStack stack, IPatternDetails pattern, Set<ResourceLocation> types) {
            this.grid = grid;
            this.stack = stack;
            this.types = types;
            this.processing = pattern instanceof AEProcessingPattern;
        }

        private void collect(ServerLevel level) {
            for (Class<?> type : grid.getMachineClasses()) {
                if (MEIOPartMachine.class.isAssignableFrom(type) && PatternContainer.class.isAssignableFrom(type)) {
                    for (var machine : grid.getMachines(type.asSubclass(MEIOPartMachine.class))) {
                        register(machine, null);
                    }
                } else if (!processing && TileAssemblerMatrixPattern.class.isAssignableFrom(type)) {
                    for (var matrix : grid.getMachines(type.asSubclass(TileAssemblerMatrixPattern.class))) {
                        if (matrix.getLevel() != null && matrix.getGrid() == grid) {
                            consider(matrix, matrix.getLevel(), matrix.getBlockPos(), types.iterator().next(), null, matrix.isFormed());
                        }
                    }
                }
            }
            // Keep the reverse lookup for controllers whose pattern handlers are already cached.
            for (MultiblockState state : List.copyOf(MultiblockWorldSavedData.getOrCreate(level).mapping.values())) {
                if (!level.hasChunkAt(state.controllerPos)) continue;
                IMultiController controller = state.getController();
                if (controller == null || !controller.isFormed()) continue;
                for (IMultiPart part : controller.getParts()) {
                    if (part instanceof MetaMachine machine) register(machine, controller);
                }
                if (processing && controller instanceof IRecipeCapabilityMachine recipeMachine) {
                    for (MEPatternRecipeHandlePart patternPart : recipeMachine.getMEPatternRecipeHandleParts()) {
                        for (var handler : patternPart.getMERecipeHandlers()) {
                            if (handler instanceof MachineTrait trait) {
                                register(trait.getMachine(), controller);
                                break;
                            }
                        }
                    }
                }
            }
            owners.forEach(this::match);
        }

        private void register(MetaMachine machine, @Nullable IMultiController controller) {
            if (processing && machine instanceof MEPatternBufferProxyPartMachine proxy) {
                var level = proxy.getLevel();
                var pos = proxy.getBufferPos();
                if (level == null || pos == null || !level.hasChunkAt(pos)) return;
                machine = MetaMachine.getMachine(level, pos);
            }
            if (processing ? !(machine instanceof MEPatternBufferPartMachine) : !(machine instanceof MEMolecularAssemblerIOPartMachine)) return;
            var part = (MEIOPartMachine) machine;
            if (part.getLevel() == null || part.getMainNode().getGrid() != grid) {
                GTLCore.LOGGER.debug("{} skipped assembly {}: not on current ME network", LOG_PREFIX, part.getPos());
                return;
            }
            var controllers = owners.computeIfAbsent(part, ignored -> new LinkedHashSet<>());
            if (controller != null) controllers.add(controller);
        }

        private void match(MEIOPartMachine machine, Set<IMultiController> controllers) {
            var level = machine.getLevel();
            controllers.addAll(formedControllers(machine));
            if (machine instanceof MEPatternBufferPartMachine buffer) {
                for (BlockPos pos : buffer.getBoundProxyPositions()) {
                    if (level.hasChunkAt(pos) && MetaMachine.getMachine(level, pos) instanceof MEPatternBufferProxyPartMachine proxy &&
                            buffer.getPos().equals(proxy.getBufferPos())) {
                        controllers.addAll(formedControllers(proxy));
                    }
                }
                for (var controller : controllers) {
                    for (var recipe : getSupportedRecipeTypes(List.of(controller))) {
                        if (recipe.registryName != null && recipeTypeMatches(recipe, types)) {
                            consider(buffer, level, buffer.getPos(), recipe.registryName, controller, true);
                            return;
                        }
                    }
                }
                GTLCore.LOGGER.debug("{} skipped buffer {} {}: {} formed controllers, no match for {}",
                        LOG_PREFIX, level.dimension().location(), buffer.getPos(), controllers.size(), types);
            } else if (machine instanceof MEMolecularAssemblerIOPartMachine assembler) {
                var controller = controllers.isEmpty() ? null : controllers.iterator().next();
                consider(assembler, level, assembler.getPos(), types.iterator().next(), controller, controller != null);
            }
        }

        // A matching but unavailable assembly still takes precedence over automatic provider upload.
        private void consider(PatternContainer container, Level level, BlockPos pos, ResourceLocation type,
                              @Nullable IMultiController controller, boolean formed) {
            String reason = null;
            if (!formed) reason = "unformed";
            else if (!active(container)) reason = "inactive";
            else if (!container.isVisibleInTerminal()) reason = "hidden";
            else if (!canAcceptPattern(container, stack)) reason = "full";
            if (reason != null) {
                GTLCore.LOGGER.debug("{} matching assembly {} {} recipe={} unavailable: {}",
                        LOG_PREFIX, level.dimension().location(), pos, type, reason);
                if (unavailable == null) unavailable = Component.translatable("message.gtlcore.pattern_quick_upload_assembly_" + reason);
                return;
            }
            var group = container.getTerminalGroup();
            var icon = group.icon();
            var machineId = controller != null ? controller.self().getDefinition().getId() : icon == null ? null : icon.getId();
            targets.add(new Target(level.dimension(), pos, group.name(), type, PatternQuickUploadMetadata.recipeTypeName(type), icon, machineId));
            GTLCore.LOGGER.debug("{} matched assembly {} {} recipe={} machine={}",
                    LOG_PREFIX, level.dimension().location(), pos, type, machineId);
        }
    }

    /**
     * Large variants such as {@code gtceu:large_chemical_reactor} copy every recipe of their small map, so a pattern
     * resolved against the small type also belongs on machines of the large type.
     */
    static boolean recipeTypeMatches(GTRecipeType machineRecipeType, Set<ResourceLocation> recipeTypeIds) {
        if (recipeTypeIds.contains(machineRecipeType.registryName)) {
            return true;
        }
        GTRecipeType smallRecipeMap = machineRecipeType.getSmallRecipeMap();
        return smallRecipeMap != null && smallRecipeMap.registryName != null &&
                recipeTypeIds.contains(smallRecipeMap.registryName);
    }

    static Set<GTRecipeType> getSupportedRecipeTypes(Iterable<IMultiController> controllers) {
        Set<GTRecipeType> recipeTypes = new LinkedHashSet<>();
        for (IMultiController controller : controllers) {
            if (controller == null || !controller.isFormed()) {
                continue;
            }
            if (addRuntimeRecipeTypes(recipeTypes, controller)) {
                continue;
            }
            addRecipeTypes(recipeTypes, controller.self().getDefinition().getRecipeTypes());
        }
        return recipeTypes;
    }

    private static boolean addRuntimeRecipeTypes(Set<GTRecipeType> recipeTypes, IMultiController controller) {
        if (!(controller.self() instanceof IRecipeLogicMachine recipeLogicMachine)) {
            return false;
        }
        GTRecipeType multiRecipeType = getReflectedRecipeType(recipeLogicMachine, MULTI_RECIPE_TYPE_METHOD);
        if (multiRecipeType != null) {
            addExpandedRecipeType(recipeTypes, multiRecipeType);
            return true;
        }
        GTRecipeType currentRecipeType = recipeLogicMachine.getRecipeType();
        if (currentRecipeType != null) {
            addExpandedRecipeType(recipeTypes, currentRecipeType);
            return true;
        }
        return false;
    }

    static void addExpandedRecipeType(Set<GTRecipeType> target, GTRecipeType recipeType) {
        ArrayDeque<GTRecipeType> pendingRecipeTypes = new ArrayDeque<>();
        Set<GTRecipeType> visitedRecipeTypes = Collections.newSetFromMap(new IdentityHashMap<>());
        pendingRecipeTypes.add(recipeType);

        while (!pendingRecipeTypes.isEmpty()) {
            GTRecipeType currentRecipeType = pendingRecipeTypes.removeFirst();
            if (!visitedRecipeTypes.add(currentRecipeType)) {
                continue;
            }

            GTRecipeType[] childRecipeTypes = getReflectedRecipeTypes(currentRecipeType, COMPOSITE_RECIPE_TYPES_METHOD);
            boolean expanded = false;
            if (childRecipeTypes != null) {
                for (GTRecipeType childRecipeType : childRecipeTypes) {
                    if (childRecipeType != null && childRecipeType != currentRecipeType) {
                        pendingRecipeTypes.addLast(childRecipeType);
                        expanded = true;
                    }
                }
            }

            if (!expanded) {
                target.add(currentRecipeType);
            }
        }
    }

    private static void addRecipeTypes(Set<GTRecipeType> target, @Nullable GTRecipeType[] recipeTypes) {
        if (recipeTypes != null) {
            Arrays.stream(recipeTypes)
                    .filter(Objects::nonNull)
                    .forEach(recipeType -> addExpandedRecipeType(target, recipeType));
        }
    }

    private static @Nullable GTRecipeType getReflectedRecipeType(Object owner, String methodName) {
        try {
            Method method = owner.getClass().getMethod(methodName);
            Object value = method.invoke(owner);
            return value instanceof GTRecipeType recipeType ? recipeType : null;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    private static @Nullable GTRecipeType[] getReflectedRecipeTypes(Object owner, String methodName) {
        try {
            Method method = owner.getClass().getMethod(methodName);
            Object value = method.invoke(owner);
            return value instanceof GTRecipeType[] recipeTypes ? recipeTypes : null;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    /**
     * Targets are either GT machines or plain AE block entities such as the assembler matrix pattern block.
     */
    @Nullable
    private static PatternContainer resolvePatternContainer(@Nullable ServerLevel level, BlockPos pos) {
        if (level == null || !level.hasChunkAt(pos)) {
            return null;
        }
        if (MetaMachine.getMachine(level, pos) instanceof PatternContainer container) {
            return container;
        }
        return level.getBlockEntity(pos) instanceof PatternContainer container ? container : null;
    }

    private static boolean canInsert(PatternContainer container, ItemStack patternStack) {
        InternalInventory inventory = container.getTerminalPatternInventory();
        for (int slot = 0; slot < inventory.size(); slot++) {
            if (inventory.isItemValid(slot, patternStack) && inventory.insertItem(slot, patternStack.copy(), true).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    static boolean canAcceptPattern(PatternContainer container, ItemStack patternStack) {
        return containsPattern(container, patternStack) || canInsert(container, patternStack);
    }

    private static boolean containsPattern(PatternContainer container, ItemStack patternStack) {
        if (patternStack.isEmpty()) {
            return false;
        }
        InternalInventory inventory = container.getTerminalPatternInventory();
        for (int slot = 0; slot < inventory.size(); slot++) {
            if (isSamePattern(inventory.getStackInSlot(slot), patternStack)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSamePattern(ItemStack first, ItemStack second) {
        if (!ItemStack.isSameItem(first, second)) {
            return false;
        }
        ItemStack firstDefinition = first.copy();
        ItemStack secondDefinition = second.copy();
        PatternQuickUploadMetadata.removeRecipeTypes(firstDefinition);
        PatternQuickUploadMetadata.removeRecipeTypes(secondDefinition);
        PatternEncoderMetadata.removeEncoder(firstDefinition);
        PatternEncoderMetadata.removeEncoder(secondDefinition);
        return ItemStack.isSameItemSameTags(firstDefinition, secondDefinition);
    }

    private static int insertPattern(PatternContainer container, ItemStack patternStack) {
        InternalInventory inventory = container.getTerminalPatternInventory();
        for (int slot = 0; slot < inventory.size(); slot++) {
            if (!inventory.isItemValid(slot, patternStack)) {
                continue;
            }
            ItemStack remainder = inventory.insertItem(slot, patternStack.copy(), true);
            if (!remainder.isEmpty()) {
                continue;
            }
            inventory.insertItem(slot, patternStack.copy(), false);
            return slot;
        }
        return -1;
    }

    private static boolean removePattern(PatternContainer container, ItemStack patternStack) {
        InternalInventory inventory = container.getTerminalPatternInventory();
        for (int slot = 0; slot < inventory.size(); slot++) {
            if (removePattern(container, patternStack, slot)) return true;
        }
        return false;
    }

    private static boolean removePattern(PatternContainer container, ItemStack patternStack, int slot) {
        InternalInventory inventory = container.getTerminalPatternInventory();
        if (slot < 0 || slot >= inventory.size()) {
            return false;
        }
        ItemStack storedStack = inventory.getStackInSlot(slot);
        if (!ItemStack.isSameItemSameTags(storedStack, patternStack) ||
                storedStack.getCount() < patternStack.getCount()) {
            return false;
        }
        ItemStack extracted = inventory.extractItem(slot, patternStack.getCount(), true);
        if (!ItemStack.matches(extracted, patternStack)) {
            return false;
        }
        inventory.extractItem(slot, patternStack.getCount(), false);
        return true;
    }

    private static boolean isQuickUploadPattern(@Nullable IPatternDetails patternDetails) {
        return patternDetails instanceof AEProcessingPattern ||
                patternDetails instanceof IMolecularAssemblerSupportedPattern;
    }

    public record SearchResult(@Nullable Component failureMessage, PatternQuickUploadMatch<Target> match) {

        static SearchResult fail(Component message) {
            return new SearchResult(message, PatternQuickUploadMatch.select(List.of()));
        }

        static SearchResult success(PatternQuickUploadMatch<Target> match) {
            return new SearchResult(null, match);
        }
    }

    public enum UploadStatus {
        INSERTED,
        DUPLICATE,
        FAILED
    }

    public record UploadResult(UploadStatus status, Target target, int slot) {}

    public record Target(ResourceKey<Level> levelKey, BlockPos bufferPos, Component targetName, ResourceLocation recipeTypeId,
                         Component recipeTypeName, @Nullable AEItemKey targetIcon,
                         @Nullable ResourceLocation targetMachineId, List<BlockPos> bufferPositions,
                         @Nullable PatternProviderTargets.Address provider) {

        public Target {
            Objects.requireNonNull(levelKey, "levelKey");
            Objects.requireNonNull(bufferPos, "bufferPos");
            Objects.requireNonNull(targetName, "targetName");
            Objects.requireNonNull(recipeTypeId, "recipeTypeId");
            Objects.requireNonNull(recipeTypeName, "recipeTypeName");
            List<BlockPos> safeBufferPositions = bufferPositions == null || bufferPositions.isEmpty() ?
                    List.of(bufferPos) :
                    bufferPositions;
            bufferPositions = List.copyOf(safeBufferPositions);
        }

        public Target(ResourceKey<Level> levelKey, BlockPos bufferPos, Component targetName,
                      ResourceLocation recipeTypeId, Component recipeTypeName) {
            this(levelKey, bufferPos, targetName, recipeTypeId, recipeTypeName, null, null, List.of(bufferPos), null);
        }

        public Target(ResourceKey<Level> levelKey, BlockPos bufferPos, Component targetName,
                      ResourceLocation recipeTypeId, Component recipeTypeName, AEItemKey targetIcon) {
            this(levelKey, bufferPos, targetName, recipeTypeId, recipeTypeName, targetIcon,
                    targetIcon == null ? null : targetIcon.getId(), List.of(bufferPos), null);
        }

        public Target(ResourceKey<Level> levelKey, BlockPos bufferPos, Component targetName,
                      ResourceLocation recipeTypeId, Component recipeTypeName, AEItemKey targetIcon,
                      @Nullable ResourceLocation targetMachineId) {
            this(levelKey, bufferPos, targetName, recipeTypeId, recipeTypeName, targetIcon, targetMachineId,
                    List.of(bufferPos), null);
        }

        private Target withWarning(Component warning) {
            return new Target(levelKey, bufferPos, targetName, recipeTypeId, warning.copy().append(" · ").append(recipeTypeName),
                    targetIcon, targetMachineId, bufferPositions, provider);
        }

        private Target withSingleBufferPos(BlockPos bufferPos) {
            return new Target(levelKey, bufferPos, targetName, recipeTypeId, recipeTypeName, targetIcon, targetMachineId,
                    List.of(bufferPos), provider);
        }

        public boolean showsSinglePosition() {
            return bufferPositions.size() == 1;
        }
    }

    private record TargetGroupKey(ResourceKey<Level> levelKey, ResourceLocation recipeTypeId, String targetName,
                                  ResourceLocation targetMachineId) {}
}
