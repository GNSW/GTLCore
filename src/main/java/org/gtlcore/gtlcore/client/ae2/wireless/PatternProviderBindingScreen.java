package org.gtlcore.gtlcore.client.ae2.wireless;

import org.gtlcore.gtlcore.integration.ae2.pattern.PatternProviderBindings;
import org.gtlcore.gtlcore.integration.ae2.pattern.PatternQuickUploadMetadata;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import appeng.client.gui.Icon;
import appeng.client.gui.widgets.IconButton;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

public final class PatternProviderBindingScreen extends PatternListScreen<ResourceLocation> {

    private static final Component TITLE = Component.translatable("gui.gtlcore.provider.bindings");
    private static final int FOOTER = 24;
    private final PatternProviderBindings.Menu menu;
    private final Set<ResourceLocation> selection;

    public static IconButton button(PatternProviderBindings.Menu menu) {
        return new IconButton(btn -> Minecraft.getInstance().pushGuiLayer(new PatternProviderBindingScreen(menu))) {

            @Override
            protected Icon getIcon() {
                return Icon.PATTERN_TERMINAL_ALL;
            }

            @Override
            public List<Component> getTooltipMessage() {
                return List.of(TITLE, Component.translatable("gui.gtlcore.provider.hint"));
            }
        };
    }

    private PatternProviderBindingScreen(PatternProviderBindings.Menu menu) {
        super(TITLE, types(menu), FOOTER);
        this.menu = menu;
        selection = PatternProviderBindings.decode(menu.gtlcore$bindingData());
    }

    private static List<Row<ResourceLocation>> types(PatternProviderBindings.Menu menu) {
        var selected = PatternProviderBindings.decode(menu.gtlcore$bindingData());
        return PatternProviderBindings.availableTypes().stream()
                .map(id -> new Row<>(id, PatternQuickUploadMetadata.recipeTypeName(id), Component.empty(), id, recipeIcon(id)))
                .sorted(Comparator.comparing((Row<ResourceLocation> row) -> !selected.contains(row.value()))
                        .thenComparing(row -> row.name().getString(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Override
    protected void init() {
        super.init();
        int y = bottom - FOOTER - PADDING + 4;
        int saveWidth = INNER / 3;
        addRenderableWidget(WirelessAeStyle.button(left + PADDING, y, INNER - saveWidth - 4,
                Component.translatable("gui.gtlcore.provider.reset"), button -> selection.clear()));
        addRenderableWidget(WirelessAeStyle.button(left + PADDING + INNER - saveWidth, y, saveWidth,
                Component.translatable("gui.gtlcore.provider.save"), button -> {
                    menu.gtlcore$saveBindings(PatternProviderBindings.encode(selection));
                    onClose();
                }));
    }

    @Override
    protected Component subtitle() {
        return selection.isEmpty() ? Component.translatable("gui.gtlcore.provider.auto_hint") :
                Component.translatable("gui.gtlcore.provider.selected", selection.size());
    }

    @Override
    protected void choose(ResourceLocation type) {
        if (!selection.remove(type)) selection.add(type);
    }

    @Override
    protected boolean selected(ResourceLocation type) {
        return selection.contains(type);
    }
}
