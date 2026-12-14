package org.gtlcore.gtlcore.mixin.kjs;

import dev.latvian.mods.kubejs.CommonProperties;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Pseudo
@Mixin(value = CommonProperties.class, remap = false)
public abstract class CommonPropertiesMixin {

    @ModifyArg(method = "<init>",
               index = 1,
               at = @At(value = "INVOKE",
                        target = "Ldev/latvian/mods/kubejs/CommonProperties;get(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;"))
    private String gtlcore$packDefault(String key, String fallback) {
        return "packmode".equals(key) ? "default" : fallback;
    }
}
