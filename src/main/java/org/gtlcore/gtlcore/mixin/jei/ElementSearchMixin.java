package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.jei.GroupedSearchIndex;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import mezz.jei.api.search.ISearchStorage;
import mezz.jei.api.search.ISearchStorageBuilder;
import mezz.jei.gui.search.ElementSearch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(value = ElementSearch.class, remap = false)
public abstract class ElementSearchMixin {

    // JEI creates one storage per prefix. Submit the tail before extracting the next
    // prefix's text, then wait once before the search object escapes its constructor.
    @WrapOperation(method = "<init>",
                   at = @At(value = "INVOKE",
                            target = "Lmezz/jei/api/search/ISearchStorageBuilder;build()Lmezz/jei/api/search/ISearchStorage;"))
    private ISearchStorage<?> gtlcore$submit(ISearchStorageBuilder<?> builder, Operation<ISearchStorage<?>> build,
                                             @Share("indexes") LocalRef<List<GroupedSearchIndex<?>>> indexes) {
        if (!(builder instanceof GroupedSearchIndex<?> grouped)) return build.call(builder);
        if (indexes.get() == null) indexes.set(new ArrayList<>());
        grouped.flush();
        indexes.get().add(grouped);
        return grouped;
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void gtlcore$finish(CallbackInfo ci, @Share("indexes") LocalRef<List<GroupedSearchIndex<?>>> indexes) {
        if (indexes.get() == null) return;
        for (var index : indexes.get()) index.build();
    }
}
