package org.gtlcore.gtlcore.client.fix;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;

/**
 * Epoch-tagged blocked-pipe overlay sprites shared by all pipe models.
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0).
 */
public record PipeModelRestrictors(int epoch, Int2ObjectMap<TextureAtlasSprite> sprites) {}
