package org.gtlcore.gtlcore.mixin.jei;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.towdium.pinin.elements.Char;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "me.towdium.pinin.PinIn", remap = false)
public abstract class PinInMixin {

    // All JECharacters search trees share a dictionary. Its fallback character
    // is mutable scratch space, including for supplementary Unicode code points.
    @Unique
    private final ThreadLocal<Char.Dummy> gtlcore$scratch = ThreadLocal.withInitial(Char.Dummy::new);

    @ModifyExpressionValue(method = "getChar",
                           at = @At(value = "FIELD",
                                    opcode = Opcodes.GETFIELD,
                                    target = "Lme/towdium/pinin/PinIn;temp:Lme/towdium/pinin/elements/Char$Dummy;"),
                           require = 0)
    private Char.Dummy gtlcore$threadCharacter(Char.Dummy original) {
        return C2Pack.ENABLED ? gtlcore$scratch.get() : original;
    }
}
