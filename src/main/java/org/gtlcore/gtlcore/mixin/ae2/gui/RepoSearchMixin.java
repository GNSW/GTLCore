package org.gtlcore.gtlcore.mixin.ae2.gui;

import org.gtlcore.gtlcore.client.ae2.TerminalSearch;

import appeng.client.gui.me.search.RepoSearch;
import appeng.menu.me.common.GridInventoryEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

@Mixin(value = RepoSearch.class, remap = false)
public abstract class RepoSearchMixin {

    @Inject(method = "fromString", at = @At("HEAD"), cancellable = true)
    private void gtlcore$exactName(String query, CallbackInfoReturnable<Predicate<GridInventoryEntry>> cir) {
        TerminalSearch search = TerminalSearch.parse(query);
        if (search.exact()) {
            cir.setReturnValue(entry -> search.sameName(entry.getWhat().getDisplayName().getString()));
        }
    }
}
