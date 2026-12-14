package org.gtlcore.gtlcore.mixin.gtm;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.recipes.PreparedPackRecipes;

import com.gregtechceu.gtceu.data.pack.GTDynamicDataPack;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Mixin(value = GTDynamicDataPack.class, remap = false)
public abstract class GTDynamicDataPackMixin {

    @Shadow
    @Final
    protected static Map<ResourceLocation, byte[]> DATA;

    // GT writes the pack before mounting it. Registry, recipe and advancement readers
    // may enumerate it simultaneously. Publish only the completed index.
    @Unique
    private static volatile Map<String, Map<String, List<ResourceLocation>>> gtlcore$directories;

    @Inject(method = { "clearServer", "addRecipe", "addAdvancement" }, at = @At("RETURN"))
    private static void gtlcore$invalidate(CallbackInfo ci) {
        if (gtlcore$directories != null) {
            gtlcore$directories = null;
            PreparedPackRecipes.invalidate();
        }
    }

    @Unique
    private static Map<String, Map<String, List<ResourceLocation>>> gtlcore$index() {
        var published = gtlcore$directories;
        if (published != null) return published;
        synchronized (DATA) {
            if (gtlcore$directories != null) return gtlcore$directories;
            var index = PreparedPackRecipes.indexAndPublish(DATA);
            gtlcore$directories = index;
            return index;
        }
    }

    // Some addons generate recipes outside their own declared domain. Make those
    // visible to the appropriate fallback manager and keep its pack priority intact.
    @Inject(method = { "getNamespaces", "m_5698_" }, at = @At("RETURN"), cancellable = true)
    private void gtlcore$includeGenerated(PackType type, CallbackInfoReturnable<Set<String>> cir) {
        if (!C2Pack.ENABLED || type != PackType.SERVER_DATA) return;
        var generated = gtlcore$index().keySet();
        if (cir.getReturnValue().containsAll(generated)) return;
        var all = new HashSet<>(cir.getReturnValue());
        all.addAll(generated);
        cir.setReturnValue(all);
    }

    @Inject(method = { "listResources", "m_8031_" }, at = @At("HEAD"), cancellable = true)
    private void gtlcore$listDirectory(PackType type, String namespace, String path,
                                       PackResources.ResourceOutput output, CallbackInfo ci) {
        if (!C2Pack.ENABLED || type != PackType.SERVER_DATA) return;
        ci.cancel();
        var dirs = gtlcore$index().get(namespace);
        if (dirs == null) return;
        String prefix = path.endsWith("/") ? path : path + "/";
        var keys = dirs.get(prefix.substring(0, prefix.indexOf('/')));
        if (keys == null) return;
        var pack = (PackResources) (Object) this;
        for (var key : keys) {
            if (!key.getPath().startsWith(prefix)) continue;
            var stream = pack.getResource(type, key);
            if (stream != null) output.accept(key, stream);
        }
    }
}
