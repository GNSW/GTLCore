package org.gtlcore.gtlcore.mixin.mc;

import net.minecraft.world.item.Item;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Item.class)
public interface C2ItemAccessor {

    @Mutable
    @Accessor("maxStackSize")
    void gtlcore$setMaxStackSize(int size);
}
