package org.gtlcore.gtlcore.mixin.mc;

import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.List;

@Mixin(PackRepository.class)
public abstract class PackRepositoryMixin {

    // Keep C2 above GTCEu's generated assets without displacing user resource packs.
    @ModifyReturnValue(method = "rebuildSelected", at = @At("RETURN"))
    private List<Pack> gtlcore$placeC2AfterDynamicAssets(List<Pack> selected) {
        int c2Index = -1;
        int dynamicAssetsIndex = -1;
        for (int i = 0; i < selected.size(); i++) {
            Pack pack = selected.get(i);
            if ("gtlcore:c2".equals(pack.getId())) {
                c2Index = i;
            } else if ("gtceu:dynamic_assets".equals(pack.getId())) {
                dynamicAssetsIndex = i;
            }
        }
        if (c2Index < 0 || dynamicAssetsIndex < 0 || c2Index == dynamicAssetsIndex + 1) {
            return selected;
        }
        List<Pack> reordered = new ArrayList<>(selected);
        Pack c2 = reordered.remove(c2Index);
        if (c2Index < dynamicAssetsIndex) {
            dynamicAssetsIndex--;
        }
        reordered.add(dynamicAssetsIndex + 1, c2);
        return List.copyOf(reordered);
    }
}
