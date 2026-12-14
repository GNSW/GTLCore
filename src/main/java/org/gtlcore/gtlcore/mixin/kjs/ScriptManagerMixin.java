package org.gtlcore.gtlcore.mixin.kjs;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;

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

    // KubeJS clears listeners on unload. Reattach Java callbacks once in each new registration window.
    @Inject(method = "load",
            at = @At(value = "FIELD",
                     target = "Ldev/latvian/mods/kubejs/script/ScriptManager;canListenEvents:Z",
                     opcode = Opcodes.PUTFIELD,
                     ordinal = 0,
                     shift = At.Shift.AFTER))
    private void gtlcore$registerC2(CallbackInfo ci) {
        if (C2Pack.ENABLED) C2Pack.register(scriptType);
    }
}
