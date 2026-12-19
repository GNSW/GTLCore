package org.gtlcore.gtlcore.mixin.ae2.storage;

import org.gtlcore.gtlcore.integration.ae2.storage.FastCellMounts;
import org.gtlcore.gtlcore.integration.ae2.storage.NetworkExtractionSimulation;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.SourceRegistry;
import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphManager;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputMonitorStorageTracker;
import org.gtlcore.gtlcore.integration.ae2.throughput.ThroughputStorageView;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.MEStorage;
import appeng.me.storage.CompositeStorage;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;
import java.util.List;
import java.util.Map;

@Mixin(CompositeStorage.class)
public abstract class CompositeStorageMixin implements ThroughputStorageView {

    @Shadow(remap = false)
    private Map<AEKeyType, MEStorage> storages;

    @Inject(method = "setStorages", at = @At("RETURN"), remap = false)
    private void gtlcore$invalidateThroughputTopology(Map<AEKeyType, MEStorage> storages, CallbackInfo ci) {
        FastCellMounts.childrenChanged((MEStorage) (Object) this);
        ThroughputMonitorStorageTracker.onTopologyChanged((MEStorage) (Object) this);
        SourceRegistry.onDelegateChanged((MEStorage) (Object) this);
        StorageGraphManager.onTopologyChanged();
    }

    @WrapOperation(method = "extract",
                   remap = false,
                   at = @At(value = "INVOKE", target = "Lappeng/api/storage/MEStorage;extract(Lappeng/api/stacks/AEKey;JLappeng/api/config/Actionable;Lappeng/api/networking/security/IActionSource;)J"))
    private long gtlcore$simulateMountedExtraction(MEStorage delegate, AEKey what, long amount, Actionable mode,
                                                   IActionSource source, Operation<Long> original) {
        if (mode != Actionable.SIMULATE) {
            return original.call(delegate, what, amount, mode, source);
        }
        return NetworkExtractionSimulation.mounted(delegate, what, amount,
                n -> original.call(delegate, what, n, mode, source));
    }

    @WrapOperation(method = "insert",
                   remap = false,
                   at = @At(value = "INVOKE", target = "Lappeng/api/storage/MEStorage;insert(Lappeng/api/stacks/AEKey;JLappeng/api/config/Actionable;Lappeng/api/networking/security/IActionSource;)J"))
    private long gtlcore$simulateMountedInsertion(MEStorage delegate, AEKey what, long amount, Actionable mode,
                                                  IActionSource source, Operation<Long> original) {
        if (mode != Actionable.SIMULATE) {
            return original.call(delegate, what, amount, mode, source);
        }
        return NetworkExtractionSimulation.mountedInsert(delegate, what, amount,
                n -> original.call(delegate, what, n, mode, source));
    }

    @Override
    public Collection<MEStorage> gtlcore$getChildStorages() {
        return storages == null ? List.of() : List.copyOf(storages.values());
    }
}
