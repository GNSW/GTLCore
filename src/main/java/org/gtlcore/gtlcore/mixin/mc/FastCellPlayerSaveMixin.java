package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.File;
import java.io.IOException;

@Mixin(PlayerDataStorage.class)
public abstract class FastCellPlayerSaveMixin {

    // Forge's SaveToFile event fires after the player file has already been replaced.
    @WrapOperation(method = "save",
                   at = @At(value = "INVOKE",
                            target = "Lnet/minecraft/Util;safeReplaceFile(Ljava/io/File;Ljava/io/File;Ljava/io/File;)V"))
    private void gtlcore$checkpointFastCells(File player, File replacement, File backup, Operation<Void> original,
                                             @Share("replacing") LocalBooleanRef replacing) throws IOException {
        replacing.set(true);
        var store = GTLCore.STORAGE_INSTANCE.fastCells();
        if (store == null) {
            original.call(player, replacement, backup);
        } else if (!store.savePlayer(player.toPath(), replacement.toPath(), backup.toPath(), () -> original.call(player, replacement, backup))) {
            // PlayerDataStorage catches this before Forge's SaveToFile event.
            throw new IOException("Fast cell checkpoint incomplete for " + player);
        }
    }

    @Inject(method = "save",
            at = @At(value = "INVOKE", target = "Lorg/slf4j/Logger;warn(Ljava/lang/String;Ljava/lang/Object;)V", remap = false))
    private void gtlcore$failedSerialization(Player player, CallbackInfo ci, @Share("replacing") LocalBooleanRef replacing) {
        var store = GTLCore.STORAGE_INSTANCE.fastCells();
        if (store != null && !replacing.get()) store.playerSerializationFailed(player.getUUID());
    }

    @Inject(method = "load", at = @At("HEAD"))
    private void gtlcore$resolveFastCellSave(Player player, CallbackInfoReturnable<CompoundTag> cir) {
        var store = GTLCore.STORAGE_INSTANCE.fastCells();
        if (store != null) store.beforePlayerLoad(player.getUUID());
    }
}
