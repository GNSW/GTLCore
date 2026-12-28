package org.gtlcore.gtlcore.client.fix;

/**
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66
 * (https://github.com/GregTech-Odyssey/GregTech-Modern/pull/66), licensed under LGPL-3.0.
 * Adapted for GTCEu 1.4.4 and GTLCore's mixin-based integration.
 * <p>
 * Advances only after the block atlas has been uploaded, when the new sprite/UV layout
 * is definitely in use and old atlas sprites are no longer valid cache entries.
 */
public final class ResourceReloadEpoch {

    private static volatile int epoch;

    private ResourceReloadEpoch() {}

    public static int get() {
        return epoch;
    }

    public static void onAtlasReloaded() {
        epoch++;
    }
}
