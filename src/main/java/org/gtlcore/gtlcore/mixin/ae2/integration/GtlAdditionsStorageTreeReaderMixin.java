package org.gtlcore.gtlcore.mixin.ae2.integration;

import org.gtlcore.gtlcore.integration.ae2.storagegraph.StorageGraphManager;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Set;

/**
 * GTLA's stock cache is a visible-amount query. Its legacy exact-or-rewalk branch
 * can count a shared disk again through an opaque wrapper. Supply the same lower
 * bound as AE2's terminal, leaving physical extraction and the exact API unchanged.
 */
@Pseudo
@Mixin(targets = "com.gtladd.gtladditions.api.ae2.StorageTreeReader", remap = false)
public abstract class GtlAdditionsStorageTreeReaderMixin {

    // Match only the reader that already calls our exact API. Other GTLA releases,
    // and servers in OFF or SHADOW mode, keep their own implementation.
    @Inject(method = "read(Lappeng/api/storage/MEStorage;Lorg/agrona/collections/ObjectHashSet;Lorg/agrona/collections/Object2LongHashMap;)V",
            at = @At(value = "INVOKE",
                     target = "Lorg/gtlcore/gtlcore/integration/ae2/storagegraph/StorageGraphManager;fillUniqueIfExact(Lappeng/api/storage/MEStorage;Lappeng/api/stacks/KeyCounter;Ljava/util/Set;)Z"),
            require = 0, cancellable = true)
    @SuppressWarnings("unchecked")
    private void gtlcore$readVisibleStock(MEStorage root, @Coerce Object keys, @Coerce Object target, CallbackInfo ci) {
        if (!(keys instanceof Set<?>) || !(target instanceof Map<?, ?>)) return;
        var wanted = (Set<AEKey>) keys;
        var amounts = new KeyCounter();
        if (StorageGraphManager.fillVisible(root, amounts, wanted) == null) return;
        var out = (Map<AEKey, Long>) target;
        // The caller keeps amounts for other keys. Replace only this request, including removals.
        for (AEKey key : wanted) out.put(key, amounts.get(key));
        ci.cancel();
    }
}
