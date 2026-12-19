package org.gtlcore.gtlcore.api.machine.multiblock;

/**
 * 并行信息统一出口：理论值是当前机器配置给出的并行上限，实际值是当前配方实际展开的并行数。
 */
public interface IParallelInfo {

    long getTheoreticalParallel();

    long getActualParallel();

    default void updateTheoreticalParallel(long parallel) {}
}
