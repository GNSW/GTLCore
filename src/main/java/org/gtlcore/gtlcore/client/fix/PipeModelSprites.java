package org.gtlcore.gtlcore.client.fix;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import org.jetbrains.annotations.Nullable;

/**
 * Immutable pipe sprite snapshot for one atlas epoch, so chunk-build threads read one
 * consistent set instead of separately cleared fields.
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0).
 */
public record PipeModelSprites(int epoch, TextureAtlasSprite side, TextureAtlasSprite end,
                               @Nullable TextureAtlasSprite secondarySide,
                               @Nullable TextureAtlasSprite secondaryEnd,
                               @Nullable TextureAtlasSprite sideOverlay,
                               @Nullable TextureAtlasSprite endOverlay,
                               Int2ObjectMap<TextureAtlasSprite> restrictors) {}
