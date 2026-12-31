package org.gtlcore.gtlcore.api.gui;

import org.gtlcore.gtlcore.client.ae2.wireless.TagIngredientDrop;

import com.lowdragmc.lowdraglib.gui.ingredient.IGhostIngredientTarget;
import com.lowdragmc.lowdraglib.gui.ingredient.Target;
import com.lowdragmc.lowdraglib.gui.widget.TextFieldWidget;

import net.minecraft.client.renderer.Rect2i;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** LDLib routes JEI ghost drops separately from drags within a modular UI. */
public class TagDropField extends TextFieldWidget implements IGhostIngredientTarget {

    public enum Mode {
        ITEM,
        FLUID,
        BOTH,
        MATERIAL,
        ID
    }

    private final Supplier<Mode> mode;

    public TagDropField(int x, int y, int width, int height, Supplier<String> value, Consumer<String> changed,
                        Supplier<Mode> mode) {
        super(x, y, width, height, value, changed);
        this.mode = mode;
        if (isRemote()) enableWidgetDrops();
    }

    @OnlyIn(Dist.CLIENT)
    private void enableWidgetDrops() {
        setDraggingConsumer(value -> TagIngredientDrop.accepts(value, mode.get()), null, null, this::acceptDrop);
    }

    @OnlyIn(Dist.CLIENT)
    @Override
    public List<Target> getPhantomTargets(Object ingredient) {
        Mode current = mode.get();
        if (!isActive() || !isVisible() || !TagIngredientDrop.accepts(ingredient, current)) return List.of();
        Rect2i area = toRectangleBox();
        return List.of(new Target() {

            @Override
            public Rect2i getArea() {
                return area;
            }

            @Override
            public void accept(Object value) {
                if (current == mode.get() && isActive() && isVisible()) acceptDrop(value);
            }
        });
    }

    @OnlyIn(Dist.CLIENT)
    private void acceptDrop(Object value) {
        TagIngredientDrop.apply(value, mode.get(), textField, maxStringLength, () -> setFocus(true));
    }
}
