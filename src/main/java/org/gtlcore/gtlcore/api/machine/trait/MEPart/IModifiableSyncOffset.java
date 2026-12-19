package org.gtlcore.gtlcore.api.machine.trait.MEPart;

public interface IModifiableSyncOffset {

    default int getOffset() {
        return 0;
    }

    default void setOffset(int offset) {}

    /**
     * Auto-pull performs a network-wide scan, so it is decimated relative to the
     * regular ME sync instead of running on every sync tick. A custom sync offset
     * is an explicit cadence chosen by the player, so it keeps the old behavior.
     * Default: 5 sync cycles = 200t at GTCEu's default 40t interval.
     */
    default int getAutoPullSyncPeriods() {
        return getOffset() == 0 ? 5 : 1;
    }
}
