package org.gtlcore.gtlcore.integration.jei;

import org.gtlcore.gtlcore.client.ae2.JeiTerminalSearchTarget;
import org.gtlcore.gtlcore.client.ae2.JeiTerminalSearchTarget.SearchField;
import org.gtlcore.gtlcore.client.ae2.TerminalSearch;
import org.gtlcore.gtlcore.client.ae2.wireless.MEChamberManagerTerminalScreen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;

import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.ingredients.ITypedIngredient;

import java.util.ArrayList;
import java.util.List;

public final class TerminalSearchDragHandler implements IGhostIngredientHandler<Screen> {

    private final JeiTerminalSearchTarget terminal;
    private final List<SearchField> fields;

    private TerminalSearchDragHandler(JeiTerminalSearchTarget terminal) {
        this.terminal = terminal;
        this.fields = terminal.gtlcore$jeiSearchFields();
    }

    public static List<IGhostIngredientHandler<Screen>> handlers(JeiTerminalSearchTarget terminal,
                                                                 List<IGhostIngredientHandler<Screen>> original) {
        var search = new TerminalSearchDragHandler(terminal);
        List<IGhostIngredientHandler<Screen>> handlers = new ArrayList<>();
        handlers.add(search);
        if (terminal instanceof MEChamberManagerTerminalScreen) {
            // The chamber screen has its own slot handler. Generic handlers also expose its hidden number fields.
            original.stream().filter(GTLJEIPlugin.CHAMBER_GHOST_HANDLER::equals).findFirst().ifPresent(handlers::add);
        } else {
            for (var handler : original) {
                handlers.add(new NonSearchTargets(handler, search.fields));
            }
        }
        return handlers;
    }

    @Override
    public <I> List<Target<I>> getTargetsTyped(Screen screen, ITypedIngredient<I> ingredient, boolean doStart) {
        var name = JeiMeInventoryTooltip.toSearchText(ingredient);
        if (name.isEmpty()) return List.of();
        String query = TerminalSearch.exactQuery(name.get());
        List<Target<I>> targets = new ArrayList<>();
        for (SearchField field : fields) {
            if (!field.acceptsDrop()) continue;
            targets.add(new Target<>() {

                @Override
                public Rect2i getArea() {
                    return field.area();
                }

                @Override
                public void accept(I ingredient) {
                    // The screen can be resized or covered by a configurator during a drag.
                    for (SearchField current : terminal.gtlcore$jeiSearchFields()) {
                        if (current.widget() == field.widget() && current.acceptsDrop()) {
                            current.setText().accept(query);
                            return;
                        }
                    }
                }
            });
        }
        return targets;
    }

    @Override
    public boolean shouldHighlightTargets() {
        return false;
    }

    @Override
    public void onComplete() {}

    private record NonSearchTargets(IGhostIngredientHandler<Screen> delegate,
                                    List<SearchField> fields)
            implements IGhostIngredientHandler<Screen> {

        @Override
        public <I> List<Target<I>> getTargetsTyped(Screen screen, ITypedIngredient<I> ingredient, boolean doStart) {
            return delegate.getTargetsTyped(screen, ingredient, doStart).stream()
                    .filter(target -> !isSearchField(target.getArea())).toList();
        }

        private boolean isSearchField(Rect2i area) {
            int x = area.getX() + area.getWidth() / 2;
            int y = area.getY() + area.getHeight() / 2;
            return fields.stream().anyMatch(field -> field.area().contains(x, y));
        }

        @Override
        public boolean shouldHighlightTargets() {
            return delegate.shouldHighlightTargets();
        }

        @Override
        public void onComplete() {
            delegate.onComplete();
        }

        @Override
        public <I> boolean quickMove(Screen screen, ITypedIngredient<I> ingredient) {
            return delegate.quickMove(screen, ingredient);
        }
    }
}
