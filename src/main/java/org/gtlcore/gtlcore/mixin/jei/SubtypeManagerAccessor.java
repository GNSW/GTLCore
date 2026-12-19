package org.gtlcore.gtlcore.mixin.jei;

import mezz.jei.library.ingredients.subtypes.SubtypeInterpreters;
import mezz.jei.library.ingredients.subtypes.SubtypeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = SubtypeManager.class, remap = false)
public interface SubtypeManagerAccessor {

    @Accessor("interpreters")
    SubtypeInterpreters gtlcore$interpreters();
}
