package org.gtlcore.gtlcore.mixin.ae2.gui;

import org.gtlcore.gtlcore.client.ae2.JeiTerminalSearchTarget;
import org.gtlcore.gtlcore.client.ae2.TerminalSearch;
import org.gtlcore.gtlcore.utils.TextUtil;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import appeng.api.stacks.AEFluidKey;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.me.common.MEStorageScreen;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.AETextField;
import appeng.integration.abstraction.ItemListMod;
import appeng.menu.me.common.GridInventoryEntry;
import appeng.menu.me.common.MEStorageMenu;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(MEStorageScreen.class)
public abstract class MEStorageScreenMixin<C extends MEStorageMenu> extends AEBaseScreen<C>
                                          implements JeiTerminalSearchTarget {

    @Shadow(remap = false)
    @Final
    private AETextField searchField;

    @Unique
    private String gtlcore$externalExactQuery;

    private MEStorageScreenMixin(C menu, Inventory playerInventory, Component title, ScreenStyle style) {
        super(menu, playerInventory, title, style);
    }

    @Override
    public List<SearchField> gtlcore$jeiSearchFields() {
        return List.of(new SearchField(searchField, this::gtlcore$setJeiSearchText));
    }

    @Override
    public void gtlcore$setJeiSearchText(String searchText) {
        TerminalSearch.setQuery(this.searchField, searchText);
        if (this.config.isUseExternalSearch()) {
            gtlcore$externalExactQuery = searchText;
        }
        if (this.config.isUseExternalSearch() || this.config.isSyncWithExternalSearch()) {
            ItemListMod.setSearchText(TerminalSearch.parse(searchText).text());
        }
    }

    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void gtlcore$searchHint(CallbackInfo ci) {
        TerminalSearch.configure(searchField);
    }

    @ModifyArg(method = "updateSearch",
               remap = false,
               at = @At(value = "INVOKE",
                        target = "Lappeng/client/gui/widgets/AETextField;setTooltipMessage(Ljava/util/List;)V"),
               index = 0)
    private List<Component> gtlcore$searchHelp(List<Component> original) {
        return TerminalSearch.withHelp(original);
    }

    @ModifyArg(method = "updateSearch",
               remap = false,
               at = @At(value = "INVOKE",
                        target = "Lappeng/integration/abstraction/ItemListMod;setSearchText(Ljava/lang/String;)V"),
               index = 0)
    private String gtlcore$syncSearch(String query) {
        TerminalSearch search = TerminalSearch.parse(query);
        return search.exact() ? search.text() : query;
    }

    // JEI receives the plain name. Keep the AE-only prefix until the external search actually changes.
    @ModifyExpressionValue(method = "updateSearch",
                           remap = false,
                           at = @At(value = "INVOKE",
                                    target = "Lappeng/integration/abstraction/ItemListMod;getSearchText()Ljava/lang/String;"))
    private String gtlcore$readExternalSearch(String external) {
        String local = this.config.isUseExternalSearch() ? gtlcore$externalExactQuery : searchField.getValue();
        if (local != null) {
            TerminalSearch search = TerminalSearch.parse(local);
            if (search.exact() && search.text().equalsIgnoreCase(external)) return local;
        }
        gtlcore$externalExactQuery = null;
        return external;
    }

    @ModifyArg(
               method = "renderGridInventoryEntryTooltip",
               at = @At(
                        value = "INVOKE",
                        target = "Lnet/minecraft/client/gui/GuiGraphics;renderComponentTooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;II)V"),
               index = 1)
    private List<Component> gtlcore$appendFluidChemicalFormula(
                                                               List<Component> tooltip, @Local GridInventoryEntry entry) {
        if (entry.getWhat() instanceof AEFluidKey fluidKey) {
            TextUtil.appendChemicalFormulaTooltip(fluidKey.getFluid(), tooltip);
        }
        return tooltip;
    }
}
