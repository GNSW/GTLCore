package org.gtlcore.gtlcore.mixin.gtm.cover;

import org.gtlcore.gtlcore.api.gui.TagDropField;

import com.gregtechceu.gtceu.api.cover.filter.TagFilter;
import com.gregtechceu.gtceu.api.cover.filter.TagFluidFilter;

import com.lowdragmc.lowdraglib.gui.widget.TextFieldWidget;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.function.Consumer;
import java.util.function.Supplier;

@Mixin(value = TagFilter.class, remap = false)
public abstract class TagFilterGuiMixin {

    @Redirect(method = "openConfigurator", at = @At(value = "NEW", target = "com/lowdragmc/lowdraglib/gui/widget/TextFieldWidget"))
    private TextFieldWidget gtlcore$tagDropField(int x, int y, int width, int height,
                                                 Supplier<String> value, Consumer<String> changed) {
        return new TagDropField(x, y, width, height, value, changed,
                () -> (Object) this instanceof TagFluidFilter ? TagDropField.Mode.FLUID : TagDropField.Mode.ITEM);
    }
}
