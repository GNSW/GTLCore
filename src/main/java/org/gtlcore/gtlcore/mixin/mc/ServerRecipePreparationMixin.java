package org.gtlcore.gtlcore.mixin.mc;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2OriginalRecipes;

import net.minecraft.commands.Commands;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraftforge.server.ServerLifecycleHooks;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.latvian.mods.kubejs.bindings.event.ServerEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.ForkJoinPool;

@Mixin(ReloadableServerResources.class)
public abstract class ServerRecipePreparationMixin {

    // The pack stack and world registries are complete at this point. Overlap
    // vanilla's read-only recipe scan with command registration. The owning
    // manager still applies the results after tags, at its normal reload barrier.
    @WrapOperation(method = "loadResources", at = @At(value = "NEW", target = "net/minecraft/server/ReloadableServerResources"))
    private static ReloadableServerResources gtlcore$scanDuringCommands(RegistryAccess.Frozen registries,
                                                                        FeatureFlagSet features,
                                                                        Commands.CommandSelection selection, int permission,
                                                                        Operation<ReloadableServerResources> create,
                                                                        @Local(argsOnly = true) ResourceManager packs) {
        if (!C2Pack.ENABLED || ServerLifecycleHooks.getCurrentServer() != null || ServerEvents.RECIPES.hasListeners() ||
                ForkJoinPool.getCommonPoolParallelism() < 2) {
            return create.call(registries, features, selection, permission);
        }
        var loader = ReloadableServerResources.class.getClassLoader();
        var task = ForkJoinPool.commonPool().submit(() -> {
            var worker = Thread.currentThread();
            var previous = worker.getContextClassLoader();
            try {
                worker.setContextClassLoader(loader);
                var result = new C2OriginalRecipes.Scan();
                SimpleJsonResourceReloadListener.scanDirectory(packs, "recipes", RecipeGsonAccessor.gtlcore$recipeGson(), result);
                return result;
            } finally {
                worker.setContextClassLoader(previous);
            }
        });
        try {
            var resources = create.call(registries, features, selection, permission);
            ((C2OriginalRecipes.ScanOwner) resources.getRecipeManager()).gtlcore$attachScan(packs, task);
            return resources;
        } catch (RuntimeException | Error failure) {
            // The pack manager can be closed immediately if a command hook fails.
            task.quietlyJoin();
            throw failure;
        }
    }
}
