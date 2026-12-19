package org.gtlcore.gtlcore.mixin.ae2.integration;

import org.gtlcore.gtlcore.client.gui.EncodePatternErrorModify;
import org.gtlcore.gtlcore.client.gui.PatterEncodingTermMenuModify;
import org.gtlcore.gtlcore.integration.ae2.pattern.MultiblockPatternEncoding;
import org.gtlcore.gtlcore.integration.ae2.pattern.VirtualIngredientEncoding;
import org.gtlcore.gtlcore.integration.jei.PreviewJeiTransfer;

import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.integration.jei.multipage.MultiblockInfoWrapper;
import com.gregtechceu.gtceu.integration.jei.recipe.GTRecipeWrapper;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.crafting.Recipe;

import appeng.api.stacks.GenericStack;
import appeng.integration.modules.jei.transfer.EncodePatternTransferHandler;
import appeng.menu.me.items.PatternEncodingTermMenu;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(EncodePatternTransferHandler.class)
@SuppressWarnings("all")
public class EncodePatternTransferHandlerMixin {

    @Shadow(remap = false)
    @Final
    private IRecipeTransferHandlerHelper helper;

    @Inject(method = "transferRecipe(Lappeng/menu/me/items/PatternEncodingTermMenu;Ljava/lang/Object;Lmezz/jei/api/gui/ingredient/IRecipeSlotsView;Lnet/minecraft/world/entity/player/Player;ZZ)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;",
            at = @At("HEAD"),
            cancellable = true,
            remap = false)
    private void rememberRecipeTypeForQuickUpload(PatternEncodingTermMenu menu, Object recipeBase,
                                                  IRecipeSlotsView recipeSlots, Player player, boolean maxTransfer,
                                                  boolean doTransfer,
                                                  CallbackInfoReturnable<IRecipeTransferError> cir) {
        var preview = recipeBase instanceof MultiblockInfoWrapper wrapper ? PreviewJeiTransfer.preview(wrapper) : null;
        if (preview != null) {
            var error = PreviewJeiTransfer.capacityError(menu, preview.patternInputs());
            if (error != null) {
                cir.setReturnValue(helper.createUserErrorWithTooltip(error));
                return;
            }
        }
        if (!doTransfer || !(menu instanceof PatterEncodingTermMenuModify menuModify)) {
            return;
        }
        menuModify.gTLCore$setQuickUploadRecipeType(gtlcore$getRecipeTypeId(recipeBase));
    }

    @Inject(method = "transferRecipe(Lappeng/menu/me/items/PatternEncodingTermMenu;Ljava/lang/Object;Lmezz/jei/api/gui/ingredient/IRecipeSlotsView;Lnet/minecraft/world/entity/player/Player;ZZ)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;",
            at = @At("RETURN"),
            remap = false)
    private void clearRecipeTypeAfterFailedTransfer(PatternEncodingTermMenu menu, Object recipeBase,
                                                    IRecipeSlotsView recipeSlots, Player player, boolean maxTransfer,
                                                    boolean doTransfer,
                                                    CallbackInfoReturnable<IRecipeTransferError> cir) {
        if (!doTransfer || cir.getReturnValue() == null || !(menu instanceof PatterEncodingTermMenuModify menuModify)) {
            return;
        }
        menuModify.gTLCore$setQuickUploadRecipeType(null);
    }

    /**
     * Advertises the control-click alternative on the transfer button. The line itself is appended by
     * {@link EncodePatternErrorRendererMixin}, which is the only place AE's own tooltip is reachable.
     */
    @Inject(method = "transferRecipe(Lappeng/menu/me/items/PatternEncodingTermMenu;Ljava/lang/Object;Lmezz/jei/api/gui/ingredient/IRecipeSlotsView;Lnet/minecraft/world/entity/player/Player;ZZ)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;",
            at = @At("RETURN"),
            remap = false)
    private void gtlcore$hintVirtualIngredients(PatternEncodingTermMenu menu, Object recipeBase,
                                                IRecipeSlotsView recipeSlots, Player player, boolean maxTransfer,
                                                boolean doTransfer,
                                                CallbackInfoReturnable<IRecipeTransferError> cir) {
        if (doTransfer || !(cir.getReturnValue() instanceof EncodePatternErrorModify error)) return;
        error.gTLCore$setVirtualIngredientHint(!VirtualIngredientEncoding.notConsumedKeys(recipeBase).isEmpty());
    }

    /**
     * Replaces every non-consumed input with a virtual ingredient when the player holds control. Done here rather
     * than in the ingredient converters because only the recipe knows which inputs are non-consumed.
     */
    @ModifyArg(method = "transferRecipe(Lappeng/menu/me/items/PatternEncodingTermMenu;Ljava/lang/Object;Lmezz/jei/api/gui/ingredient/IRecipeSlotsView;Lnet/minecraft/world/entity/player/Player;ZZ)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;",
               at = @At(value = "INVOKE",
                        target = "Lappeng/integration/modules/jeirei/EncodingHelper;encodeProcessingRecipe(Lappeng/menu/me/items/PatternEncodingTermMenu;Ljava/util/List;Ljava/util/List;)V"),
               index = 1,
               remap = false)
    public List<List<GenericStack>> gtlcore$virtualiseNotConsumedInputs(List<List<GenericStack>> genericIngredients,
                                                                        @Local(name = "recipeBase") Object recipeBase) {
        if (!Screen.hasControlDown()) return genericIngredients;
        var notConsumed = VirtualIngredientEncoding.notConsumedKeys(recipeBase);
        if (notConsumed.isEmpty()) return genericIngredients;

        var rewritten = new ObjectArrayList<List<GenericStack>>(genericIngredients.size());
        for (List<GenericStack> slot : genericIngredients) {
            var options = new ObjectArrayList<GenericStack>(slot.size());
            for (GenericStack option : slot) {
                GenericStack wrapped = VirtualIngredientEncoding.wrapIfNotConsumed(option, notConsumed);
                options.add(wrapped == null ? option : wrapped);
            }
            rewritten.add(options);
        }
        return rewritten;
    }

    @ModifyArg(method = "transferRecipe(Lappeng/menu/me/items/PatternEncodingTermMenu;Ljava/lang/Object;Lmezz/jei/api/gui/ingredient/IRecipeSlotsView;Lnet/minecraft/world/entity/player/Player;ZZ)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;",
               at = @At(value = "INVOKE",
                        target = "Lappeng/integration/modules/jeirei/EncodingHelper;encodeProcessingRecipe(Lappeng/menu/me/items/PatternEncodingTermMenu;Ljava/util/List;Ljava/util/List;)V"),
               index = 1,
               remap = false)
    public List<List<GenericStack>> multiBlockInputFilter(List<List<GenericStack>> genericIngredients, @Local(name = "recipeBase") Object recipeBase) {
        if (!(recipeBase instanceof MultiblockInfoWrapper wrapper)) return genericIngredients;
        var preview = PreviewJeiTransfer.preview(wrapper);
        return preview != null ? preview.patternInputs() : MultiblockPatternEncoding.inputs(genericIngredients);
    }

    @ModifyArg(method = "transferRecipe(Lappeng/menu/me/items/PatternEncodingTermMenu;Ljava/lang/Object;Lmezz/jei/api/gui/ingredient/IRecipeSlotsView;Lnet/minecraft/world/entity/player/Player;ZZ)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;",
               at = @At(value = "INVOKE",
                        target = "Lappeng/integration/modules/jeirei/EncodingHelper;encodeProcessingRecipe(Lappeng/menu/me/items/PatternEncodingTermMenu;Ljava/util/List;Ljava/util/List;)V"),
               index = 2,
               remap = false)
    public List<GenericStack> multiBlockOutputImport(List<GenericStack> genericIngredients, @Local(name = "recipeBase") Object recipeBase) {
        if (!(recipeBase instanceof MultiblockInfoWrapper miw)) return genericIngredients;
        var preview = PreviewJeiTransfer.preview(miw);
        return preview != null ? preview.patternOutputs() : MultiblockPatternEncoding.outputs(miw.definition);
    }

    private static ResourceLocation gtlcore$getRecipeTypeId(Object recipeBase) {
        if (recipeBase instanceof GTRecipe gtRecipe) {
            return gtRecipe.recipeType == null ? null : gtRecipe.recipeType.registryName;
        } else if (recipeBase instanceof GTRecipeWrapper wrapper) {
            GTRecipe recipe = wrapper.recipe;
            return recipe == null || recipe.recipeType == null ? null : recipe.recipeType.registryName;
        } else if (recipeBase instanceof Recipe<?> recipe) {
            return BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
        }
        return null;
    }
}
