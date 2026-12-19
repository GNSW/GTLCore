package org.gtlcore.gtlcore.mixin.mc.client;

import org.gtlcore.gtlcore.client.preview.PreviewLifecycle;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.server.network.ServerConnectionListener;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

@Mixin(Minecraft.class)
public abstract class PreviewReloadMixin {

    // The ordinary render task queue only drains after doWorldLoad returns. Use the
    // integrated-server wait directly, once the level progress listener exists.
    @Inject(method = "doWorldLoad",
            at = @At(value = "INVOKE",
                     shift = At.Shift.AFTER,
                     target = "Lnet/minecraft/client/Minecraft;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"))
    private void gtlcore$warmPatterns(CallbackInfo ci) {
        if (!C2Pack.ENABLED) return;
        PreviewLifecycle.preparePatterns();
        // The integrated server is creating levels on its own thread. Initialize
        // Netty's lazy groups here, without binding a channel or starting login.
        ServerConnectionListener.SERVER_EVENT_GROUP.get();
        Connection.LOCAL_WORKER_GROUP.get();
    }

    @Inject(method = "reloadResourcePacks()Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"))
    private void gtlcore$cancelBeforeReload(CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        PreviewLifecycle.beginReload();
    }

    @Inject(method = "reloadResourcePacks()Ljava/util/concurrent/CompletableFuture;", at = @At("RETURN"))
    private void gtlcore$resumeAfterReload(CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        cir.getReturnValue().whenComplete((ignored, error) -> Minecraft.getInstance().execute(PreviewLifecycle::endReload));
    }
}
