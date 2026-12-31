package org.gtlcore.gtlcore.common.item;

import net.minecraft.resources.ResourceLocation;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Register shortcut IDs during common setup on both sides. A slot stores the stable ID, never a list index. */
public final class TerminalShortcuts {

    /** Wheel selection only. Never an assignable slot. */
    public static final int NONE = -1;
    public static final int SLOTS = 4;
    public static final int MAX_ID = 128;
    private static final Set<String> IDS = ConcurrentHashMap.newKeySet();
    public static final String BUILD = register(new ResourceLocation("gtlcore", "build"));
    public static final String AE = register(new ResourceLocation("gtlcore", "ae"));
    public static final String GAMES = register(new ResourceLocation("gtlcore", "games"));
    public static final String WIKI = register(new ResourceLocation("gtlcore", "wiki"));

    private TerminalShortcuts() {}

    public static String register(ResourceLocation id) {
        String key = id.toString();
        if (key.length() > MAX_ID || id.getPath().isEmpty() || !IDS.add(key)) {
            throw new IllegalArgumentException("Invalid or duplicate terminal shortcut " + key);
        }
        return key;
    }

    public static boolean registered(String id) {
        return IDS.contains(id);
    }
}
