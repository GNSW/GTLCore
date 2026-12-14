package org.gtlcore.gtlcore.mixin.jei;

import mezz.jei.api.ingredients.subtypes.ISubtypeInterpreter;
import mezz.jei.library.ingredients.subtypes.SubtypeInterpreters;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(value = SubtypeInterpreters.class, remap = false)
public interface SubtypeInterpretersAccessor {

    @Accessor("map")
    Map<Object, ISubtypeInterpreter<?>> gtlcore$map();
}
