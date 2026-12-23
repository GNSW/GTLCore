package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.ae2.InfinityCell;
import org.gtlcore.gtlcore.integration.ae2.InfinityWaterCellData;
import org.gtlcore.gtlcore.utils.StorageManager;

import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.*;
import appeng.api.storage.cells.*;
import appeng.core.AELog;
import it.unimi.dsi.fastutil.objects.*;

import java.math.BigInteger;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

public class InfinityCellInventory implements StorageCell, PreciseStorageAmount, IndexedStorageCell {

    private final ISaveProvider container;
    private final AEKeyType keyType;
    private Object2ObjectOpenHashMap<AEKey, BigInteger> storedMap;
    private final ItemStack stack;
    private boolean isPersisted = true;
    private final InfinityCellDisplay display = new InfinityCellDisplay();
    private boolean loaded;

    public InfinityCellInventory(AEKeyType keyType, ItemStack stack, ISaveProvider saveProvider) {
        this.stack = stack;
        this.container = saveProvider;
        this.keyType = keyType;
    }

    private InfinityCellDataStorage getDiskStorage() {
        UUID id = getDiskUUID();
        return id == null ? InfinityCellDataStorage.EMPTY : getStorageInstance().getOrCreateDisk(id, false);
    }

    @Override
    public CellState getStatus() {
        // The double in the tooltip cannot distinguish adjacent quantities above 2^53.
        boolean empty = storedMap == null ? getDiskStorage().amounts.isEmpty() : storedMap.isEmpty();
        return empty ? CellState.EMPTY : CellState.NOT_EMPTY;
    }

    @Override
    public double getIdleDrain() {
        return Integer.MAX_VALUE;
    }

    @Override
    public void persist() {
        if (this.isPersisted) {
            return;
        }

        var keys = new ListTag();
        var amount = new ListTag();
        var count = BigInteger.ZERO;

        for (var it = storedMap.object2ObjectEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            var a = entry.getValue();
            if (a.compareTo(BigInteger.ZERO) > 0) {
                count = count.add(a);
                keys.add(entry.getKey().toTagGeneric());
                amount.add(StringTag.valueOf(a.toString()));
            }
        }

        if (keys.isEmpty()) {
            getStorageInstance().removeDisk(getDiskUUID());
            stack.removeTagKey("diskuuid");
            stack.removeTagKey("count");
        } else {
            double total = count.doubleValue();
            getStorageInstance().modifyDisk(getDiskUUID(), keys, amount, total, false);
            stack.getOrCreateTag().putDouble("count", total);
        }
        this.isPersisted = true;
    }

    @Override
    public Component getDescription() {
        return null;
    }

    public static InfinityCellInventory createInventory(ItemStack stack, ISaveProvider saveProvider) {
        Objects.requireNonNull(stack, "Cannot create cell inventory for null itemstack");

        if (!(stack.getItem() instanceof InfinityCell cellType)) {
            return null;
        }

        return new InfinityCellInventory(cellType.getKeyType(), stack, saveProvider);
    }

    public boolean hasDiskUUID() {
        return stack.hasTag() && stack.getOrCreateTag().contains("diskuuid");
    }

    public static boolean hasDiskUUID(ItemStack disk) {
        if (disk.getItem() instanceof InfinityCell) {
            return disk.hasTag() && disk.getOrCreateTag().contains("diskuuid");
        }
        return false;
    }

    public UUID getDiskUUID() {
        if (hasDiskUUID())
            return stack.getOrCreateTag().getUUID("diskuuid");
        else
            return null;
    }

    private boolean isStorageCell(AEItemKey key) {
        var type = getStorageCell(key);
        return type != null;
    }

    private static InfinityCell getStorageCell(AEItemKey itemKey) {
        if (itemKey.getItem() instanceof InfinityCell infinityCell) {
            return infinityCell;
        }

        return null;
    }

    private static boolean isCellEmpty(InfinityCellInventory inv) {
        if (inv != null) {
            return inv.getAvailableStacks().isEmpty();
        }
        return true;
    }

    protected Object2ObjectOpenHashMap<AEKey, BigInteger> getCellItems() {
        display.exposeMap();
        return loadContents();
    }

    private Object2ObjectOpenHashMap<AEKey, BigInteger> contents() {
        if (getClass() == InfinityCellInventory.class) return loadContents();
        display.exposeMap();
        return getCellItems();
    }

    private Object2ObjectOpenHashMap<AEKey, BigInteger> loadContents() {
        if (this.storedMap == null) {
            this.storedMap = new Object2ObjectOpenHashMap<>();
            this.loadCellItems();
            loaded = true;
        }
        return this.storedMap;
    }

    TerminalSourceIndex sourceIndex() {
        contents();
        return loaded ? display.index() : null;
    }

    @Override
    public TerminalSourceIndex gtlcore$sourceIndex() {
        return getClass() == InfinityCellInventory.class ? sourceIndex() : null;
    }

    @Override
    public long gtlcore$loadedAmountOf(AEKey key) {
        return getClass() == InfinityCellInventory.class && loaded && display.index() != null ? display.index().amountOf(key) : -1L;
    }

    @Override
    public long gtlcore$amountOf(AEKey key) {
        return getClass() == InfinityCellInventory.class ? display.amountOf(contents(), key) : -1L;
    }

    @Override
    public BigInteger getExactStoredAmount(AEKey key) {
        return contents().getOrDefault(key, BigInteger.ZERO);
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        getAvailableStacks(out, null);
    }

    public void getAvailableStacks(KeyCounter out, Predicate<AEKey> visible) {
        display.append(contents(), out, visible);
    }

    private void loadCellItems() {
        boolean corruptedTag = false;

        if (!stack.hasTag()) {
            return;
        }

        var disk = getDiskStorage();
        var amounts = disk.amounts;
        var stackKeys = disk.stackKeys;
        if (amounts.size() != stackKeys.size()) {
            AELog.warn("Loading storage cell with mismatched amounts/tags: %d != %d", amounts.size(), stackKeys.size());
        }

        for (int i = 0; i < amounts.size(); i++) {
            var amount = amounts.getString(i);
            var key = AEKey.fromTagGeneric(stackKeys.getCompound(i));
            if (amount.isEmpty() || key == null) corruptedTag = true;
            else {
                var count = new BigInteger(amount);
                var total = count;
                if (key instanceof AEItemKey itemKey && InfinityWaterCellData.isCell(itemKey.getItem())) {
                    total = storedMap.getOrDefault(key, BigInteger.ZERO).add(count);
                }
                storedMap.put(key, total);
                display.update(key, total);
            }
        }

        if (corruptedTag) {
            this.saveChanges();
        }
    }

    private void saveChanges() {
        this.isPersisted = false;
        if (this.container != null) this.container.saveChanges();
        else this.persist();
    }

    private StorageManager getStorageInstance() {
        return GTLCore.STORAGE_INSTANCE;
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
        if (amount == 0 || !keyType.contains(what)) {
            return 0;
        }

        if (what instanceof AEItemKey itemKey && this.isStorageCell(itemKey)) {
            var meInventory = createInventory(itemKey.toStack(), null);
            if (!isCellEmpty(meInventory)) {
                return 0;
            }
        }

        if (mode == Actionable.MODULATE) {
            if (!hasDiskUUID()) {
                stack.getOrCreateTag().putUUID("diskuuid", UUID.randomUUID());
            }
            BigInteger finalAmount = BigInteger.valueOf(amount);
            BigInteger updated = contents().compute(what, (k, v) -> v == null ? finalAmount : v.add(finalAmount));
            display.update(what, updated);
            this.saveChanges();
        }

        return amount;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
        var currentAmount = contents().getOrDefault(what, null);
        if (currentAmount == null) {
            return 0L;
        } else if (currentAmount.signum() > 0) {
            var extractAmount = BigInteger.valueOf(amount);
            if (currentAmount.compareTo(extractAmount) < 1) {
                if (mode == Actionable.MODULATE) {
                    this.storedMap.remove(what);
                    display.update(what, null);
                    this.saveChanges();
                }
                return currentAmount.longValue();
            } else {
                if (mode == Actionable.MODULATE) {
                    var sub = currentAmount.subtract(extractAmount);
                    this.storedMap.put(what, sub);
                    display.update(what, sub);
                    this.saveChanges();
                }
                return amount;
            }
        } else {
            return 0L;
        }
    }

    public double getNbtItemCount() {
        if (hasDiskUUID()) {
            if (stack.getTag() != null) {
                return stack.getTag().getDouble("count");
            }
        }
        return 0;
    }
}
