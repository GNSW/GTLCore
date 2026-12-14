package org.gtlcore.gtlcore.mixin.jei;

import mezz.jei.api.ingredients.subtypes.ISubtypeManager;
import mezz.jei.library.plugins.vanilla.ingredients.ItemStackHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ItemStackHelper.class, remap = false)
public interface ItemStackHelperAccessor {

    @Accessor("subtypeManager")
    ISubtypeManager gtlcore$subtypeManager();
}
