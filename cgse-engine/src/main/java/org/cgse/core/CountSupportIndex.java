// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import org.cgse.core.ExactLinearProgram.Constraint;

/** Selects a restricted row model. Owns no proof state. Workspace is charged by CountConditioning. */
final class CountSupportIndex {
    private final int live;
    private final int[] parent, sizes, frequency;
    private final BitSet present;
    private final List<Constraint> rows;
    private final PlanningBudget budget;
    private final Map<List<Integer>, Support> groups = new LinkedHashMap<>();
    private final Set<Map<Integer, BigInteger>> seen = new HashSet<>();
    private final Support[] head;
    private int next, richness;
    private Support best;
    private Iterator<Support> posting, queries;
    private boolean connected;

    CountSupportIndex(int size, int live, List<Constraint> rows, PlanningBudget budget) {
        this.live = live;
        this.rows = rows;
        this.budget = budget;
        budget.wordOperations(size, 3 * size);
        parent = IndexForest.singletons(size);
        sizes = new int[size];
        frequency = new int[size];
        present = new BitSet(size);
        head = new Support[size];
    }

    void connect(Set<Integer> ids) {
        budget.wordOperations(3 * ids.size(), ids.size());
        int root = IndexForest.root(parent, ids.iterator().next());
        for (int j : ids) parent[IndexForest.root(parent, j)] = root;
    }

    // The support of a row is its closure under the local binary capacities.
    // Contracting them once gives exactly the same closure, including chains.
    // A row fits in a closure iff every one of its components occurs in it.
    private static final class Support {
        final List<Integer> groups;
        final int size;
        int directions;
        Support next;

        Support(List<Integer> groups, int size) {
            this.groups = groups;
            this.size = size;
        }
    }

    // An orientation and its negation count as one direction. This score
    // only orders restrictions. Every original inequality is kept below.
    private static Map<Integer, BigInteger> direction(Map<Integer, BigInteger> terms) {
        if (terms.get(Collections.min(terms.keySet())).signum() > 0) return terms;
        var negative = new HashMap<Integer, BigInteger>();
        terms.forEach((j, a) -> negative.put(j, a.negate()));
        return negative;
    }

    // Freeze the capacity partition before indexing the first row. Yield
    // after each insertion and each query so a late index cannot take an
    // entire turn away from a competing search.
    boolean step() {
        budget.checkpoint();
        if (!connected) {
            budget.wordOperations(2 * parent.length, parent.length);
            for (int j = 0; j < parent.length; j++) {
                parent[j] = IndexForest.root(parent, j);
                sizes[parent[j]]++;
            }
            connected = true;
        }
        if (next < rows.size()) {
            insert(rows.get(next++));
            return false;
        }
        if (posting == null) posting = groups.values().iterator();
        if (posting.hasNext()) {
            Support r = posting.next();
            if (r.directions != 0) post(r);
            return false;
        }
        if (queries == null) queries = groups.values().iterator();
        if (!queries.hasNext()) return true;
        score(queries.next());
        return !queries.hasNext();
    }

    private void insert(Constraint row) {
        var terms = row.terms();
        if (terms.size() > 64 || terms.size() >= live) return;
        budget.wordOperations(4 * terms.size(), 2 * terms.size() + 1);
        var ids = new ArrayList<Integer>(terms.size());
        int size = 0;
        for (int j : terms.keySet()) {
            int id = parent[j];
            if (!present.get(id)) {
                present.set(id);
                ids.add(id);
                size += sizes[id];
            }
        }
        for (int id : ids) present.clear(id);
        if (size < 2 || size > 64 || size >= live) return;
        ids.sort(null);
        var support = groups.get(ids);
        if (support == null) {
            groups.put(ids, support = new Support(ids, size));
            for (int j : ids) frequency[j]++;
        }
        if (terms.size() > 1 && seen.add(direction(terms))) support.directions++;
    }

    // Index each distinct support once at its least common component.
    // Each superset query visits exactly one posting for a matching row.
    private void post(Support r) {
        budget.wordOperations(r.groups.size(), 1);
        int anchor = r.groups.get(0);
        for (int j : r.groups) if (frequency[j] < frequency[anchor]) anchor = j;
        r.next = head[anchor];
        head[anchor] = r;
    }

    private void score(Support s) {
        int same = 0;
        budget.wordOperations(3 * s.groups.size(), 1);
        for (int i : s.groups) present.set(i);
        for (int i : s.groups) {
            for (var r = head[i]; r != null; r = r.next) {
                budget.check();
                if (r == s) same += r.directions;
                else if (r.size < s.size && contains(present, r.groups)) same += r.directions;
            }
        }
        for (int i : s.groups) present.clear(i);
        if (same >= 2 && (best == null || (long) same * best.size > (long) richness * s.size)) {
            best = s;
            richness = same;
        }
    }

    private boolean contains(BitSet set, List<Integer> ids) {
        int i = 0;
        while (i < ids.size() && set.get(ids.get(i))) i++;
        budget.wordOperations(0, Math.min(i + 1, ids.size()));
        return i == ids.size();
    }

    BitSet subset() {
        if (best == null) return null;
        budget.wordOperations(0, parent.length);
        for (int i : best.groups) present.set(i);
        var chosen = new BitSet(parent.length);
        for (int j = 0; j < parent.length; j++) if (present.get(parent[j])) chosen.set(j);
        return chosen;
    }
}
