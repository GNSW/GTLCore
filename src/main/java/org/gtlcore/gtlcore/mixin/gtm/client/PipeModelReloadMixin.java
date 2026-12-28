package org.gtlcore.gtlcore.mixin.gtm.client;

import org.gtlcore.gtlcore.client.fix.PipeModelRestrictors;
import org.gtlcore.gtlcore.client.fix.PipeModelSprites;
import org.gtlcore.gtlcore.client.fix.ResourceReloadEpoch;

import com.gregtechceu.gtceu.api.blockentity.PipeBlockEntity;
import com.gregtechceu.gtceu.client.model.PipeModel;
import com.gregtechceu.gtceu.utils.GTUtil;
import com.gregtechceu.gtceu.utils.SupplierMemoizer;

import com.lowdragmc.lowdraglib.client.bakedpipeline.FaceQuad;
import com.lowdragmc.lowdraglib.client.model.ModelFactory;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0).
 * Pipes are baked on chunk-build threads, so their sprites must be replaced as one
 * immutable epoch snapshot instead of being cleared field by field.
 */
@Mixin(value = PipeModel.class, remap = false)
public abstract class PipeModelReloadMixin {

    @Shadow
    @Final
    public float thickness;

    @Shadow
    @Final
    public AABB coreCube;

    @Shadow
    @Final
    public Map<Direction, AABB> sideCubes;

    @Shadow
    public SupplierMemoizer.MemoizedSupplier<ResourceLocation> sideTexture;

    @Shadow
    public SupplierMemoizer.MemoizedSupplier<ResourceLocation> endTexture;

    @Shadow
    @Nullable
    public SupplierMemoizer.MemoizedSupplier<ResourceLocation> secondarySideTexture;

    @Shadow
    @Nullable
    public SupplierMemoizer.MemoizedSupplier<ResourceLocation> secondaryEndTexture;

    @Shadow
    @Nullable
    public ResourceLocation sideOverlayTexture;

    @Shadow
    @Nullable
    public ResourceLocation endOverlayTexture;

    @Shadow
    @Final
    private Map<Optional<Direction>, List<BakedQuad>> itemModelCache;

    @Shadow
    @Final
    private static EnumMap<Direction, EnumMap<PipeModel.Border, Direction>> FACE_BORDER_MAP;

    @Unique
    private volatile PipeModelSprites gtlcore$spriteSnapshot;

    @Unique
    private static volatile PipeModelRestrictors gtlcore$restrictorSnapshot;

    @Unique
    private PipeModelSprites gtlcore$sprites() {
        PipeModelSprites current = this.gtlcore$spriteSnapshot;
        int epoch = ResourceReloadEpoch.get();
        if (current != null && current.epoch() == epoch) return current;
        PipeModelSprites fresh = gtlcore$buildSprites(epoch);
        this.gtlcore$spriteSnapshot = fresh;
        itemModelCache.clear();
        return fresh;
    }

    @Unique
    private static Int2ObjectMap<TextureAtlasSprite> gtlcore$getRestrictors(int epoch) {
        PipeModelRestrictors current = gtlcore$restrictorSnapshot;
        if (current != null && current.epoch() == epoch) return current.sprites();
        Int2ObjectMap<TextureAtlasSprite> fresh = gtlcore$buildRestrictors();
        gtlcore$restrictorSnapshot = new PipeModelRestrictors(epoch, fresh);
        return fresh;
    }

    @Unique
    private PipeModelSprites gtlcore$buildSprites(int epoch) {
        TextureAtlasSprite secondarySide = null;
        if (secondarySideTexture != null && secondarySideTexture.get() != null) {
            secondarySide = ModelFactory.getBlockSprite(secondarySideTexture.get());
        }
        TextureAtlasSprite secondaryEnd = null;
        if (secondaryEndTexture != null && secondaryEndTexture.get() != null) {
            secondaryEnd = ModelFactory.getBlockSprite(secondaryEndTexture.get());
        }
        TextureAtlasSprite sideOverlay = sideOverlayTexture == null ? null : ModelFactory.getBlockSprite(sideOverlayTexture);
        TextureAtlasSprite endOverlay = endOverlayTexture == null ? null : ModelFactory.getBlockSprite(endOverlayTexture);
        return new PipeModelSprites(epoch, ModelFactory.getBlockSprite(sideTexture.get()), ModelFactory.getBlockSprite(endTexture.get()),
                secondarySide, secondaryEnd, sideOverlay, endOverlay, gtlcore$getRestrictors(epoch));
    }

    @Unique
    private static Int2ObjectMap<TextureAtlasSprite> gtlcore$buildRestrictors() {
        Function<ResourceLocation, TextureAtlasSprite> atlas = ModelFactory::getBlockSprite;
        Int2ObjectMap<TextureAtlasSprite> map = new Int2ObjectOpenHashMap<>();
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_UP), PipeModel.Border.TOP);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_DOWN), PipeModel.Border.BOTTOM);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_UD), PipeModel.Border.TOP, PipeModel.Border.BOTTOM);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_LEFT), PipeModel.Border.LEFT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_UL), PipeModel.Border.TOP, PipeModel.Border.LEFT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_DL), PipeModel.Border.BOTTOM, PipeModel.Border.LEFT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_NR), PipeModel.Border.TOP, PipeModel.Border.BOTTOM, PipeModel.Border.LEFT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_RIGHT), PipeModel.Border.RIGHT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_UR), PipeModel.Border.TOP, PipeModel.Border.RIGHT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_DR), PipeModel.Border.BOTTOM, PipeModel.Border.RIGHT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_NL), PipeModel.Border.TOP, PipeModel.Border.BOTTOM, PipeModel.Border.RIGHT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_LR), PipeModel.Border.LEFT, PipeModel.Border.RIGHT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_ND), PipeModel.Border.TOP, PipeModel.Border.LEFT, PipeModel.Border.RIGHT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY_NU), PipeModel.Border.BOTTOM, PipeModel.Border.LEFT, PipeModel.Border.RIGHT);
        gtlcore$addRestrictor(map, atlas.apply(PipeModel.PIPE_BLOCKED_OVERLAY), PipeModel.Border.TOP, PipeModel.Border.BOTTOM, PipeModel.Border.LEFT, PipeModel.Border.RIGHT);
        return map;
    }

    @Unique
    private static void gtlcore$addRestrictor(Int2ObjectMap<TextureAtlasSprite> map, TextureAtlasSprite sprite,
                                              PipeModel.Border... borders) {
        int mask = 0;
        for (PipeModel.Border border : borders) {
            mask |= border.mask;
        }
        map.put(mask, sprite);
    }

    @Unique
    private static int gtlcore$computeBorderMask(int blockedConnections, int connections, Direction side) {
        int borderMask = 0;
        if (blockedConnections != 0) {
            for (PipeModel.Border border : PipeModel.Border.VALUES) {
                Direction borderSide = FACE_BORDER_MAP.get(side).get(border);
                if (PipeBlockEntity.isFaceBlocked(blockedConnections, borderSide) && PipeBlockEntity.isConnected(connections, borderSide)) {
                    borderMask |= border.mask;
                }
            }
        }
        return borderMask;
    }

    @Unique
    private List<BakedQuad> gtlcore$bakeQuads(@Nullable Direction side, int connections, int blockedConnections) {
        PipeModelSprites cache = gtlcore$sprites();
        if (side != null) {
            if (thickness == 1) {
                List<BakedQuad> quads = new ArrayList<>();
                quads.add(FaceQuad.builder(side, cache.side()).cube(coreCube).cubeUV().tintIndex(0).bake());
                if (cache.secondarySide() != null) {
                    quads.add(FaceQuad.builder(side, cache.secondarySide()).cube(coreCube).cubeUV().tintIndex(0).bake());
                }
                return quads;
            }
            if (PipeBlockEntity.isConnected(connections, side)) {
                List<BakedQuad> quads = new ArrayList<>();
                quads.add(FaceQuad.builder(side, cache.end()).cube(sideCubes.get(side).inflate(-0.001)).cubeUV().tintIndex(1).bake());
                if (cache.secondaryEnd() != null) {
                    quads.add(FaceQuad.builder(side, cache.secondaryEnd()).cube(sideCubes.get(side)).cubeUV().tintIndex(1).bake());
                }
                if (cache.endOverlay() != null) {
                    quads.add(FaceQuad.builder(side, cache.endOverlay()).cube(sideCubes.get(side)).cubeUV().tintIndex(0).bake());
                }
                if (cache.sideOverlay() != null) {
                    for (Direction face : GTUtil.DIRECTIONS) {
                        if (face.getAxis() != side.getAxis()) {
                            quads.add(FaceQuad.builder(face, cache.sideOverlay()).cube(sideCubes.get(side)).cubeUV().tintIndex(2).bake());
                        }
                    }
                }
                int borderMask = gtlcore$computeBorderMask(blockedConnections, connections, side);
                if (borderMask != 0) {
                    quads.add(FaceQuad.builder(side, cache.restrictors().get(borderMask)).cube(sideCubes.get(side)).cubeUV().bake());
                }
                return quads;
            }
            return Collections.emptyList();
        }
        List<BakedQuad> quads = new LinkedList<>();
        if (thickness < 1) {
            for (Direction face : GTUtil.DIRECTIONS) {
                if (!PipeBlockEntity.isConnected(connections, face)) {
                    quads.add(FaceQuad.builder(face, cache.side()).cube(coreCube).cubeUV().tintIndex(0).bake());
                    if (cache.secondarySide() != null) {
                        quads.add(FaceQuad.builder(face, cache.secondarySide()).cube(coreCube).cubeUV().tintIndex(0).bake());
                    }
                }
                for (Direction facing : GTUtil.DIRECTIONS) {
                    if (facing.getAxis() != face.getAxis() && PipeBlockEntity.isConnected(connections, facing)) {
                        quads.add(FaceQuad.builder(face, cache.side()).cube(sideCubes.get(facing)).cubeUV().tintIndex(0).bake());
                        if (cache.secondarySide() != null) {
                            quads.add(FaceQuad.builder(face, cache.secondarySide()).cube(sideCubes.get(facing)).cubeUV().tintIndex(0).bake());
                        }
                        if (cache.sideOverlay() != null) {
                            quads.add(FaceQuad.builder(face, cache.sideOverlay()).cube(sideCubes.get(facing).inflate(0.001)).cubeUV().tintIndex(2).bake());
                        }
                        int borderMask = gtlcore$computeBorderMask(blockedConnections, connections, face);
                        if (borderMask != 0) {
                            quads.add(FaceQuad.builder(face, cache.restrictors().get(borderMask)).cube(coreCube).cubeUV().bake());
                            quads.add(FaceQuad.builder(face, cache.restrictors().get(borderMask)).cube(sideCubes.get(facing)).cubeUV().bake());
                        }
                    }
                }
            }
        }
        return quads;
    }

    @Inject(method = "bakeQuads(Lnet/minecraft/core/Direction;II)Ljava/util/List;",
            at = @At("HEAD"),
            cancellable = true,
            remap = false)
    private void gtlcore$bakeQuadsWithFreshSprites(@Nullable Direction side, int connections, int blockedConnections,
                                                   CallbackInfoReturnable<List<BakedQuad>> cir) {
        cir.setReturnValue(gtlcore$bakeQuads(side, connections, blockedConnections));
    }

    @Inject(method = "getParticleTexture()Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;",
            at = @At("HEAD"),
            cancellable = true,
            remap = false)
    private void gtlcore$getFreshParticleSprite(CallbackInfoReturnable<TextureAtlasSprite> cir) {
        cir.setReturnValue(gtlcore$sprites().side());
    }

    @Inject(method = "renderItem(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At("HEAD"),
            remap = false)
    private void gtlcore$refreshSpritesBeforeItemRender(ItemStack stack, ItemDisplayContext transformType, boolean leftHand,
                                                        PoseStack poseStack, MultiBufferSource buffer, int combinedLight,
                                                        int combinedOverlay, BakedModel model, CallbackInfo ci) {
        gtlcore$sprites();
    }

    @Inject(method = "registerTextureAtlas(Ljava/util/function/Consumer;)V",
            at = @At("RETURN"),
            remap = false)
    private void gtlcore$dropSpritesOnAtlasRegistration(Consumer<ResourceLocation> register, CallbackInfo ci) {
        gtlcore$spriteSnapshot = null;
    }
}
