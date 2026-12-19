package org.gtlcore.gtlcore.api.pattern;

import java.util.Arrays;
import java.util.function.BooleanSupplier;

/**
 * Greedy depth-first repetition search with state replay only when a branch needs restoring.
 * Predicate/context objects are never copied: replay uses the original ordered slice checks.
 *
 * <p>
 * 搜索单位是"组"（{@link PatternGroups}）：一组可以包含多片，重复一份整体前进 {@code size} 片。
 * 无组信息时每组一片，行为与逐片搜索完全一致。
 */
public final class PatternLayoutSearch {

    private PatternLayoutSearch() {}

    public static boolean supports(PatternGroups groups) {
        if (groups.count() == 0) return false;
        for (int group = 0; group < groups.count(); group++) {
            if (groups.min(group) < 0 || groups.max(group) < groups.min(group)) return false;
        }
        return true;
    }

    /**
     * Checks a single start/orientation, preserving the original descending repetition choices.
     * Requires repeatable predicates and stable inputs during a check, just as prefix replay does.
     */
    public static boolean match(PatternGroups groups, int startZ, int[] groupRepetitions, Checks checks) {
        int[] starts = new int[groups.count()];
        starts[0] = startZ;
        Arrays.fill(groupRepetitions, 0);
        checks.clean.run();
        int group = 0;
        boolean entering = true;

        while (group >= 0) {
            int minimum = groups.min(group);
            if (entering) {
                int maximum = groups.max(group);
                int size = groups.size(group);
                int valid = 0;
                while (valid < maximum && matchUnit(groups, group, starts[group] + valid * size, checks)) valid++;
                if (checks.unloaded.getAsBoolean()) return false;
                groupRepetitions[group] = valid;
                if (valid < minimum) {
                    groupRepetitions[group] = 0;
                    group--;
                    entering = false;
                    continue;
                }
                // A failed probe can have changed arbitrary context/counts, even if it returned false.
                // A probe that reached the maximum leaves exactly the desired successful prefix.
                if (valid < maximum && !replay(groups, startZ, group, groupRepetitions, checks)) {
                    if (checks.unloaded.getAsBoolean()) return false;
                    entering = false;
                    continue;
                }
            } else {
                // The deeper branch failed. Try the next smaller count in the same order as before.
                if (--groupRepetitions[group] < minimum) {
                    groupRepetitions[group] = 0;
                    group--;
                    continue;
                }
                Arrays.fill(groupRepetitions, group + 1, groupRepetitions.length, 0);
                if (!replay(groups, startZ, group, groupRepetitions, checks)) {
                    if (checks.unloaded.getAsBoolean()) return false;
                    continue;
                }
            }

            if (group + 1 == groups.count()) {
                if (checks.globalCounts.getAsBoolean()) return true;
                entering = false;
            } else {
                starts[group + 1] = starts[group] + groupRepetitions[group] * groups.size(group);
                group++;
                entering = true;
            }
        }
        return false;
    }

    private static boolean matchUnit(PatternGroups groups, int group, int z, Checks checks) {
        int first = groups.start(group);
        int size = groups.size(group);
        for (int offset = 0; offset < size; offset++) {
            if (!checks.slice.match(first + offset, z + offset)) return false;
        }
        return true;
    }

    private static boolean replay(PatternGroups groups, int startZ, int lastGroup, int[] groupRepetitions, Checks checks) {
        checks.replayStarted.run();
        checks.clean.run();
        int z = startZ;
        for (int group = 0; group <= lastGroup; group++) {
            int first = groups.start(group);
            int size = groups.size(group);
            for (int repeat = 0; repeat < groupRepetitions[group]; repeat++) {
                for (int offset = 0; offset < size; offset++, z++) {
                    checks.replayedSlice.run();
                    if (!checks.slice.match(first + offset, z)) return false;
                }
            }
        }
        return true;
    }

    public record Checks(Runnable clean, FixedPatternLayout.SliceMatcher slice,
                         BooleanSupplier globalCounts, BooleanSupplier unloaded,
                         Runnable replayStarted, Runnable replayedSlice) {}
}
