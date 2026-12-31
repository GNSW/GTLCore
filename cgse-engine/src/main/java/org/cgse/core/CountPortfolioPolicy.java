// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** Count objectives. All owners use the same AnytimeQueue for service. */
final class CountPortfolioPolicy {
    private CountPortfolioPolicy() {}

    enum Mode {
        FIRST_WITNESS,
        PROOF,
        IMPROVEMENT
    }
}
