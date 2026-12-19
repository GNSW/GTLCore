package org.gtlcore.gtlcore.mixin.kjs;

import dev.latvian.mods.kubejs.client.ClientProperties;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(value = ClientProperties.class, remap = false)
public abstract class ClientPropertiesMixin {

    // All typed getters delegate here. KubeJS keeps explicit values and saves missing keys.
    @ModifyVariable(method = "get(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private String gtlcore$packDefault(String fallback, String key) {
        return switch (key) {
            case "title" -> "GregTech Leisure";
            case "backgroundColor" -> "2E3440";
            case "barColor", "barBorderColor", "fmlLogColor", "fmlMemoryColor" -> "ECEFF4";
            case "menuBackgroundBrightness" -> "64";
            case "menuInnerBackgroundBrightness" -> "32";
            case "menuBackgroundScale" -> "32.0";
            case "blurScaledPackIcon" -> "true";
            case "disableRecipeBook", "exportAtlases", "overrideColors", "showTagNames" -> "false";
            default -> fallback;
        };
    }
}
