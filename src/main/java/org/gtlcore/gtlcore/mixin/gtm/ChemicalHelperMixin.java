package org.gtlcore.gtlcore.mixin.gtm;

import com.gregtechceu.gtceu.api.data.chemical.ChemicalHelper;
import com.gregtechceu.gtceu.api.data.chemical.material.MarkerMaterial;
import com.gregtechceu.gtceu.api.data.chemical.material.stack.UnificationEntry;
import com.gregtechceu.gtceu.api.data.tag.TagPrefix;

import net.minecraft.world.item.ItemStack;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

@Mixin(value = ChemicalHelper.class, remap = false)
public abstract class ChemicalHelperMixin {

    // TagPrefix handlers repeatedly ask for a single representative. Resolve a sole
    // supplier on every call, without copying its list or sharing a mutable stack.
    @Inject(method = "get(Lcom/gregtechceu/gtceu/api/data/chemical/material/stack/UnificationEntry;I)Lnet/minecraft/world/item/ItemStack;",
            at = @At("HEAD"),
            cancellable = true)
    private static void gtlcore$representative(UnificationEntry entry, int count, CallbackInfoReturnable<ItemStack> cir) {
        var suppliers = ChemicalHelper.UNIFICATION_ENTRY_ITEM.get(entry);
        if (suppliers == null || suppliers.size() > 1) return;
        if (suppliers.isEmpty()) {
            cir.setReturnValue(ItemStack.EMPTY);
            return;
        }
        var stack = suppliers.get(0).get().asItem().getDefaultInstance();
        stack.setCount(count);
        cir.setReturnValue(stack);
    }

    // Once drained, removeIf still traverses the whole backing table for every unmapped item.
    @WrapOperation(method = "getUnificationEntry(Lnet/minecraft/world/level/ItemLike;)Lcom/gregtechceu/gtceu/api/data/chemical/material/stack/UnificationEntry;",
                   at = @At(value = "INVOKE", target = "Ljava/util/Set;removeIf(Ljava/util/function/Predicate;)Z"))
    private static boolean gtlcore$drainIfNeeded(Set<?> entries, Predicate<?> predicate, Operation<Boolean> removeIf) {
        return !entries.isEmpty() && removeIf.call(entries, predicate);
    }

    // Reverse lookups drain an unordered set. Prefer the actual lens over its colour alias
    // and the stone over its generic storage block alias. Explicit tags remain unchanged.
    @WrapOperation(method = "lambda$getUnificationEntry$13",
                   at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"))
    private static Object gtlcore$preferPhysicalEntry(Map<?, ?> entries, Object key, Object value,
                                                      Operation<Object> put) {
        if (entries.get(key) instanceof UnificationEntry previous && value instanceof UnificationEntry next) {
            if (previous.tagPrefix == TagPrefix.lens && next.tagPrefix == TagPrefix.lens &&
                    previous.material != null && !(previous.material instanceof MarkerMaterial) &&
                    next.material instanceof MarkerMaterial)
                return previous;
            if (previous.tagPrefix == TagPrefix.rock && next.tagPrefix == TagPrefix.block &&
                    previous.material == next.material)
                return previous;
        }
        return put.call(entries, key, value);
    }
}
