package org.gtlcore.gtlcore.mixin.mc;

import net.minecraft.resources.ResourceLocation;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ResourceLocation.class)
public abstract class ResourcePathMixin {

    // In c2 FTB and Iris both install cancellable callbacks on every character.
    // Keep the whole-path hooks and ask the modded validator about every extension.
    @WrapOperation(method = "isValidPath",
                   at = @At(value = "INVOKE",
                            target = "Lnet/minecraft/resources/ResourceLocation;validPathChar(C)Z"))
    private static boolean gtlcore$pathCharacter(char c, Operation<Boolean> original) {
        return c >= 'a' && c <= 'z' || c >= '0' && c <= '9' ||
                c == '_' || c == '/' || c == '-' || c == '.' || original.call(c);
    }
}
