package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2OriginalRecipes;
import org.gtlcore.gtlcore.integration.kjs.recipes.PreparedPackRecipes;

import com.gregtechceu.gtceu.data.pack.GTDynamicDataPack;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.crafting.RecipeManager;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.latvian.mods.kubejs.bindings.event.ServerEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.BufferedReader;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ForkJoinTask;

@Mixin(SimpleJsonResourceReloadListener.class)
public abstract class RecipeScanMixin implements C2OriginalRecipes.ScanOwner {

    @Unique
    private ResourceManager gtlcore$scanSource;
    @Unique
    private ForkJoinTask<C2OriginalRecipes.Scan> gtlcore$scan;

    @Override
    public void gtlcore$attachScan(ResourceManager resources, ForkJoinTask<C2OriginalRecipes.Scan> task) {
        gtlcore$scanSource = resources;
        gtlcore$scan = task;
    }

    @Inject(method = "prepare(Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)Ljava/util/Map;",
            at = @At("HEAD"),
            cancellable = true)
    private void gtlcore$useScan(ResourceManager resources, ProfilerFiller profiler,
                                 CallbackInfoReturnable<Map<ResourceLocation, JsonElement>> cir) {
        var task = gtlcore$scan;
        if (task == null) return;
        boolean same = gtlcore$scanSource == resources;
        gtlcore$scanSource = null;
        gtlcore$scan = null;
        if (same) cir.setReturnValue(task.join());
    }

    @WrapOperation(method = "prepare(Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)Ljava/util/Map;",
                   at = @At(value = "NEW", target = "()Ljava/util/HashMap;"))
    private HashMap<ResourceLocation, JsonElement> gtlcore$startDecode(Operation<HashMap<ResourceLocation, JsonElement>> create) {
        if (C2Pack.ENABLED && (Object) this instanceof RecipeManager && !ServerEvents.RECIPES.hasListeners()) {
            return new C2OriginalRecipes.Scan();
        }
        return create.call();
    }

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
    private static void gtlcore$finish(ResourceManager manager, String path, Gson gson, Map<ResourceLocation, JsonElement> result,
                                       CallbackInfo ci, @Share("prepared") LocalRef<PreparedPackRecipes> local) {
        if (local.get() != null) local.get().finish();
        if (result instanceof C2OriginalRecipes.Scan scan) scan.finish();
    }
}
