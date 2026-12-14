package org.gtlcore.gtlcore.mixin.kjs;

import dev.latvian.mods.kubejs.CommonProperties;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(value = CommonProperties.class, remap = false)
public abstract class CommonPropertiesMixin {

    // All typed getters delegate here. KubeJS keeps explicit values and saves missing keys.
    @ModifyVariable(method = "get(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private String gtlcore$packDefault(String fallback, String key) {
        return switch (key) {
            case "packmode" -> "default";
            case "creativeModeTabIcon" -> "minecraft:purple_dye";
            case "startupErrorReportUrl" -> "";
            case "allowAsyncStreams", "announceReload", "matchJsonRecipes", "startupErrorGUI" -> "true";
            case "hideServerScriptErrors", "ignoreCustomUniqueRecipeIds", "saveDevPropertiesInConfig", "serverOnly" -> "false";
            default -> fallback;
        };
    }
}
