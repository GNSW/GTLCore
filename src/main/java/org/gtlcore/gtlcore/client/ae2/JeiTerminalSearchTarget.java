package org.gtlcore.gtlcore.client.ae2;

import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.Rect2i;

import appeng.client.gui.widgets.AETextField;

import java.util.List;
import java.util.function.Consumer;

public interface JeiTerminalSearchTarget {

    void gtlcore$setJeiSearchText(String searchText);

    List<SearchField> gtlcore$jeiSearchFields();

    record SearchField(EditBox widget, Rect2i area, Consumer<String> setText) {

        public SearchField(AETextField field, Consumer<String> setText) {
            this(field, field.getTooltipArea(), setText);
        }

        public SearchField(AETextField field) {
            this(field, text -> TerminalSearch.setQuery(field, text));
        }

        public boolean acceptsDrop() {
            return widget.visible && widget.active;
        }
    }
}
