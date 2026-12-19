package org.gtlcore.gtlcore.client.ae2.wireless;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Locale;

public final class UniversalSearch {

    private static final String JECHARACTERS_MATCH_CLASS = "me.towdium.jecharacters.utils.Match";
    private static final MethodHandle JECHARACTERS_CONTAINS = findMatcher("contains",
            CharSequence.class, CharSequence.class, boolean.class);
    private static final MethodHandle JECHARACTERS_EQUALS = findMatcher("equals", String.class, Object.class);

    private UniversalSearch() {}

    public static boolean contains(String value, String query) {
        if (query.isEmpty()) return true;
        if (JECHARACTERS_CONTAINS != null) {
            try {
                return (boolean) JECHARACTERS_CONTAINS.invokeExact((CharSequence) value, (CharSequence) query, true);
            } catch (Throwable ignored) {
                // Fall back to normal matching if the optional integration is incompatible.
            }
        }
        return value.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    public static boolean supportsExactPinyin() {
        return JECHARACTERS_EQUALS != null;
    }

    public static boolean sameName(String value, String query) {
        if (query.isEmpty()) return false;
        if (value.equalsIgnoreCase(query)) return true;
        if (JECHARACTERS_EQUALS == null) return false;
        try {
            // Match.equals delegates to PinIn.matches, which consumes the whole name.
            return (boolean) JECHARACTERS_EQUALS.invokeExact(value.toLowerCase(Locale.ROOT),
                    (Object) query.toLowerCase(Locale.ROOT));
        } catch (Throwable cause) {
            if (cause instanceof Error error) throw error;
            return false;
        }
    }

    private static MethodHandle findMatcher(String method, Class<?>... parameters) {
        try {
            Class<?> matchClass = Class.forName(JECHARACTERS_MATCH_CLASS);
            return MethodHandles.publicLookup().findStatic(matchClass, method, MethodType.methodType(boolean.class, parameters));
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }
}
