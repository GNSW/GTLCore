package org.gtlcore.gtlcore.mixin.mc;

import net.minecraft.world.item.crafting.RecipeManager;

import com.google.gson.Gson;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RecipeManager.class)
public interface RecipeGsonAccessor {

    @Accessor("GSON")
    static Gson gtlcore$recipeGson() {
        throw new AssertionError();
    }
}
