package org.gtlcore.gtlcore.mixin.gtm;

import org.gtlcore.gtlcore.api.recipe.ingredient.LongIngredient;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.recipes.GeneratedRecipeBatch;

import com.gregtechceu.gtceu.api.recipe.ingredient.*;
import com.gregtechceu.gtceu.common.CommonProxy;
import com.gregtechceu.gtceu.config.ConfigHolder;

import net.minecraft.data.recipes.FinishedRecipe;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.injection.At;

import java.util.function.Consumer;

@Mixin(CommonProxy.class)
public abstract class CommonProxyMixin {

    @WrapOperation(method = "registerPackFinders",
                   remap = false,
                   at = @At(value = "INVOKE",
                            target = "Lcom/gregtechceu/gtceu/common/data/GTRecipes;recipeAddition(Ljava/util/function/Consumer;)V"))
    private void gtlcore$generatePack(Consumer<FinishedRecipe> sink, Operation<Void> generate) {
        if (!C2Pack.ENABLED || ConfigHolder.INSTANCE.dev.dumpRecipes) {
            generate.call(sink);
            return;
        }
        try (var ignored = new GeneratedRecipeBatch()) {
            generate.call(sink);
        }
    }

    /**
     * @author .
     * @reason .
     */
    @SubscribeEvent
    @Overwrite(remap = false)
    public void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            CraftingHelper.register(SizedIngredient.TYPE, SizedIngredient.SERIALIZER);
            CraftingHelper.register(LongIngredient.TYPE, LongIngredient.SERIALIZER);
            CraftingHelper.register(IntCircuitIngredient.TYPE, IntCircuitIngredient.SERIALIZER);
            CraftingHelper.register(IntProviderIngredient.TYPE, IntProviderIngredient.SERIALIZER);
        });
    }
}
