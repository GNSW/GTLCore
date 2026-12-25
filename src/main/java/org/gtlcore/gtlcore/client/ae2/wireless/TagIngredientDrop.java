package org.gtlcore.gtlcore.client.ae2.wireless;

import org.gtlcore.gtlcore.api.gui.TagDropField.Mode;

import com.lowdragmc.lowdraglib.LDLib;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import mezz.jei.api.ingredients.ITypedIngredient;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

public final class TagIngredientDrop {

    private TagIngredientDrop() {}

    record Choice(Component group, String value, boolean registryId) {}

    private static Object unwrap(Object value) {
        if (LDLib.isJeiLoaded() && value instanceof ITypedIngredient<?> typed) value = typed.getIngredient();
        if (value instanceof GenericStack stack) value = stack.what();
        if (value instanceof AEItemKey item) return item.toStack();
        if (value instanceof AEFluidKey fluid) return fluid.getFluid();
        if (value instanceof FluidStack fluid && !fluid.isEmpty()) return fluid.getFluid();
        if (value instanceof com.lowdragmc.lowdraglib.side.fluid.FluidStack fluid && !fluid.isEmpty()) return fluid.getFluid();
        return value;
    }

    public static boolean accepts(Object ingredient, Mode mode) {
        Object value = unwrap(ingredient);
        if (value instanceof ItemStack stack && !stack.isEmpty()) {
            return mode != Mode.FLUID || FluidUtil.getFluidContained(stack).isPresent();
        }
        return mode != Mode.ITEM && value instanceof Fluid;
    }

    public static void apply(Object ingredient, Mode mode, EditBox field, int limit, Runnable focus) {
        Object value = unwrap(ingredient);
        List<Choice> choices = new ArrayList<>();
        if (value instanceof ItemStack stack && !stack.isEmpty()) {
            if (mode != Mode.FLUID) {
                addChoices(choices, mode, BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                        "gui.gtlcore.tag_drop.item", stack.getTags());
            }
            if (mode != Mode.ITEM && mode != Mode.ID) {
                FluidUtil.getFluidContained(stack).ifPresent(fluid -> addFluid(choices, mode, fluid.getFluid()));
            }
        } else if (value instanceof Fluid fluid && mode != Mode.ITEM) {
            addFluid(choices, mode, fluid);
        }

        Consumer<Choice> insert = choice -> {
            // Registry IDs retain the recipe browser's original whole-field replacement.
            int retained = choice.registryId() ? 0 : field.getValue().length() - field.getHighlighted().length();
            if (choice.value().length() > limit - retained) {
                TagChoiceScreen.notice("gui.gtlcore.tag_drop.too_long");
                return;
            }
            focus.run();
            if (choice.registryId()) field.setValue(choice.value());
            else field.insertText(choice.value());
        };
        if (choices.isEmpty()) {
            TagChoiceScreen.notice("gui.gtlcore.tag_drop.empty");
        } else if (choices.size() == 1) {
            insert.accept(choices.get(0));
        } else {
            Minecraft.getInstance().pushGuiLayer(new TagChoiceScreen(choices, insert));
        }
    }

    private static void addFluid(List<Choice> choices, Mode mode, Fluid fluid) {
        addChoices(choices, mode, BuiltInRegistries.FLUID.getKey(fluid).toString(),
                "gui.gtlcore.tag_drop.fluid", fluid.defaultFluidState().getTags());
    }

    private static void addChoices(List<Choice> choices, Mode mode, String id, String group,
                                   Stream<? extends TagKey<?>> tags) {
        if (mode == Mode.MATERIAL || mode == Mode.ID) {
            choices.add(new Choice(Component.translatable(group + "_id"), id, true));
        }
        if (mode != Mode.ID) {
            Component label = Component.translatable(group);
            tags.map(tag -> tag.location().toString()).sorted()
                    .forEach(tag -> choices.add(new Choice(label, tag, false)));
        }
    }
}
