package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import net.minecraftforge.common.ForgeConfigSpec;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Pseudo
@Mixin(targets = "com.snowshock35.jeiintegration.TooltipEventHandler", remap = false)
public abstract class IntegrationTooltipMixin {

    @Unique
    private List<ForgeConfigSpec.ConfigValue<?>> gtlcore$modes;

    @Shadow
    private static boolean isShiftKeyDown() {
        throw new AssertionError();
    }

    @Shadow
    private static boolean isDebugMode() {
        throw new AssertionError();
    }

    // The optional plugin formats NBT, tags and fuel times for every JEI search
    // entry, then checks visibility. Bind its nine live settings once per handler.
    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void gtlcore$bindModes(CallbackInfo ci) {
        if (!C2Pack.ENABLED) return;
        try {
            var field = getClass().getDeclaredField("config");
            if (!field.trySetAccessible()) return;
            Object config = field.get(this);
            if (config == null) return;
            var modes = new ArrayList<ForgeConfigSpec.ConfigValue<?>>();
            for (var option : config.getClass().getFields()) {
                if (option.getName().endsWith("TooltipMode") && option.get(config) instanceof ForgeConfigSpec.ConfigValue<?> value) {
                    modes.add(value);
                }
            }
            if (modes.size() == 9) gtlcore$modes = List.copyOf(modes);
        } catch (ReflectiveOperationException | SecurityException ignored) {
            // A different version can still run its normal tooltip handler.
        }
    }

    @Inject(method = "onItemTooltip", at = @At("HEAD"), cancellable = true, require = 0)
    private void gtlcore$skipInvisible(CallbackInfo ci) {
        if (gtlcore$modes == null) return;
        boolean shift = false;
        for (var option : gtlcore$modes) {
            Object mode = option.get();
            if ("disabled".equals(mode)) continue;
            if ("onShift".equals(mode)) {
                shift = true;
            } else if ("onDebug".equals(mode)) {
                if (isDebugMode()) return;
            } else if ("onShiftAndDebug".equals(mode)) {
                if (isDebugMode()) shift = true;
            } else {
                return;
            }
        }
        if (!shift || !isShiftKeyDown()) ci.cancel();
    }
}
