package org.gtlcore.gtlcore.mixin.gtm.client;

import com.gregtechceu.gtceu.common.machine.storage.CreativeChestMachine;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(CreativeChestMachine.class)
public class CreativeChestUIMixin {

    @ModifyArg(method = "createUIWidget",
               at = @At(value = "INVOKE",
                        target = "Lcom/lowdragmc/lowdraglib/gui/widget/LabelWidget;<init>(IILjava/lang/String;)V"),
               index = 2,
               remap = false)
    private String gtlcore$useItemsPerCycleLabel(String key) {
        // GTCEu 的 zh_cn 覆盖项把 ipc 写成了流体，且它的语言包会盖过同名资源，这里改用独立键。
        return "gtceu.creative.chest.ipc".equals(key) ? "gtlcore.creative.chest.ipc" : key;
    }
}
