package org.gtlcore.gtlcore.api.pattern;

/** Traverses a determined layout without probing or replaying its prefixes. */
public final class FixedPatternLayout {

    private FixedPatternLayout() {}

    /** Returns null when layout selection still requires the existing repetition search. */
    public static int[] repetitions(int[][] ranges) {
        if (ranges.length == 0) return null;
        int[] result = new int[ranges.length];
        for (int i = 0; i < ranges.length; i++) {
            if (ranges[i] == null || ranges[i].length != 2 || ranges[i][0] < 0 || ranges[i][0] != ranges[i][1]) return null;
            result[i] = ranges[i][0];
        }
        return result;
    }

    /** The caller cleans state before each start position and checks global counts after success. */
    public static boolean match(int[] repetitions, int startZ, SliceMatcher matcher) {
        int z = startZ;
        for (int aisle = 0; aisle < repetitions.length; aisle++) {
            for (int repeat = 0; repeat < repetitions[aisle]; repeat++, z++) {
                if (!matcher.match(aisle, z)) return false;
            }
        }
        return true;
    }

    /**
     * 组变体：组内各片按 U1 U2 … 的顺序紧跟，重复一份再前进 {@code size} 片。
     * {@code groupRepetitions} 是每组的次数，无组信息时每组一片，与上面的逐片版本逐字等价。
     */
    public static boolean match(PatternGroups groups, int[] groupRepetitions, int startZ, SliceMatcher matcher) {
        int z = startZ;
        for (int group = 0; group < groups.count(); group++) {
            int first = groups.start(group);
            int size = groups.size(group);
            for (int repeat = 0; repeat < groupRepetitions[group]; repeat++) {
                for (int offset = 0; offset < size; offset++, z++) {
                    if (!matcher.match(first + offset, z)) return false;
                }
            }
        }
        return true;
    }

    @FunctionalInterface
    public interface SliceMatcher {

        boolean match(int aisle, int z);
    }
}
