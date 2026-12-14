package org.gtlcore.gtlcore.mixin.kjs;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import dev.latvian.mods.kubejs.KubeJSPaths;
import dev.latvian.mods.kubejs.script.ScriptManager;
import dev.latvian.mods.kubejs.script.ScriptType;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = ScriptManager.class, remap = false)
public abstract class ScriptManagerMixin {

    @Shadow
    @Final
    public ScriptType scriptType;

    // A fresh install already has the pack content. Don't generate example.js.
    @Inject(method = "loadFromDirectory", at = @At("HEAD"))
    private void gtlcore$prepareScriptDirectory(CallbackInfo ci) {
        KubeJSPaths.dir(scriptType.path);
    }

    // KubeJS clears listeners on unload. Reattach Java callbacks once in each new registration window.
    @Inject(method = "load",
            at = @At(value = "FIELD",
                     target = "Ldev/latvian/mods/kubejs/script/ScriptManager;canListenEvents:Z",
                     opcode = Opcodes.PUTFIELD,
                     ordinal = 0,
                     shift = At.Shift.AFTER))
    private void gtlcore$registerC2(CallbackInfo ci) {
        C2Pack.register(scriptType);
    }
}
