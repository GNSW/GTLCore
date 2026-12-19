package org.gtlcore.gtlcore.mixin.gtm.client;

import com.gregtechceu.gtceu.api.cover.CoverBehavior;
import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiPart;
import com.gregtechceu.gtceu.client.renderer.cover.SimpleCoverRenderer;
import com.gregtechceu.gtceu.client.util.StaticFaceBakery;

import com.lowdragmc.lowdraglib.client.bakedpipeline.FaceQuad;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.phys.AABB;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

/**
 * 成型机器部件上的平面覆盖板做轻微外移，减少覆盖板与机器外壳共面造成的闪烁。
 * <p>
 * 只调整客户端渲染的烘焙位置，碰撞和红石逻辑不受影响。底图和发光层外移量不同，避免两层之间再次共面。
 */
@Mixin(value = SimpleCoverRenderer.class, remap = false)
public abstract class SimpleCoverRendererMixin {

    /**
     * 底图外移 1/256 方块。
     */
    @Unique
    private static final double GTL_FACE_OFFSET = 0.00390625;

    /**
     * 发光层外移 1.5/256 方块。
     */
    @Unique
    private static final double GTL_EMISSIVE_OFFSET = 0.005859375;

    @Redirect(
              method = "renderCover",
              at = @At(
                       value = "INVOKE",
                       ordinal = 0,
                       target = "Lcom/gregtechceu/gtceu/client/util/StaticFaceBakery;bakeFace(Lnet/minecraft/core/Direction;Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;Lnet/minecraft/client/resources/model/ModelState;)Lnet/minecraft/client/renderer/block/model/BakedQuad;"))
    private BakedQuad gtlcore$offsetCoverFace(Direction modelSide, TextureAtlasSprite sprite, ModelState rotation,
                                              List<BakedQuad> quads, Direction side, RandomSource random, CoverBehavior cover,
                                              Direction rotatedSide, BlockPos pos, BlockAndTintGetter level, ModelState modelState) {
        return gtlcore$bakeCoverFace(modelSide, sprite, rotation, pos, level, GTL_FACE_OFFSET);
    }

    @Redirect(
              method = "renderCover",
              at = @At(
                       value = "INVOKE",
                       ordinal = 1,
                       target = "Lcom/gregtechceu/gtceu/client/util/StaticFaceBakery;bakeFace(Lnet/minecraft/core/Direction;Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;Lnet/minecraft/client/resources/model/ModelState;)Lnet/minecraft/client/renderer/block/model/BakedQuad;"))
    private BakedQuad gtlcore$offsetEmissiveFace(Direction modelSide, TextureAtlasSprite sprite, ModelState rotation,
                                                 List<BakedQuad> quads, Direction side, RandomSource random, CoverBehavior cover,
                                                 Direction rotatedSide, BlockPos pos, BlockAndTintGetter level, ModelState modelState) {
        return gtlcore$bakeCoverFace(modelSide, sprite, rotation, pos, level, GTL_EMISSIVE_OFFSET);
    }

    @Unique
    private static BakedQuad gtlcore$bakeCoverFace(Direction modelSide, TextureAtlasSprite sprite, ModelState rotation,
                                                   BlockPos pos, BlockAndTintGetter level, double offset) {
        if (level != null && pos != null && MetaMachine.getMachine(level, pos) instanceof IMultiPart part && part.isFormed()) {
            AABB bounds = FaceQuad.BLOCK.move(modelSide.getStepX() * offset, modelSide.getStepY() * offset, modelSide.getStepZ() * offset);
            return StaticFaceBakery.bakeFace(bounds, modelSide, sprite, rotation, -1, 0, true, true);
        }
        return StaticFaceBakery.bakeFace(modelSide, sprite, rotation);
    }
}
