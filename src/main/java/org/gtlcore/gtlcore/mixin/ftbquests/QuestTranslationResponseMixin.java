package org.gtlcore.gtlcore.mixin.ftbquests;

import org.gtlcore.gtlcore.integration.ftbquests.QuestTranslationNetwork;

import net.minecraft.nbt.CompoundTag;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "dev.ftb.mods.ftbquests.net.CreateObjectResponseMessage", remap = false)
public abstract class QuestTranslationResponseMixin {

    @WrapOperation(method = "<init>(Ldev/ftb/mods/ftbquests/quest/QuestObjectBase;Lnet/minecraft/nbt/CompoundTag;Ljava/util/UUID;)V",
                   at = @At(value = "INVOKE",
                            target = "Ldev/ftb/mods/ftbquests/quest/QuestObjectBase;writeData(Lnet/minecraft/nbt/CompoundTag;)V"),
                   remap = false)
    private static void gtlcore$copyObjectTranslations(@Coerce Object object, CompoundTag nbt,
                                                       Operation<Void> original) {
        QuestTranslationNetwork.copiedObject(object);
        original.call(object, nbt);
    }
}
