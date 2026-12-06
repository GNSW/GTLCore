package org.gtlcore.gtlcore.common.machine.multiblock.part.assembly;

import org.gtlcore.gtlcore.api.gui.AdvancedMEConfigurator;
import org.gtlcore.gtlcore.api.machine.trait.IRecipeCapabilityMachine;
import org.gtlcore.gtlcore.api.machine.trait.MEStock.IOptimizedMEList;
import org.gtlcore.gtlcore.api.recipe.ingredient.LongIngredient;
import org.gtlcore.gtlcore.common.machine.multiblock.part.MEDualHatchStockPartMachine;
import org.gtlcore.gtlcore.integration.ae2.AEUtils;

import com.gregtechceu.gtceu.api.capability.recipe.IO;
import com.gregtechceu.gtceu.api.gui.GuiTextures;
import com.gregtechceu.gtceu.api.gui.fancy.ConfiguratorPanel;
import com.gregtechceu.gtceu.api.gui.fancy.FancyMachineUIWidget;
import com.gregtechceu.gtceu.api.gui.fancy.IFancyConfiguratorButton.Toggle;
import com.gregtechceu.gtceu.api.gui.widget.IntInputWidget;
import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.fancyconfigurator.CircuitFancyConfigurator;
import com.gregtechceu.gtceu.api.machine.feature.IDropSaveMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IWorkableMultiController;
import com.gregtechceu.gtceu.api.machine.trait.NotifiableFluidTank;
import com.gregtechceu.gtceu.api.machine.trait.NotifiableItemStackHandler;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.ingredient.FluidIngredient;
import com.gregtechceu.gtceu.api.recipe.ingredient.SizedIngredient;
import com.gregtechceu.gtceu.api.registry.GTRegistries;
import com.gregtechceu.gtceu.common.item.IntCircuitBehaviour;
import com.gregtechceu.gtceu.integration.ae2.slot.ExportOnlyAEFluidList;
import com.gregtechceu.gtceu.integration.ae2.slot.ExportOnlyAEItemList;

import com.lowdragmc.lowdraglib.gui.modular.ModularUI;
import com.lowdragmc.lowdraglib.gui.texture.TextTexture;
import com.lowdragmc.lowdraglib.gui.widget.Widget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;
import com.lowdragmc.lowdraglib.side.fluid.FluidStack;
import com.lowdragmc.lowdraglib.syncdata.annotation.Persisted;
import com.lowdragmc.lowdraglib.syncdata.field.ManagedFieldHolder;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.Level;

import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNodeListener.State;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * 机器过滤 ME 库存输入总成。
 * <p>
 * 按目标机器的配方类型筛选 ME 物品与流体库存：只有该配方类型的输入里出现过的材料才会被列出并参与供料，开工时按需扣料。配方类型可以自动跟随控制器，
 * 也可以手动指定。库存分页与供料名单分页共用一个界面，名单支持不设置槽位上限的黑/白名单过滤。
 */
public final class FilteredAssemblyPartMachine extends MEDualHatchStockPartMachine implements IDropSaveMachine {

    private static final ManagedFieldHolder FIELDS = new ManagedFieldHolder(FilteredAssemblyPartMachine.class, MANAGED_FIELD_HOLDER);
    private static final String TARGET = "MachineFilterTarget";
    private static final int DEFAULT_REFRESH_INTERVAL = 40;
    private static final int MAX_REFRESH_INTERVAL = 1200;
    private static final Comparator<GenericStack> BY_ID = Comparator.<GenericStack, ResourceLocation>comparing(s -> s.what().getId())
            .thenComparing(s -> s.what().getType().getId())
            .thenComparingInt(s -> s.what().hashCode());
    private static final Comparator<GenericStack> BY_AMOUNT = Comparator.<GenericStack>comparingLong(GenericStack::amount)
            .reversed().thenComparing(BY_ID);

    public static final String LANG_PREFIX = "gui.gtlcore.assembly.";

    @Persisted
    private String destination = "";
    @Persisted
    private CompoundTag refunds = new CompoundTag();
    @Persisted
    private int refreshInterval;
    @Persisted
    private boolean sortByAmount;
    private final AssemblyFilter filter = new AssemblyFilter();
    private GTRecipeType indexedType;
    private RecipeInputs index;
    private IGrid indexedGrid;
    private boolean dirty = true;
    private List<GenericStack> candidates = List.of();
    private List<AEItemKey> itemKeys = List.of();
    private List<AEFluidKey> fluidKeys = List.of();
    private Object2LongMap<ItemStack> itemContents = new Object2LongOpenHashMap<>();
    private List<FluidStack> fluidContents = List.of();
    private List<Object> itemSearchContents = List.of();
    private List<Object> fluidSearchContents = List.of();

    public FilteredAssemblyPartMachine(IMachineBlockEntity holder) {
        super(holder);
    }

    @Override
    public ManagedFieldHolder getFieldHolder() {
        return FIELDS;
    }

    public boolean canShared() {
        return false;
    }

    @Override
    public int getOffset() {
        return this.refreshInterval;
    }

    @Override
    public void setOffset(int ticks) {
        if (this.isRemote()) {
            return;
        }
        int validated = Math.max(0, Math.min(ticks, MAX_REFRESH_INTERVAL));
        if (this.refreshInterval != validated) {
            this.refreshInterval = validated;
            this.getHolder().self().setChanged();
            this.stockDirty();
        }
    }

    @Override
    public void setTerminalAutoPullMode(int mode) {}

    @Override
    protected void setAutoPullMode(int mode) {}

    @Override
    protected NotifiableItemStackHandler createInventory(Object... args) {
        return this.aeItemHandler = new VirtualItems();
    }

    @Override
    protected NotifiableFluidTank createTank() {
        return this.aeFluidHandler = new VirtualFluids();
    }

    public boolean shouldSubscribe() {
        return this.isWorkingEnabled() && this.getMainNode().isOnline();
    }

    @Override
    public void autoIO() {
        this.refresh();
    }

    @Override
    public void setWorkingEnabled(boolean enabled) {
        super.setWorkingEnabled(enabled);
        this.stockDirty();
        if (!this.isRemote()) {
            this.refresh();
        }
    }

    @Override
    protected void syncME() {
        this.stockDirty();
    }

    @Override
    public void addedToController(IMultiController controller) {
        super.addedToController(controller);
        this.stockDirty();
    }

    @Override
    public void removedFromController(IMultiController controller) {
        super.removedFromController(controller);
        this.stockDirty();
    }

    @Override
    public void onMainNodeStateChanged(State reason) {
        super.onMainNodeStateChanged(reason);
        this.stockDirty();
    }

    private @Nullable IWorkableMultiController controller() {
        Level level = this.getLevel();
        if (level == null) {
            return null;
        }
        IWorkableMultiController found = null;
        int count = 0;
        for (IMultiController controller : this.getControllers()) {
            count++;
            if (controller instanceof IWorkableMultiController workable && controller.isFormed()) {
                found = workable;
            } else {
                return null;
            }
        }
        return count == 1 ? found : null;
    }

    GTRecipeType targetType() {
        if (!this.destination.isEmpty()) {
            ResourceLocation id = ResourceLocation.tryParse(this.destination);
            return id == null ? null : GTRegistries.RECIPE_TYPES.get(id);
        }
        IWorkableMultiController controller = this.controller();
        return controller == null ? null : controller.getRecipeType();
    }

    private @Nullable IGrid onlineGrid() {
        return this.isWorkingEnabled() && this.getMainNode().isOnline() ? this.getMainNode().getGrid() : null;
    }

    private boolean canSupply() {
        return this.controller() instanceof IRecipeCapabilityMachine;
    }

    /**
     * 当前快照是否可用于给该控制器供料。
     */
    public boolean supplies(IWorkableMultiController controller) {
        return this.usableSnapshot() && this.controller() == controller;
    }

    private boolean usableSnapshot() {
        IGrid grid = this.onlineGrid();
        return grid != null && this.indexedGrid == grid && this.index != null &&
                this.indexedType == this.targetType() && this.canSupply();
    }

    String status() {
        if (!this.isWorkingEnabled()) {
            return LANG_PREFIX + "disabled";
        }
        if (this.onlineGrid() == null) {
            return LANG_PREFIX + "offline";
        }
        if (this.controller() == null) {
            return LANG_PREFIX + "unformed";
        }
        if (!this.canSupply()) {
            return LANG_PREFIX + "unsupported";
        }
        return this.targetType() == null ? LANG_PREFIX + "invalid" : LANG_PREFIX + "ready";
    }

    String destination() {
        return this.destination;
    }

    List<GenericStack> candidates() {
        return this.onlineGrid() == this.indexedGrid && this.indexedType == this.targetType() ? this.candidates : List.of();
    }

    void select(String value) {
        if (this.isRemote() || value.equals(this.destination)) {
            return;
        }
        if (!value.isEmpty()) {
            ResourceLocation id = ResourceLocation.tryParse(value);
            if (id == null || !GTRegistries.RECIPE_TYPES.containKey(id)) {
                return;
            }
            value = id.toString();
        }
        this.destination = value;
        this.getHolder().self().setChanged();
        this.stockDirty();
        this.refresh();
    }

    AssemblyFilter filter() {
        return this.filter;
    }

    void cycleFilterMode() {
        if (!this.isRemote()) {
            this.filter.cycleMode();
            this.filterChanged();
        }
    }

    boolean addFilterEntry(AEKey key) {
        if (!this.isRemote() && this.filter.add(key)) {
            this.filterChanged();
            return true;
        }
        return false;
    }

    void removeFilterEntry(AEKey key) {
        if (!this.isRemote() && this.filter.remove(key)) {
            this.filterChanged();
        }
    }

    private void filterChanged() {
        this.getHolder().self().setChanged();
        this.stockDirty();
        if (this.getLevel() instanceof ServerLevel) {
            this.refresh();
        }
    }

    void stockDirty() {
        this.dirty = true;
    }

    private void refresh() {
        if (!(this.getLevel() instanceof ServerLevel level)) {
            return;
        }
        IGrid grid = this.onlineGrid();
        GTRecipeType target = this.targetType();
        int interval = this.refreshInterval == 0 ? DEFAULT_REFRESH_INTERVAL : this.refreshInterval;
        boolean periodic = this.getOffsetTimer() % interval == 0L;
        if (!this.dirty && !periodic && grid == this.indexedGrid && target == this.indexedType) {
            return;
        }

        this.dirty = false;
        this.indexedType = target;
        this.indexedGrid = grid;
        this.index = grid != null && target != null ? RecipeInputs.get(level.getServer(), target) : null;

        ArrayList<GenericStack> next = new ArrayList<>();
        if (this.index != null) {
            this.returnRefunds(grid);
            for (Object2LongMap.Entry<AEKey> entry : grid.getStorageService().getCachedInventory()) {
                AEKey key = entry.getKey();
                long amount = entry.getLongValue();
                if (amount <= 0L || !this.filter.accepts(key) || !this.index.accepts(key)) {
                    continue;
                }
                long extractable = grid.getStorageService().getInventory()
                        .extract(key, amount, Actionable.SIMULATE, this.getActionSource());
                if (extractable > 0L) {
                    next.add(new GenericStack(key, extractable));
                }
            }
            next.sort(this.sortByAmount ? BY_AMOUNT : BY_ID);
        } else if (grid != null) {
            this.returnRefunds(grid);
        }

        if (this.candidates.equals(next)) {
            return;
        }

        this.candidates = List.copyOf(next);
        ArrayList<AEItemKey> nextItems = new ArrayList<>();
        ArrayList<AEFluidKey> nextFluids = new ArrayList<>();
        Object2LongOpenHashMap<ItemStack> itemMap = new Object2LongOpenHashMap<>();
        ArrayList<FluidStack> fluidList = new ArrayList<>();
        for (GenericStack stack : this.candidates) {
            if (stack.what() instanceof AEItemKey item) {
                nextItems.add(item);
                itemMap.put(item.toStack(), stack.amount());
            } else if (stack.what() instanceof AEFluidKey fluid) {
                nextFluids.add(fluid);
                fluidList.add(FluidStack.create(fluid.getFluid(), stack.amount(), fluid.getTag()));
            }
        }
        this.itemKeys = List.copyOf(nextItems);
        this.fluidKeys = List.copyOf(nextFluids);
        this.itemContents = itemMap;
        this.fluidContents = List.copyOf(fluidList);
        this.itemSearchContents = List.copyOf(itemMap.keySet());
        this.fluidSearchContents = List.copyOf(fluidList);
        this.aeItemHandler.notifyListeners();
        this.aeFluidHandler.notifyListeners();

        IWorkableMultiController controller = this.controller();
        if (controller != null) {
            controller.getRecipeLogic().updateTickSubscription();
        }
    }

    /**
     * 扣料失败后无法插回网络的余量先记录，等下次刷新时再退回。
     */
    void refundLater(AEKey key, long amount) {
        for (String id : this.refunds.getAllKeys()) {
            GenericStack stored = GenericStack.readTag(this.refunds.getCompound(id));
            if (stored != null && stored.what().equals(key)) {
                this.refunds.put(id, GenericStack.writeTag(new GenericStack(key, stored.amount() + amount)));
                this.getHolder().self().setChanged();
                return;
            }
        }
        this.refunds.put(UUID.randomUUID().toString(), GenericStack.writeTag(new GenericStack(key, amount)));
        this.getHolder().self().setChanged();
    }

    private void returnRefunds(IGrid grid) {
        for (String id : List.copyOf(this.refunds.getAllKeys())) {
            GenericStack stored = GenericStack.readTag(this.refunds.getCompound(id));
            if (stored == null || stored.amount() <= 0L) {
                continue;
            }
            long returned = grid.getStorageService().getInventory()
                    .insert(stored.what(), stored.amount(), Actionable.MODULATE, this.getActionSource());
            if (returned == 0L) {
                continue;
            }
            if (returned == stored.amount()) {
                this.refunds.remove(id);
            } else {
                this.refunds.put(id, GenericStack.writeTag(new GenericStack(stored.what(), stored.amount() - returned)));
            }
            this.getHolder().self().setChanged();
        }
    }

    private <T, K extends AEKey> long supply(T ingredient, long amount, boolean simulate, List<K> keys,
                                             BiPredicate<T, K> matches, Map<AEKey, Long> planned) {
        IGrid grid = this.onlineGrid();
        if (grid == null || this.index == null || this.indexedGrid != grid || this.indexedType != this.targetType() ||
                !this.canSupply()) {
            return amount;
        }
        MEStorage storage = grid.getStorageService().getInventory();
        boolean localSimulation = simulate && !AssemblyRecipeGate.isScoped();
        for (K key : keys) {
            if (!this.filter.accepts(key) || !matches.test(ingredient, key)) {
                continue;
            }
            long used = localSimulation ? planned.getOrDefault(key, 0L) : 0L;
            long want = amount + Math.min(used, Long.MAX_VALUE - amount);
            long supplied = Math.max(0L, AssemblyRecipeGate.available(this, storage, key, want, simulate) - used);
            if (localSimulation && supplied != 0L) {
                planned.put(key, used + supplied);
            }
            amount -= supplied;
            if (amount == 0L) {
                break;
            }
        }
        return amount;
    }

    @Override
    public void saveCustomPersistedData(CompoundTag tag, boolean forDrop) {
        super.saveCustomPersistedData(tag, forDrop);
        if (!forDrop) {
            tag.put(AssemblyFilter.TAG, this.filter.save());
        }
    }

    @Override
    public void loadCustomPersistedData(CompoundTag tag) {
        super.loadCustomPersistedData(tag);
        this.filter.load(tag.getCompound(AssemblyFilter.TAG));
        this.stockDirty();
    }

    @Override
    public CompoundTag writeConfigToTag() {
        CompoundTag tag = new CompoundTag();
        tag.putByte("GhostCircuit",
                (byte) IntCircuitBehaviour.getCircuitConfiguration(this.circuitInventory.getStackInSlot(0)));
        tag.putInt("SyncOffset", this.getOffset());
        tag.putString(TARGET, this.destination);
        tag.putBoolean("MachineFilterSortByAmount", this.sortByAmount);
        tag.putBoolean("MachineFilterDistinct", this.isDistinct());
        tag.put(AssemblyFilter.TAG, this.filter.save());
        return tag;
    }

    @Override
    public void readConfigFromTag(CompoundTag tag) {
        if (this.isRemote()) {
            return;
        }
        CompoundTag inherited = new CompoundTag();
        if (tag.contains("GhostCircuit")) {
            inherited.putByte("GhostCircuit", tag.getByte("GhostCircuit"));
        }
        if (tag.contains("SyncOffset")) {
            inherited.putInt("SyncOffset", tag.getInt("SyncOffset"));
        }
        super.readConfigFromTag(inherited);

        if (tag.contains("MachineFilterDistinct")) {
            this.setDistinct(tag.getBoolean("MachineFilterDistinct"));
        }
        if (tag.contains("MachineFilterSortByAmount")) {
            this.setSortByAmount(tag.getBoolean("MachineFilterSortByAmount"));
        }
        boolean hasFilter = tag.contains(AssemblyFilter.TAG, 10);
        if (hasFilter) {
            this.filter.load(tag.getCompound(AssemblyFilter.TAG));
        }
        if (tag.contains(TARGET)) {
            this.select(tag.getString(TARGET));
        }
        if (hasFilter) {
            this.filterChanged();
        }
    }

    private void setSortByAmount(boolean enabled) {
        if (!this.isRemote() && this.sortByAmount != enabled) {
            this.sortByAmount = enabled;
            this.getHolder().self().setChanged();
            this.stockDirty();
        }
    }

    @Override
    public void attachConfigurators(ConfiguratorPanel panel) {
        panel.attachConfigurators(
                new CircuitFancyConfigurator(this.circuitInventory.storage),
                new Toggle(
                        GuiTextures.BUTTON_WORKING_ENABLE.getSubTexture(0.0, 0.0, 1.0, 0.5),
                        GuiTextures.BUTTON_WORKING_ENABLE.getSubTexture(0.0, 0.5, 1.0, 0.5),
                        this::isWorkingEnabled,
                        (click, enabled) -> {
                            if (!click.isRemote) {
                                this.setWorkingEnabled(enabled);
                            }
                        })
                        .setTooltipsSupplier(enabled -> List.of(
                                Component.translatable(LANG_PREFIX + (enabled ? "pause" : "resume")))),
                new Toggle(
                        GuiTextures.BUTTON_DISTINCT_BUSES.getSubTexture(0.0, 0.5, 1.0, 0.5),
                        GuiTextures.BUTTON_DISTINCT_BUSES.getSubTexture(0.0, 0.0, 1.0, 0.5),
                        this::isDistinct,
                        (click, enabled) -> {
                            if (!click.isRemote) {
                                this.setDistinct(enabled);
                            }
                        })
                        .setTooltipsSupplier(enabled -> List.of(
                                Component.translatable(LANG_PREFIX + (enabled ? "isolation_on" : "isolation_off")))),
                new AdvancedMEConfigurator(this::setOffset, this::getOffset) {

                    @Override
                    public Widget createConfigurator() {
                        WidgetGroup controls = (WidgetGroup) super.createConfigurator();
                        for (IntInputWidget input : controls.getWidgetsByType(IntInputWidget.class)) {
                            input.setMax(MAX_REFRESH_INTERVAL);
                            input.setHoverTooltips(Component.translatable(LANG_PREFIX + "refresh_interval"));
                        }
                        return controls;
                    }
                },
                new Toggle(new TextTexture("A-Z"), new TextTexture("gui.gtlcore.sort_by_amount"), () -> this.sortByAmount,
                        (click, enabled) -> {
                            if (!click.isRemote) {
                                this.setSortByAmount(enabled);
                            }
                        })
                        .setTooltipsSupplier(enabled -> List.of(
                                Component.translatable(LANG_PREFIX + (enabled ? "sort_amount" : "sort_id")))));
    }

    @Override
    public boolean saveBreak() {
        return true;
    }

    @Override
    public boolean savePickClone() {
        return false;
    }

    @Override
    public void saveToItem(CompoundTag tag) {
        tag.put("MachineFilterSettings", this.writeConfigToTag());
        if (!this.refunds.isEmpty()) {
            tag.put("MachineFilterRefunds", this.refunds.copy());
        }
    }

    @Override
    public void loadFromItem(CompoundTag tag) {
        if (tag.contains("MachineFilterSettings")) {
            this.readConfigFromTag(tag.getCompound("MachineFilterSettings"));
        }
        if (tag.contains("MachineFilterRefunds")) {
            this.refunds = tag.getCompound("MachineFilterRefunds").copy();
        }
    }

    @Override
    public ModularUI createUI(Player player) {
        return new ModularUI(176, 192, this, player).widget(new FancyMachineUIWidget(this, 176, 192));
    }

    @Override
    public Widget createUIWidget() {
        return new AssemblyWidget(this);
    }

    private final class VirtualFluids extends ExportOnlyAEFluidList implements IOptimizedMEList {

        VirtualFluids() {
            super(FilteredAssemblyPartMachine.this, 1);
        }

        @Override
        public boolean isStocking() {
            return true;
        }

        @Override
        public boolean isAutoPull() {
            return true;
        }

        @Override
        public void onConfigChanged() {
            FilteredAssemblyPartMachine.this.stockDirty();
        }

        @Override
        public void setChanged(boolean changed) {
            if (changed) {
                FilteredAssemblyPartMachine.this.stockDirty();
            }
        }

        @Override
        public List<FluidStack> getMEFluidList() {
            return FilteredAssemblyPartMachine.this.usableSnapshot() ? FilteredAssemblyPartMachine.this.fluidContents : List.of();
        }

        @Override
        public List<Object> getContents() {
            return FilteredAssemblyPartMachine.this.usableSnapshot() ? FilteredAssemblyPartMachine.this.fluidSearchContents : List.of();
        }

        @Override
        public List<FluidIngredient> handleRecipeInner(IO io, GTRecipe recipe, List<FluidIngredient> left, String slot, boolean simulate) {
            if (io != IO.IN || slot != null || left.isEmpty()) {
                return left;
            }
            Map<AEKey, Long> planned = simulate ? new HashMap<>() : Map.of();
            ListIterator<FluidIngredient> iter = left.listIterator();
            while (iter.hasNext()) {
                FluidIngredient input = iter.next();
                long count = input.getAmount();
                if (input.isEmpty() || count <= 0L) {
                    iter.remove();
                    continue;
                }
                long rest = FilteredAssemblyPartMachine.this.supply(input, count, simulate,
                        FilteredAssemblyPartMachine.this.fluidKeys, AEUtils::testFluidIngredient, planned);
                if (rest == 0L) {
                    iter.remove();
                } else if (rest != count) {
                    input.setAmount(rest);
                    iter.set(input);
                }
            }
            return left.isEmpty() ? null : left;
        }
    }

    private final class VirtualItems extends ExportOnlyAEItemList implements IOptimizedMEList {

        VirtualItems() {
            super(FilteredAssemblyPartMachine.this, 1);
        }

        @Override
        public boolean isStocking() {
            return true;
        }

        @Override
        public boolean isAutoPull() {
            return true;
        }

        @Override
        public void onConfigChanged() {
            FilteredAssemblyPartMachine.this.stockDirty();
        }

        @Override
        public void setChanged(boolean changed) {
            if (changed) {
                FilteredAssemblyPartMachine.this.stockDirty();
            }
        }

        @Override
        public Object2LongMap<ItemStack> getMEItemMap() {
            return FilteredAssemblyPartMachine.this.usableSnapshot() ? FilteredAssemblyPartMachine.this.itemContents : Object2LongMaps.emptyMap();
        }

        @Override
        public List<Object> getContents() {
            return FilteredAssemblyPartMachine.this.usableSnapshot() ? FilteredAssemblyPartMachine.this.itemSearchContents : List.of();
        }

        @Override
        public List<Ingredient> handleRecipeInner(IO io, GTRecipe recipe, List<Ingredient> left, String slot, boolean simulate) {
            if (io != IO.IN || slot != null || left.isEmpty()) {
                return left;
            }
            Map<AEKey, Long> planned = simulate ? new HashMap<>() : Map.of();
            ListIterator<Ingredient> iter = left.listIterator();
            while (iter.hasNext()) {
                Ingredient input = iter.next();
                long count = input instanceof LongIngredient large ? large.getActualAmount() :
                        (input.getItems().length > 0 ? input.getItems()[0].getCount() : 0L);
                if (input.isEmpty() || count <= 0L) {
                    iter.remove();
                    continue;
                }
                long rest = FilteredAssemblyPartMachine.this.supply(input, count, simulate,
                        FilteredAssemblyPartMachine.this.itemKeys, (test, key) -> key.matches(test), planned);
                if (rest == 0L) {
                    iter.remove();
                } else if (rest != count) {
                    Ingredient inner = input instanceof SizedIngredient sized ? sized.getInner() : input;
                    iter.set(LongIngredient.create(inner, rest));
                }
            }
            return left.isEmpty() ? null : left;
        }
    }
}
