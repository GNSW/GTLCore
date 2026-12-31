package org.gtlcore.gtlcore.client.fix;

/**
 * Implemented on LDLib's IModelRenderer by GTLCore's mixin. GTCEu renderers that override
 * a cache entry point can call this to invalidate the same atlas generation.
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0).
 */
public interface IModelRendererCacheInvalidatable {

    void gtlcore$invalidateStaleCaches();
}
