// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.List;

/** A bounded multi-source proposal submitted to ordinary backward expansion. */
abstract class RefillCover<K> implements AutoCloseable {
    abstract boolean step();
    abstract boolean exactSameInput();
    boolean completeBatchCover() { return exactSameInput(); }
    abstract List<GraphRecipe<K>> bindings();
    abstract BigInteger firstCount();
    abstract PlanStep word();
    abstract SequenceSummary<K> summary();
    @Override public abstract void close();
}
