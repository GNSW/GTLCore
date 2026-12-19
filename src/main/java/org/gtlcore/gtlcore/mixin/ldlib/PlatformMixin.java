package org.gtlcore.gtlcore.mixin.ldlib;

import com.lowdragmc.lowdraglib.Platform;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = Platform.class, remap = false)
public abstract class PlatformMixin {

    // On a physical client LDLib only checks the client connection. It can still be
    // present while the integrated server drains its queue after stopping. A pending
    // sync packet would call getChunk() and load the chunk again just to send it.
    @ModifyReturnValue(method = "isServerNotSafe", at = @At("RETURN"))
    private static boolean gtlcore$stoppedServer(boolean unsafe) {
        if (unsafe) return true;
        var server = Platform.getMinecraftServer();
        return server != null && server.isStopped();
    }
}
