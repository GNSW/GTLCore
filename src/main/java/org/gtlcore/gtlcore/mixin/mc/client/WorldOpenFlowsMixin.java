package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.client.WorldEntryClasses;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldOpenFlows.class)
public abstract class WorldOpenFlowsMixin {

    @Inject(method = "doLoadLevel(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;ZZZ)V",
            at = @At("HEAD"),
            remap = false)
    private void gtlcore$prepareEntry(CallbackInfo ci) {
        if (C2Pack.ENABLED) WorldEntryClasses.prepare();
    }
}
