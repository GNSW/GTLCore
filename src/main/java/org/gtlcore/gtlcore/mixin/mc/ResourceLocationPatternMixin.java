package org.gtlcore.gtlcore.mixin.mc;

import net.minecraft.util.ResourceLocationPattern;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

@Mixin(ResourceLocationPattern.class)
public abstract class ResourceLocationPatternMixin {

    // Pattern.asPredicate() uses find(), including for unanchored filters. Reuse
    // only per-thread matching state, never the resource names or match results.
    @ModifyArg(method = "<init>",
               require = 2,
               at = @At(value = "INVOKE",
                        target = "Ljava/util/Optional;map(Ljava/util/function/Function;)Ljava/util/Optional;"))
    private Function<Pattern, Predicate<String>> gtlcore$matcher(Function<Pattern, Predicate<String>> original) {
        return pattern -> {
            var matchers = ThreadLocal.withInitial(() -> pattern.matcher(""));
            return text -> {
                var matcher = matchers.get();
                try {
                    return matcher.reset(text).find();
                } finally {
                    matcher.reset("");
                }
            };
        };
    }
}
