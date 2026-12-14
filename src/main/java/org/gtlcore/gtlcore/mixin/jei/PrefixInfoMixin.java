package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.jei.GroupedSearchIndex;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import mezz.jei.api.search.ISearchStorageBuilder;
import mezz.jei.api.search.ISearchStorageBuilderFactory;
import mezz.jei.common.search.PrefixInfo;
import mezz.jei.common.search.SearchStorageBuilderAdapter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = PrefixInfo.class, remap = false)
public abstract class PrefixInfoMixin {

    @Shadow
    @Final
    private ISearchStorageBuilderFactory searchStorageBuilderFactory;
    @Shadow
    @Final
    private String id;

    @Inject(method = "createStorageBuilder", at = @At("RETURN"), cancellable = true)
    private void gtlcore$groupPinIn(CallbackInfoReturnable<ISearchStorageBuilder<?>> cir) {
        var builder = cir.getReturnValue();
        if (!C2Pack.ENABLED || builder == null || builder.getClass() != SearchStorageBuilderAdapter.class) return;
        // This adapter returns the freshly created, empty storage. Other JEI builders
        // may finalize during build(), or have different search and ordering rules.
        var storage = builder.build();
        if (storage.getClass().getName().equals("me.towdium.jecharacters.JechSearchStorage")) {
            cir.setReturnValue(GroupedSearchIndex.create(storage, searchStorageBuilderFactory, id));
        }
    }
}
