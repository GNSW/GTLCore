package org.gtlcore.gtlcore.mixin.ae2.gui;

import org.gtlcore.gtlcore.client.ae2.JeiTerminalSearchTarget;
import org.gtlcore.gtlcore.client.ae2.PatternSearchHighlight;
import org.gtlcore.gtlcore.client.ae2.TerminalSearch;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.me.patternaccess.PatternAccessTermScreen;
import appeng.client.gui.me.patternaccess.PatternSlot;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.AETextField;
import appeng.menu.implementations.PatternAccessTermMenu;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Mixin(PatternAccessTermScreen.class)
public abstract class PatternAccessTermScreenMixin<C extends PatternAccessTermMenu>
                                                  extends AEBaseScreen<C> implements JeiTerminalSearchTarget {

    @Shadow(remap = false)
    @Final
    private AETextField searchField;

    @Unique
    private final Map<ItemStack, Boolean> gtlcore$exactOutputs = new IdentityHashMap<>();

    private PatternAccessTermScreenMixin(C menu, Inventory playerInventory, Component title, ScreenStyle style) {
        super(menu, playerInventory, title, style);
    }

    @Override
    public List<SearchField> gtlcore$jeiSearchFields() {
        return List.of(new SearchField(searchField));
    }

    @Override
    public void gtlcore$setJeiSearchText(String searchText) {
        TerminalSearch.setQuery(this.searchField, searchText);
    }

    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void gtlcore$searchHelp(CallbackInfo ci) {
        TerminalSearch.configure(searchField);
    }

    // A longer exact name can match a provider excluded by a shorter name.
    @Inject(method = "getCacheForSearchTerm", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$exactSearchCache(String term, CallbackInfoReturnable<Set<Object>> cir) {
        if (TerminalSearch.parse(term).exact()) {
            gtlcore$exactOutputs.clear();
            cir.setReturnValue(new HashSet<>());
        }
    }

    @Inject(method = "itemStackMatchesSearchTerm", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtlcore$matchOutput(ItemStack stack, String term, CallbackInfoReturnable<Boolean> cir) {
        TerminalSearch search = TerminalSearch.parse(term);
        if (search.exact()) {
            cir.setReturnValue(gtlcore$exactOutputs.computeIfAbsent(stack, item -> search.matchesPattern(item, true)));
        }
    }

    @Invoker(value = "itemStackMatchesSearchTerm", remap = false)
    protected abstract boolean gtlcore$itemStackMatchesSearchTerm(ItemStack stack, String searchTerm);

    @Inject(method = "drawFG", at = @At("TAIL"), remap = false)
    private void gtlcore$drawMatchedPatternBorders(GuiGraphics graphics, int offsetX, int offsetY,
                                                   int mouseX, int mouseY, CallbackInfo ci) {
        String searchTerm = this.searchField.getValue().toLowerCase();
        if (searchTerm.isEmpty()) {
            return;
        }
        for (var slot : this.getMenu().slots) {
            if (slot instanceof PatternSlot patternSlot &&
                    this.gtlcore$itemStackMatchesSearchTerm(patternSlot.getItem(), searchTerm)) {
                PatternSearchHighlight.drawBorder(graphics, patternSlot.x, patternSlot.y);
            }
        }
    }
}
