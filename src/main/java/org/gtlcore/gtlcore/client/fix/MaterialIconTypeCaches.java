package org.gtlcore.gtlcore.client.fix;

import org.gtlcore.gtlcore.GTLCore;

import com.gregtechceu.gtceu.api.data.chemical.material.info.MaterialIconType;

import com.google.common.collect.Table;

import java.lang.reflect.Field;

/**
 * Portions adapted from GregTech-Odyssey/GregTech-Modern PR #66 (LGPL-3.0).
 * Clears GTCEu's cached icon-set paths before the next atlas stitch. GTCEu 1.4.4 keeps
 * them in private static Guava tables and exposes no invalidation method, so reflection is
 * used instead of duplicating the table fields. Both texture and model paths depend on
 * ResourceHelper existence probes and therefore all five tables must be cleared.
 */
public final class MaterialIconTypeCaches {

    private static final String[] CACHE_FIELDS = {
            "ITEM_MODEL_CACHE", "ITEM_TEXTURE_CACHE", "BLOCK_MODEL_CACHE",
            "BLOCK_TEXTURE_CACHE", "BLOCK_TEXTURE_CACHE_SECONDARY"
    };

    private static final Field[] FIELDS = resolveFields();

    private MaterialIconTypeCaches() {}

    private static Field[] resolveFields() {
        Field[] fields = new Field[CACHE_FIELDS.length];
        for (int i = 0; i < CACHE_FIELDS.length; i++) {
            try {
                Field field = MaterialIconType.class.getDeclaredField(CACHE_FIELDS[i]);
                field.setAccessible(true);
                fields[i] = field;
            } catch (ReflectiveOperationException | RuntimeException e) {
                GTLCore.LOGGER.warn("GTLCore: cannot resolve MaterialIconType cache {}; icon cache invalidation is disabled",
                        CACHE_FIELDS[i], e);
                return new Field[0];
            }
        }
        return fields;
    }

    public static void clearIconCaches() {
        for (Field field : FIELDS) {
            try {
                ((Table<?, ?, ?>) field.get(null)).clear();
            } catch (ReflectiveOperationException | ClassCastException e) {
                GTLCore.LOGGER.warn("GTLCore: failed to clear MaterialIconType cache {} on resource reload",
                        field.getName(), e);
            }
        }
    }
}
