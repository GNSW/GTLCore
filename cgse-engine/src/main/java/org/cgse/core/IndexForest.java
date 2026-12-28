// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

/** Dense ids with path halving. Callers own the array and choose which representative survives. */
final class IndexForest {
    private IndexForest() {}

    static int[] singletons(int length) {
        int[] parent = new int[length];
        for (int i = 0; i < length; i++) parent[i] = i;
        return parent;
    }

    static int root(int[] parent, int id) {
        while (id != parent[id]) {
            parent[id] = parent[parent[id]];
            id = parent[id];
        }
        return id;
    }
}
