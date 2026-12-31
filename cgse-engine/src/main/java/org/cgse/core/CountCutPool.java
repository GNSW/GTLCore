// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

import org.cgse.core.ExactLinearProgram.Constraint;

/** Globally valid material rows and implications for one order. A guarded
 * inequality applies only when its original recipe is used. */
final class CountCutPool implements AutoCloseable, PlanningBudget.Reclaimable {
    private record Scope(Integer recipe, ExactLinearProgram.RowKey key) {}

    private static final class Entry {
        final Constraint row;
        final CountGuard condition;
        final long bytes;
        long uses;

        Entry(Constraint row, CountGuard condition, long bytes) {
            this.row = row;
            this.condition = condition;
            this.bytes = bytes;
        }
    }

    private final Map<Scope, Entry> entries = new LinkedHashMap<>();
    private final PlanningBudget budget;
    private List<Constraint> materials;
    private List<CountGuard> implications;
    private long memory, offered, reused, evicted;

    CountCutPool(PlanningBudget budget) {
        this.budget = budget;
    }

    boolean offer(Constraint candidate) {
        return offer(CountReduction.normalize(candidate), null);
    }

    void offer(CountGuard condition) {
        offer(condition.required(), condition);
    }

    // Compare right hand sides only within the same implication.
    private boolean offer(Constraint row, CountGuard condition) {
        var key = new Scope(condition == null ? null : condition.recipe(), row.key());
        var old = entries.get(key);
        if (old != null && old.row.upper().compareTo(row.upper()) <= 0) return false;
        // The map retains the original key. Share its immutable terms
        // when tightening a bound instead of keeping two row payloads.
        if (old != null) {
            row = new Constraint(old.row.terms(), row.upper());
            if (condition != null) condition = new CountGuard(condition.recipe(), row);
        }
        long bytes = 320 + CountConflictPool.rowBytes(row, budget);
        long extra = bytes - (old == null ? 0 : old.bytes);
        if (extra > 0 && !budget.tryReserveSpare(extra)) return false;
        try {
            var next = new Entry(row, condition, bytes);
            if (old != null) next.uses = old.uses;
            entries.put(key, next);
        } catch (RuntimeException | Error failure) {
            if (extra > 0) budget.release(extra);
            throw failure;
        }
        if (extra < 0) budget.release(-extra);
        memory += extra;
        invalidate();
        offered++;
        return true;
    }

    void used(Collection<Constraint> rows, CountGuard condition) {
        for (var row : rows) touch(new Scope(null, row.key()));
        if (condition != null) touch(new Scope(condition.recipe(), condition.required().key()));
    }

    private void touch(Scope key) {
        var entry = entries.remove(key);
        if (entry == null) return;
        if (entry.uses != Long.MAX_VALUE) entry.uses++;
        entries.put(new Scope(key.recipe(), entry.row.key()), entry);
        reused++;
        invalidate();
    }

    private void invalidate() {
        materials = null;
        implications = null;
    }

    private void publish() {
        if (materials != null) return;
        budget.wordOperations(0, entries.size());
        var rows = new ArrayList<Constraint>();
        var guards = new ArrayList<CountGuard>();
        var ranked = new ArrayList<>(entries.values());
        ranked.sort(Comparator.<Entry>comparingDouble(e -> (1.0 + e.uses) / e.bytes).reversed());
        for (var item : ranked) {
            if (item.condition == null) rows.add(item.row);
            else guards.add(item.condition);
        }
        materials = List.copyOf(rows);
        implications = List.copyOf(guards);
    }

    List<Constraint> snapshot() { publish(); return materials; }
    List<CountGuard> guards() { publish(); return implications; }

    @Override
    public void trim(long request, PlanningBudget.Pressure level) {
        if (level != PlanningBudget.Pressure.CACHE) return;
        for (var it = entries.values().iterator(); it.hasNext() && budget.shortage(request) > 0;) {
            var entry = it.next();
            it.remove();
            invalidate();
            budget.release(entry.bytes);
            memory -= entry.bytes;
            evicted++;
        }
    }

    void report() {
        if (offered != 0) budget.note("count_cut_pool", "offered=" + offered + "; reused=" + reused +
                "; retained=" + entries.size() + "; evicted=" + evicted + "; bytes=" + memory);
    }

    @Override
    public void close() {
        invalidate();
        entries.clear();
        budget.release(memory);
        memory = 0;
    }
}
