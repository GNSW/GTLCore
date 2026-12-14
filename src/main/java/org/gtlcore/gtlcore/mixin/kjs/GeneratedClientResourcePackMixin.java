package org.gtlcore.gtlcore.mixin.kjs;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.latvian.mods.kubejs.client.GeneratedClientResourcePack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.io.IOException;
import java.nio.file.Path;
import java.util.stream.Stream;

@Pseudo
@Mixin(value = GeneratedClientResourcePack.class, remap = false)
public abstract class GeneratedClientResourcePackMixin {

    // Only extend the namespace listing. The second list() reads each lang directory.
    @WrapOperation(method = "generate",
                   at = @At(value = "INVOKE",
                            ordinal = 0,
                            target = "Ljava/nio/file/Files;list(Ljava/nio/file/Path;)Ljava/util/stream/Stream;"))
    private Stream<Path> gtlcore$includeTranslations(Path directory, Operation<Stream<Path>> original) throws IOException {
        return C2Pack.namespaces(directory, original.call(directory));
    }
}
