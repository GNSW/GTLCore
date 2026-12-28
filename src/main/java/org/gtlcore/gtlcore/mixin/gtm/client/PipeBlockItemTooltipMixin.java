package org.gtlcore.gtlcore.mixin.gtm.client;

import com.gregtechceu.gtceu.api.item.PipeBlockItem;
import com.gregtechceu.gtceu.common.block.CableBlock;
import com.gregtechceu.gtceu.common.block.DuctPipeBlock;
import com.gregtechceu.gtceu.common.block.LaserPipeBlock;
import com.gregtechceu.gtceu.common.block.OpticalPipeBlock;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #75
 * (https://github.com/GregTech-Odyssey/GregTech-Modern/pull/75), licensed under LGPL-3.0.
 * Adapted for GTCEu 1.4.4: the upstream PR introduces a block-level tune tool; here the
 * existing 1.4.4 pipe block types select the tooltip key, with GTLCore-localized wording
 * for laser pipes, optical cables and the wrench's blocked-face operation.
 */
@Mixin(PipeBlockItem.class)
public abstract class PipeBlockItemTooltipMixin {

    @ModifyArg(method = "appendHoverText",
               at = @At(value = "INVOKE",
                        target = "Lnet/minecraft/network/chat/Component;translatable(Ljava/lang/String;)Lnet/minecraft/network/chat/MutableComponent;"),
               index = 0)
    private String gtlcore$pipeTooltipKey(String key) {
        if (!"gtceu.tool_action.wire_cutter.connect".equals(key)) return key;
        // 1.4.4 only overrides getPipeTuneTool to WIRE_CUTTER for cable, laser and optical
        // block entities; item, fluid and duct pipes keep the PipeBlockEntity default (wrench).
        // DuctPipeBlockEntity disables blocked faces, so sneak-click there is an ordinary
        // connect/disconnect toggle, not the blocked-face toggle available on item/fluid pipes.
        var block = ((PipeBlockItem) (Object) this).getBlock();
        if (block instanceof CableBlock) return key;
        if (block instanceof LaserPipeBlock) return "tooltip.gtlcore.pipe.wire_cutter.laser";
        if (block instanceof OpticalPipeBlock) return "tooltip.gtlcore.pipe.wire_cutter.optical";
        if (block instanceof DuctPipeBlock) return "tooltip.gtlcore.pipe.wrench.basic";
        return "tooltip.gtlcore.pipe.wrench.blockable";
    }
}
