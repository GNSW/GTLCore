package org.gtlcore.gtlcore.mixin.kjs;

import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.resource.DelegatingPackResources;
import net.minecraftforge.resource.PathPackResources;
import net.minecraftforge.resource.ResourcePackLoader;

import dev.latvian.mods.kubejs.KubeJSPaths;
import dev.latvian.mods.kubejs.script.ScriptManager;
import dev.latvian.mods.kubejs.script.ScriptType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.Stream;

@Pseudo
@Mixin(value = ScriptManager.class, remap = false)
public abstract class ScriptManagerMixin {

    @Shadow
    @Final
    public ScriptType scriptType;

    // ModernFix builds the directory index lazily on the first listResources
    // call. Warm independent Forge jars in parallel, before the ordered script
    // scan. Never call a third-party pack or run a script on these workers.
    @Inject(method = "loadFromResources", at = @At("HEAD"))
    private void gtlcore$indexPacks(ResourceManager manager, CallbackInfo ci) {
        if (scriptType != ScriptType.SERVER || !ModList.get().isLoaded("modernfix") ||
                ForkJoinPool.getCommonPoolParallelism() < 2)
            return;
        var jars = Collections.newSetFromMap(new IdentityHashMap<PackResources, Boolean>());
        manager.listPacks().flatMap(pack -> pack instanceof DelegatingPackResources group ?
                group.getChildren().stream() : Stream.of(pack))
                .filter(pack -> pack instanceof PathPackResources && pack.getClass().getEnclosingClass() == ResourcePackLoader.class)
                .forEach(jars::add);
        jars.parallelStream().forEach(pack -> {
            var namespaces = pack.getNamespaces(PackType.SERVER_DATA);
            if (!namespaces.isEmpty()) {
                pack.listResources(PackType.SERVER_DATA, namespaces.iterator().next(), "kubejs", (id, source) -> {});
            }
        });
    }

    // A fresh install already has the pack content. Don't generate example.js.
    @Inject(method = "loadFromDirectory", at = @At("HEAD"))
    private void gtlcore$prepareScriptDirectory(CallbackInfo ci) {
        KubeJSPaths.dir(scriptType.path);
    }
}
