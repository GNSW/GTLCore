package org.gtlcore.gtlcore.integration.ae2.storagegraph;

public enum SourceKind {
    FINITE,
    INFINITE,
    /** Infinite, but keeps the source's own figure instead of clamping it to {@code Integer.MAX_VALUE}. */
    INFINITE_EXACT,
    VOID,
    VIRTUAL,
    OPAQUE
}
