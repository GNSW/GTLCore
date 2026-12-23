package org.gtlcore.gtlcore.mixin.ae2;

import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.InfinityWaterCellData;
import org.gtlcore.gtlcore.integration.ae2.storage.IndexedStorageCell;
import org.gtlcore.gtlcore.integration.ae2.storage.TerminalSourceIndex;

import net.minecraft.world.item.ItemStack;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.cells.IBasicCellItem;
import appeng.api.storage.cells.ISaveProvider;
import appeng.me.cells.BasicCellInventory;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;
import java.util.function.ObjLongConsumer;

@Mixin(BasicCellInventory.class)
public abstract class BasicCellInventoryMixin implements IndexedStorageCell {

    @Shadow(remap = false)
    private int maxItemTypes;

    @Shadow(remap = false)
    @Final
    private IBasicCellItem cellType;

    @Shadow(remap = false)
    @Final
    private ItemStack i;

    @Unique
    private boolean gtlcore$mergedWaterCells;

    @Shadow(remap = false)
    protected abstract void saveChanges();

    @Shadow(remap = false)
    private Object2LongMap<AEKey> storedAmounts;

    @Shadow(remap = false)
    protected abstract Object2LongMap<AEKey> getCellItems();

    @Unique
    private TerminalSourceIndex gtlcore$index;
    @Unique
    private long gtlcore$mapBorrows;

    // getCellItems exposes a mutable reference, including through third-party inventory APIs.
    // Cancel only AE2's own borrows. An escaped reference can mutate the cell at any later
    // time, so that cell must be polled even if map size and the last saved count match.
    @Inject(method = "getCellItems", at = @At("HEAD"), remap = false)
    private void gtlcore$borrowMap(CallbackInfoReturnable<Object2LongMap<AEKey>> cir) {
        gtlcore$mapBorrows++;
        if (storedAmounts == null) gtlcore$index = null;
    }

    @ModifyExpressionValue(method = { "insert", "innerInsert", "extract", "getAvailableStacks" },
                           at = @At(value = "INVOKE", target = "Lappeng/me/cells/BasicCellInventory;getCellItems()Lit/unimi/dsi/fastutil/objects/Object2LongMap;"),
                           remap = false)
    private Object2LongMap<AEKey> gtlcore$returnMap(Object2LongMap<AEKey> amounts) {
        gtlcore$mapBorrows--;
        return amounts;
    }

    @Unique
    private Object2LongMap<AEKey> gtlcore$contents() {
        if (storedAmounts != null) return storedAmounts;
        var amounts = getCellItems();
        gtlcore$mapBorrows--;
        return amounts;
    }

    @Override
    public long gtlcore$amountOf(AEKey key) {
        return ((Object) this).getClass() == BasicCellInventory.class ? gtlcore$contents().getOrDefault(key, 0L) : -1L;
    }

    @Override
    public boolean gtlcore$forEachRequested(Set<AEKey> wanted, ObjLongConsumer<AEKey> sink) {
        if (((Object) this).getClass() != BasicCellInventory.class) return false;
        var amounts = gtlcore$contents();
        if (amounts.size() < wanted.size()) {
            for (var entry : Object2LongMaps.fastIterable(amounts)) {
                if (entry.getLongValue() > 0 && wanted.contains(entry.getKey())) sink.accept(entry.getKey(), entry.getLongValue());
            }
        } else {
            for (AEKey key : wanted) {
                long value = amounts.getOrDefault(key, 0L);
                if (value > 0) sink.accept(key, value);
            }
        }
        return true;
    }

    @Override
    public long gtlcore$loadedAmountOf(AEKey key) {
        return ((Object) this).getClass() == BasicCellInventory.class && storedAmounts != null &&
                gtlcore$mapBorrows == 0 && storedAmounts.getClass() == Object2LongOpenHashMap.class ?
                        storedAmounts.getLong(key) : -1L;
    }

    @Override
    public TerminalSourceIndex gtlcore$sourceIndex() {
        if (((Object) this).getClass() != BasicCellInventory.class) return null;
        var amounts = gtlcore$contents();
        if (gtlcore$mapBorrows != 0 || amounts.getClass() != Object2LongOpenHashMap.class) {
            gtlcore$index = null;
            return null;
        }
        if (gtlcore$index == null) {
            var index = new TerminalSourceIndex();
            for (var entry : Object2LongMaps.fastIterable(amounts)) {
                index.set(entry.getKey(), entry.getLongValue(), null);
            }
            gtlcore$index = index;
        }
        return gtlcore$index;
    }

    // Observe the actual stored value after AE2's capacity, voiding and removal decisions,
    // before its save provider can re-enter the storage service.
    @Inject(method = "innerInsert",
            remap = false,
            at = @At(value = "INVOKE", target = "Lappeng/me/cells/BasicCellInventory;saveChanges()V"))
    private void gtlcore$indexInsert(AEKey key, long amount, Actionable mode, CallbackInfoReturnable<Long> cir) {
        if (gtlcore$index != null) gtlcore$index.set(key, storedAmounts.getLong(key), null);
    }

    @Inject(method = "extract",
            remap = false,
            at = @At(value = "INVOKE", target = "Lappeng/me/cells/BasicCellInventory;saveChanges()V"))
    private void gtlcore$indexExtract(AEKey key, long amount, Actionable mode, IActionSource source, CallbackInfoReturnable<Long> cir) {
        if (gtlcore$index != null) gtlcore$index.set(key, storedAmounts.getLong(key), null);
    }

    @WrapOperation(method = "loadCellItems",
                   remap = false,
                   at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/objects/Object2LongMap;put(Ljava/lang/Object;J)J"))
    private long gtlcore$mergeWaterCells(Object2LongMap<AEKey> amounts, Object key, long amount, Operation<Long> original) {
        if (key instanceof AEItemKey itemKey && InfinityWaterCellData.isCell(itemKey.getItem()) && amounts.containsKey(itemKey)) {
            gtlcore$mergedWaterCells = true;
            amount = Math.addExact(amounts.getLong(itemKey), amount);
        }
        return original.call(amounts, key, amount);
    }

    @Inject(method = "loadCellItems", at = @At("RETURN"), remap = false)
    private void gtlcore$saveMergedWaterCells(CallbackInfo ci) {
        if (gtlcore$mergedWaterCells) {
            gtlcore$mergedWaterCells = false;
            saveChanges();
        }
    }

    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void BasicCellInventory(IBasicCellItem cellType, ItemStack o, ISaveProvider container, CallbackInfo ci) {
        this.maxItemTypes = this.cellType.getTotalTypes(this.i) * ConfigHolder.INSTANCE.machines.cellType;
    }

    @Inject(method = "getBytesPerType", at = @At("HEAD"), remap = false, cancellable = true)
    public void getBytesPerType(CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(1);
    }
}
