// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** Tick-based backoff for one failed suffix; events never shorten its quiet period. */
public final class ReplanRetry {

    private static final int MAX_DELAY = 600;

    private int failures;
    private long failedAt;
    private int delay;
    private long nextLogTick;
    private String loggedFailure = "";

    public int failed(long tick) {
        if (failures < Integer.MAX_VALUE) failures++;
        delay = Math.min(MAX_DELAY, 40 << Math.min(4, failures - 1));
        failedAt = tick;
        return delay;
    }

    public boolean ready(long tick) {
        return ready(tick, true);
    }

    boolean ready(long tick, boolean notified) {
        return tick - failedAt >= (notified ? delay : MAX_DELAY);
    }

    public boolean shouldLog(long tick, String failure) {
        if (failure.equals(loggedFailure) && tick < nextLogTick) return false;
        loggedFailure = failure;
        nextLogTick = tick + MAX_DELAY;
        return true;
    }

    public int failures() {
        return failures;
    }

    public void reset() {
        failures = 0;
        failedAt = 0;
        delay = 0;
        nextLogTick = 0;
        loggedFailure = "";
    }
}
