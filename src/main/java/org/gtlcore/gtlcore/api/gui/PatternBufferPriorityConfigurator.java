package org.gtlcore.gtlcore.api.gui;

import org.gtlcore.gtlcore.common.data.GTLMaterials;

import com.gregtechceu.gtceu.api.data.chemical.ChemicalHelper;
import com.gregtechceu.gtceu.api.data.tag.TagPrefix;
import com.gregtechceu.gtceu.api.gui.fancy.IFancyConfigurator;
import com.gregtechceu.gtceu.api.gui.widget.IntInputWidget;

import com.lowdragmc.lowdraglib.gui.texture.IGuiTexture;
import com.lowdragmc.lowdraglib.gui.texture.ItemStackTexture;
import com.lowdragmc.lowdraglib.gui.widget.Widget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;

import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class PatternBufferPriorityConfigurator implements IFancyConfigurator {

    private final Supplier<Integer> getter;
    private final Consumer<Integer> setter;

    public PatternBufferPriorityConfigurator(Supplier<Integer> getter, Consumer<Integer> setter) {
        this.getter = getter;
        this.setter = setter;
    }

    @Override
    public Component getTitle() {
        return Component.translatable("gtceu.gui.pattern_buffer_priority.title");
    }

    @Override
    public IGuiTexture getIcon() {
        return new ItemStackTexture(ChemicalHelper.get(TagPrefix.gear, GTLMaterials.TranscendentMetal));
    }

    @Override
    public List<Component> getTooltips() {
        return List.of(Component.translatable("gtceu.gui.pattern_buffer_priority.tooltip"));
    }

    @Override
    public Widget createConfigurator() {
        // 面板本身会在顶行画 getTitle()，这里不再重复加标题；输入框在内容区垂直居中。
        var group = new WidgetGroup(0, 0, 90, 20);
        group.addWidget(new IntInputWidget(4, 0, 81, 14, getter, setter)
                .setMin(Integer.MIN_VALUE)
                .setHoverTooltips(Component.translatable("gtceu.gui.pattern_buffer_priority.tooltip")));
        return group;
    }
}
