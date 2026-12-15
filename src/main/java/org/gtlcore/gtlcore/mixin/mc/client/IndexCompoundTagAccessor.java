package org.gtlcore.gtlcore.mixin.mc.client;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.Map;

@Mixin(CompoundTag.class)
public interface IndexCompoundTagAccessor {

    @Accessor("tags")
    Map<String, Tag> gtlcore$entries();

    @Invoker("<init>")
    static CompoundTag gtlcore$create(Map<String, Tag> entries) {
        throw new AssertionError();
    }
}
