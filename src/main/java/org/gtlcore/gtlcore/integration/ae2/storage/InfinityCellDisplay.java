package org.gtlcore.gtlcore.integration.ae2.storage;

import org.gtlcore.gtlcore.utils.NumberUtils;
import org.gtlcore.gtlcore.utils.datastructure.Int128;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;

import java.math.BigInteger;
import java.util.function.Predicate;

/** Shared projection of the two finite high-capacity cell formats. */
final class InfinityCellDisplay {

    private TerminalSourceIndex index = new TerminalSourceIndex();

    TerminalSourceIndex index() {
        return index;
    }

    /** External integrations may retain the mutable map or even mutate an Int128 in place. */
    void exposeMap() {
        index = null;
    }

    long amountOf(Object2ObjectMap<AEKey, ? extends Number> items, AEKey key) {
        return index != null ? index.amountOf(key) : amount(items.getOrDefault(key, null));
    }

    void update(AEKey key, Number value) {
        if (index == null) return;
        long amount = amount(value);
        index.set(key, amount, overflow(value, amount));
    }

    void append(Object2ObjectMap<AEKey, ? extends Number> items, KeyCounter out, Predicate<AEKey> visible) {
        if (index != null) {
            index.appendTo(out, visible);
            return;
        }
        boolean tracked = TerminalDisplayRead.tracks(out);
        for (var entry : Object2ObjectMaps.fastIterable(items)) {
            AEKey key = entry.getKey();
            Number value = entry.getValue();
            long amount = amount(value);
            if (amount == 0 || (visible != null && !visible.test(key))) continue;
            BigInteger exact = tracked ? overflow(value, amount) : null;
            if (exact == null) out.add(key, amount);
            else TerminalDisplayRead.addExact(out, key, exact);
        }
    }

    private static long amount(Number value) {
        if (value == null) return 0L;
        return value instanceof BigInteger big ? NumberUtils.getLongValue(big) : value.longValue();
    }

    private static BigInteger overflow(Number value, long amount) {
        if (amount != Long.MAX_VALUE && amount != Long.MIN_VALUE) return null;
        BigInteger exact = value instanceof BigInteger big ? big : ((Int128) value).toBigInteger();
        return exact.bitLength() >= 64 ? exact : null;
    }
}
