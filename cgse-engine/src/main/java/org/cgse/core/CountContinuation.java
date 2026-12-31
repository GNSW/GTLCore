// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.List;

/** An owned specialist frontier. Pausing does not finish the finite search or prove anything. */
interface CountContinuation extends AutoCloseable {
    /** A completed contradiction for the exact rows and intervals passed to this search. */
    interface WithProof extends CountContinuation {
        boolean infeasible();
    }

    boolean step();
    BigInteger[] counts();
    boolean matches(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper);
    long work();
    default long progress() { return 0; }
    @Override void close();
}
