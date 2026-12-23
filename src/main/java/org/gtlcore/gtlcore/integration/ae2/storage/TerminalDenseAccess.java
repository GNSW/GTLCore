package org.gtlcore.gtlcore.integration.ae2.storage;

/** Optional backing for counters owned by a terminal read. */
public interface TerminalDenseAccess {

    /** Detect writes to AE2's publicly exposed cached counter between service refreshes. */
    boolean gtlcore$takeCounterMutation();

    TerminalDenseCounter gtlcore$dense();

    void gtlcore$dense(TerminalDenseCounter counter);
}
