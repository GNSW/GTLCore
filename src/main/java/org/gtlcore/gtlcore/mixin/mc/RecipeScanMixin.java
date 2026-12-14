package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.recipes.PreparedPackRecipes;

import com.gregtechceu.gtceu.data.pack.GTDynamicDataPack;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.BufferedReader;
import java.io.Reader;
import java.util.Map;

@Mixin(SimpleJsonResourceReloadListener.class)
public abstract class RecipeScanMixin {

    @Inject(method = "scanDirectory", at = @At("HEAD"))
    private static void gtlcore$claim(ResourceManager manager, String path, Gson gson, Map<ResourceLocation, JsonElement> result,
                                      CallbackInfo ci, @Share("prepared") LocalRef<PreparedPackRecipes> local) {
        if (C2Pack.ENABLED && "recipes".equals(path)) local.set(PreparedPackRecipes.claim(gson));
    }

    // The pack manager still selects the winning resource and determines encounter order.
    // A slow worker, a pack override, or another reader always uses the original parser.
    @WrapOperation(method = "scanDirectory",
                   at = @At(value = "INVOKE",
                            target = "Lnet/minecraft/server/packs/resources/Resource;openAsReader()Ljava/io/BufferedReader;"))
    private static BufferedReader gtlcore$reader(Resource resource, Operation<BufferedReader> open,
                                                 @Local(ordinal = 0) ResourceLocation file,
                                                 @Share("prepared") LocalRef<PreparedPackRecipes> local) {
        var prepared = local.get();
        if (prepared != null && resource.source().getClass() == GTDynamicDataPack.class) {
            var reader = prepared.take(file);
            if (reader != null) return reader;
        }
        return open.call(resource);
    }

    @WrapOperation(method = "scanDirectory",
                   at = @At(value = "INVOKE",
                            target = "Lnet/minecraft/util/GsonHelper;fromJson(Lcom/google/gson/Gson;Ljava/io/Reader;Ljava/lang/Class;)Ljava/lang/Object;"))
    private static Object gtlcore$read(Gson gson, Reader reader, Class<?> type, Operation<Object> parse) {
        if (type == JsonElement.class && reader instanceof PreparedPackRecipes.DecodedReader prepared) return prepared.json();
        return parse.call(gson, reader, type);
    }

    @Inject(method = "scanDirectory", at = @At("RETURN"))
    private static void gtlcore$finish(CallbackInfo ci, @Share("prepared") LocalRef<PreparedPackRecipes> local) {
        if (local.get() != null) local.get().finish();
    }
}
