package org.gtlcore.gtlcore.mixin.ldlib.client;

import org.gtlcore.gtlcore.integration.jei.RecipeWidgetMetadata;

import com.lowdragmc.lowdraglib.gui.editor.runtime.PersistedParser;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

@Mixin(value = PersistedParser.class, remap = false)
public abstract class PersistedParserMixin {

    @WrapOperation(method = "deserializeNBT",
                   at = @At(value = "INVOKE", target = "Ljava/lang/Class;getMethods()[Ljava/lang/reflect/Method;"))
    private static Method[] gtlcore$recipeSetters(Class<?> type, Operation<Method[]> original) {
        return RecipeWidgetMetadata.setters(type, original::call);
    }

    @WrapOperation(method = "deserializeNBT",
                   at = @At(value = "INVOKE", target = "Ljava/lang/Class;getDeclaredFields()[Ljava/lang/reflect/Field;"))
    private static Field[] gtlcore$recipeFields(Class<?> type, Operation<Field[]> original) {
        return RecipeWidgetMetadata.fields(type, original::call);
    }
}
