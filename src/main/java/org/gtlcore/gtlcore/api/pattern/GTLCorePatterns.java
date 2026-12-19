package org.gtlcore.gtlcore.api.pattern;

import com.gregtechceu.gtceu.api.pattern.FactoryBlockPattern;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 组重复的声明入口。登记的是"哪一段连续片构成一个整体重复单元"，
 * 元数据在 {@code FactoryBlockPattern#build()} 时写进 {@link com.gregtechceu.gtceu.api.pattern.BlockPattern}。
 *
 * <pre>
 * FactoryBlockPattern pattern = FactoryBlockPattern.start()
 *         .aisle(G0...)
 *         .aisle(U1...)          // 第 1 片
 *         .aisle(U2...)          // 第 2 片
 *         .aisle(G1...);
 * GTLCorePatterns.group(pattern, 1, 2, 1, 8);   // 从第 1 片起 2 片为一组，整体重复 1~8 次
 * </pre>
 *
 * 未登记的 pattern 不产生任何元数据，行为与改造前完全一致。
 */
public final class GTLCorePatterns {

    /** FactoryBlockPattern -> 每组 {首片, 片数, 最小次数, 最大次数}。 */
    private static final Map<FactoryBlockPattern, List<int[]>> PENDING = new WeakHashMap<>();

    private GTLCorePatterns() {}

    /**
     * @param firstAisle 组内第一片在 pattern 中的下标（与调用 .aisle 的顺序一致，从 0 开始）
     * @param size       组包含的片数，必须 >= 1
     * @param min        最小重复次数，>= 0
     * @param max        最大重复次数，>= min
     */
    public static synchronized void group(FactoryBlockPattern pattern, int firstAisle, int size, int min, int max) {
        if (pattern == null) throw new IllegalArgumentException("repeatGroup: pattern is null");
        if (firstAisle < 0) throw new IllegalArgumentException("repeatGroup: firstAisle < 0");
        if (size < 1) throw new IllegalArgumentException("repeatGroup: size must be >= 1");
        if (min < 0 || max < min) throw new IllegalArgumentException("repeatGroup: bad range " + min + ".." + max);
        PENDING.computeIfAbsent(pattern, key -> new ArrayList<>()).add(new int[] { firstAisle, size, min, max });
    }

    /** 取出并清空该 pattern 登记的组，返回按首片升序排列的 {首片, 片数, 最小, 最大}。 */
    public static synchronized int[][] takeGroups(FactoryBlockPattern pattern) {
        List<int[]> groups = PENDING.remove(pattern);
        if (groups == null || groups.isEmpty()) return null;
        groups.sort((left, right) -> Integer.compare(left[0], right[0]));
        int[][] result = new int[groups.size()][];
        for (int i = 0; i < groups.size(); i++) result[i] = groups.get(i);
        for (int i = 1; i < result.length; i++) {
            if (result[i][0] < result[i - 1][0] + result[i - 1][1]) {
                throw new IllegalArgumentException(
                        "repeatGroup: groups overlap at aisle " + result[i][0] + " and " + result[i - 1][0]);
            }
        }
        return result;
    }
}
