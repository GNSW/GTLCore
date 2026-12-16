package org.gtlcore.gtlcore.api.machine.multiblock;

/**
 * @author EasterFG on 2024/12/5
 */
public interface ParallelMachine extends IParallelInfo {

    int getMaxParallel();

    @Override
    default long getTheoreticalParallel() {
        return getMaxParallel();
    }

    @Override
    default long getActualParallel() {
        return 0;
    }

    default boolean needConfirmMEStock() {
        return true;
    }
}
