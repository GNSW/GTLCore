package org.gtlcore.gtlcore.mixin.mc;

import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

@Mixin(PackRepository.class)
public abstract class PackRepositoryMixin {

    // Keep C2 above both GTCEu's generated assets and Forge's merged mod resources,
    // because either can be the later pack carrying GTCEu's bundled zh_cn.
    // Wrapping the whole method keeps this reorder after other mods' RETURN injectors.
    @WrapMethod(method = "rebuildSelected")
    private List<Pack> gtlcore$placeC2AfterGtResources(Collection<String> ids, Operation<List<Pack>> original) {
        List<Pack> selected = original.call(ids);
        int c2Index = -1;
        int lastTargetIndex = -1;
        for (int i = 0; i < selected.size(); i++) {
            Pack pack = selected.get(i);
            if ("gtlcore:c2".equals(pack.getId())) {
                c2Index = i;
            } else if ("gtceu:dynamic_assets".equals(pack.getId()) || "mod_resources".equals(pack.getId())) {
                lastTargetIndex = i;
            }
        }
        if (c2Index < 0 || lastTargetIndex < 0 || c2Index > lastTargetIndex) {
            return selected;
        }
        List<Pack> reordered = new ArrayList<>(selected);
        Pack c2 = reordered.remove(c2Index);
        reordered.add(lastTargetIndex, c2);
        return List.copyOf(reordered);
    }
}
