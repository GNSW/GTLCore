package org.gtlcore.gtlcore.mixin.mc;

import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraftforge.common.crafting.conditions.ICondition;

import com.google.gson.Gson;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RecipeManager.class)
public interface RecipeGsonAccessor {

    @Accessor(value = "context", remap = false)
    ICondition.IContext gtlcore$conditions();

    @Accessor("GSON")
    static Gson gtlcore$recipeGson() {
        throw new AssertionError();
    }
}
