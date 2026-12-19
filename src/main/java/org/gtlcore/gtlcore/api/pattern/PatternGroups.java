package org.gtlcore.gtlcore.api.pattern;

import java.util.Arrays;

/**
 * 组重复的布局描述：若干相邻片作为一个单元整体重复 n 次（G0 + U×n + G1）。
 *
 * <p>
 * 无组信息时用 {@link #identity(int[][])}，每片自成一组、每组一片，匹配结果与改造前逐字等价。
 * 有组信息时，组内各片共享同一份 {@code [min, max]}，匹配器按"组"推进：
 * 第 g 组第 r 份的第 i 片对应布局深度 {@code starts[g] + r * size(g) + i}。
 */
public final class PatternGroups {

    private final int[] starts;
    private final int[] sizes;
    private final int[] minimums;
    private final int[] maximums;
    private final int aisleCount;

    private PatternGroups(int[] starts, int[] sizes, int[] minimums, int[] maximums, int aisleCount) {
        this.starts = starts;
        this.sizes = sizes;
        this.minimums = minimums;
        this.maximums = maximums;
        this.aisleCount = aisleCount;
    }

    public static PatternGroups identity(int[][] aisleRepetitions) {
        int count = aisleRepetitions.length;
        int[] starts = new int[count];
        int[] sizes = new int[count];
        int[] minimums = new int[count];
        int[] maximums = new int[count];
        for (int aisle = 0; aisle < count; aisle++) {
            starts[aisle] = aisle;
            sizes[aisle] = 1;
            minimums[aisle] = aisleRepetitions[aisle][0];
            maximums[aisle] = aisleRepetitions[aisle][1];
        }
        return new PatternGroups(starts, sizes, minimums, maximums, count);
    }

    /**
     * @param groupStarts      每组首片下标，必须从 0 开始、严格递增
     * @param aisleRepetitions 构建期写入的逐片范围，组内必须一致
     */
    public static PatternGroups of(int[] groupStarts, int[][] aisleRepetitions) {
        int groups = groupStarts.length;
        if (groups == 0) throw new IllegalArgumentException("repeatGroup: no group registered");
        if (groupStarts[0] != 0) throw new IllegalArgumentException("repeatGroup: first group must start at aisle 0");
        int[] sizes = new int[groups];
        int[] minimums = new int[groups];
        int[] maximums = new int[groups];
        for (int group = 0; group < groups; group++) {
            int start = groupStarts[group];
            int end = group + 1 < groups ? groupStarts[group + 1] : aisleRepetitions.length;
            if (start < 0 || end <= start || end > aisleRepetitions.length) {
                throw new IllegalArgumentException("repeatGroup: group " + group + " has bad bounds [" + start + "," + end + ")");
            }
            int min = aisleRepetitions[start][0];
            int max = aisleRepetitions[start][1];
            if (min < 0 || max < min) {
                throw new IllegalArgumentException("repeatGroup: group " + group + " has bad range " + min + ".." + max);
            }
            for (int aisle = start + 1; aisle < end; aisle++) {
                if (aisleRepetitions[aisle][0] != min || aisleRepetitions[aisle][1] != max) {
                    throw new IllegalArgumentException(
                            "repeatGroup: group " + group + " aisle " + aisle + " range differs from group");
                }
            }
            sizes[group] = end - start;
            minimums[group] = min;
            maximums[group] = max;
        }
        return new PatternGroups(groupStarts.clone(), sizes, minimums, maximums, aisleRepetitions.length);
    }

    public int count() {
        return starts.length;
    }

    public int start(int group) {
        return starts[group];
    }

    public int size(int group) {
        return sizes[group];
    }

    public int min(int group) {
        return minimums[group];
    }

    public int max(int group) {
        return maximums[group];
    }

    public int aisleCount() {
        return aisleCount;
    }

    public boolean isGrouped() {
        for (int size : sizes) {
            if (size != 1) return true;
        }
        return false;
    }

    /** 每组次数固定时返回每组的次数，否则 null。 */
    public int[] fixedRepetitions() {
        int[] result = new int[starts.length];
        for (int group = 0; group < starts.length; group++) {
            if (minimums[group] != maximums[group]) return null;
            result[group] = minimums[group];
        }
        return result;
    }

    /** 把逐片次数换算成逐组次数；组内不一致时返回 null（调用方应退回搜索路径）。 */
    public int[] fixedFromAisles(int[] perAisle) {
        if (perAisle == null || perAisle.length != aisleCount) return null;
        int[] result = new int[starts.length];
        for (int group = 0; group < starts.length; group++) {
            int value = perAisle[starts[group]];
            for (int aisle = starts[group] + 1; aisle < starts[group] + sizes[group]; aisle++) {
                if (perAisle[aisle] != value) return null;
            }
            result[group] = value;
        }
        return result;
    }

    /**
     * 逐组次数展开成逐片次数，供 {@code MATCHED_REPETITIONS_CONTEXT} 等按片读取的下游使用。
     * 注意：组重复的分片顺序是"U1U2U3 U1U2U3"，展开后的逐片次数只保留数量信息，不含相对位置。
     */
    public int[] expand(int[] groupRepetitions) {
        int[] result = new int[aisleCount];
        for (int group = 0; group < starts.length; group++) {
            Arrays.fill(result, starts[group], starts[group] + sizes[group], groupRepetitions[group]);
        }
        return result;
    }

    /** 片所属的组下标；未登记组时每片自成一组，返回片本身。 */
    public int groupOf(int aisle) {
        int group = starts.length - 1;
        while (group > 0 && starts[group] > aisle) {
            group--;
        }
        return group;
    }

    /**
     * 逐片次数按组的顺序铺开：G0, U1, U2, U1, U2, ..., G1（返回每片的片下标）。
     *
     * <p>
     * 组内次数取首片的值；组内各片次数按定义一致，调用方不必先 {@link #expand(int[])}。
     */
    public int[] sliceOrder(int[] repetitions) {
        int total = 0;
        for (int group = 0; group < starts.length; group++) {
            total += repetitions[starts[group]] * sizes[group];
        }
        int[] order = new int[total];
        int index = 0;
        for (int group = 0; group < starts.length; group++) {
            int first = starts[group];
            int size = sizes[group];
            for (int repeat = 0, count = repetitions[first]; repeat < count; repeat++) {
                for (int offset = 0; offset < size; offset++) {
                    order[index++] = first + offset;
                }
            }
        }
        return order;
    }
}
