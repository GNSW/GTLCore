// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;
import java.util.function.BooleanSupplier;

/** Sparse exact PLU. A suspended build owns the fill and the current elimination row. */
final class ExactSparseFactor implements AutoCloseable {

    private static final class Stop extends RuntimeException {
        Stop() { super(null, null, false, false); }
    }

    private final PlanningBudget budget;
    private final List<Map<Integer, ExactRational>> lower = new ArrayList<>(), upper = new ArrayList<>();
    private int[] permutation;
    private long memory, left;
    private Builder building;
    private boolean ready;

    static ExactSparseFactor build(List<Map<Integer, ExactRational>> columns, PlanningBudget budget, long allowance) {
        var factor = new ExactSparseFactor(columns, budget);
        factor.left = allowance;
        factor.advance(factor::charge);
        return factor.ready ? factor : null;
    }

    ExactSparseFactor(List<Map<Integer, ExactRational>> columns, PlanningBudget budget) {
        this.budget = budget;
        building = new Builder(columns);
    }

    boolean ready() { return ready; }

    /** The caller supplies one charge per operation. False suspends before consuming its input. */
    boolean advance(BooleanSupplier pay) {
        if (building == null) return true;
        try {
            if (!building.advance(pay)) return false;
            building = null;
            ready = true;
        } catch (Stop | ExactRational.PrecisionLimit stop) {
            close();
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
        return true;
    }

    private final class Builder {
        private final List<Map<Integer, ExactRational>> columns;
        private final List<Map<Integer, ExactRational>> rows = new ArrayList<>(), multipliers = new ArrayList<>();
        private final List<Set<Integer>> active = new ArrayList<>();
        private Iterator<Map.Entry<Integer, ExactRational>> terms;
        private Iterator<Integer> candidates, affected;
        private int j, k, chosen = -1, id;
        private ExactRational multiplier;

        Builder(List<Map<Integer, ExactRational>> columns) { this.columns = columns; }

        boolean advance(BooleanSupplier pay) {
            int n = columns.size();
            if (permutation == null) {
                reserve(1024L + 512L * n);
                permutation = new int[n];
                for (int i = 0; i < n; i++) {
                    if ((i & 255) == 255) budget.checkpoint();
                    rows.add(new TreeMap<>());
                    multipliers.add(new TreeMap<>());
                    active.add(new TreeSet<>());
                }
            }
            while (j < n) {
                if (terms == null) terms = columns.get(j).entrySet().iterator();
                while (terms.hasNext()) {
                    if (!pay.getAsBoolean()) return false;
                    var entry = terms.next();
                    if (entry.getValue().signum() == 0) continue;
                    reserve(896);
                    rows.get(entry.getKey()).put(j, entry.getValue());
                    active.get(j).add(entry.getKey());
                }
                terms = null;
                j++;
            }
            while (k < n) {
                if (candidates == null) {
                    if (!pay.getAsBoolean()) return false;
                    candidates = active.get(k).iterator();
                }
                if (affected == null) {
                    while (candidates.hasNext()) {
                        if (!pay.getAsBoolean()) return false;
                        id = candidates.next();
                        if (chosen < 0 || rows.get(id).size() < rows.get(chosen).size()) chosen = id;
                        if (rows.get(id).size() == 1) break;
                    }
                    if (chosen < 0) throw new Stop();
                    permutation[k] = chosen;
                    int removed = 0;
                    for (int column : rows.get(chosen).keySet()) {
                        if ((++removed & 255) == 0) budget.checkpoint();
                        active.get(column).remove(chosen);
                    }
                    affected = active.get(k).iterator();
                }
                var pivot = rows.get(chosen);
                while (terms != null || affected.hasNext()) {
                    if (terms == null) {
                        if (!pay.getAsBoolean()) return false;
                        id = affected.next();
                        affected.remove();
                        multiplier = rows.get(id).remove(k).divide(pivot.get(k));
                        reserve(896);
                        multipliers.get(id).put(k, multiplier);
                        terms = pivot.entrySet().iterator();
                    }
                    var row = rows.get(id);
                    while (terms.hasNext()) {
                        if (!pay.getAsBoolean()) return false;
                        var entry = terms.next();
                        int column = entry.getKey();
                        if (column == k) continue;
                        ExactRational old = row.getOrDefault(column, ExactRational.ZERO);
                        ExactRational value = old.subtract(multiplier.multiply(entry.getValue()));
                        if (value.signum() == 0) {
                            row.remove(column);
                            active.get(column).remove(id);
                        } else {
                            if (old.signum() == 0) {
                                reserve(896);
                                active.get(column).add(id);
                            }
                            row.put(column, value);
                        }
                    }
                    terms = null;
                }
                upper.add(pivot);
                lower.add(multipliers.get(chosen));
                k++;
                candidates = affected = null;
                chosen = -1;
            }
            return true;
        }
    }

    void solve(ExactRational[] vector, Runnable charge) {
        new Application(vector, false).advance(() -> { charge.run(); return true; });
    }

    void transpose(ExactRational[] vector, Runnable charge) {
        new Application(vector, true).advance(() -> { charge.run(); return true; });
    }

    /** Forward and backward substitution. The destination changes only after both passes. */
    final class Application {
        private final ExactRational[] vector, result;
        private final boolean transpose;
        private Iterator<Map.Entry<Integer, ExactRational>> entries;
        private Map.Entry<Integer, ExactRational> pending;
        private int i, copied;
        private boolean backward;

        Application(ExactRational[] vector, boolean transpose) {
            if (!ready || vector.length != permutation.length) throw new IllegalArgumentException("Invalid sparse basis solve");
            this.vector = vector;
            this.transpose = transpose;
            result = transpose ? vector.clone() : new ExactRational[vector.length];
        }

        boolean advance(BooleanSupplier pay) {
            return advance(pay, null);
        }

        // Reverse rows without off-diagonal terms have already paid their
        // arithmetic cost on entry. They still consume scheduling service.
        boolean advance(BooleanSupplier pay, BooleanSupplier service) {
            while (i >= 0) {
                if (i == result.length) {
                    backward = true;
                    i--;
                    continue;
                }
                var row = (transpose == backward ? lower : upper).get(i);
                if (entries == null) {
                    if (!backward) {
                        if (!pay.getAsBoolean()) return false;
                        result[i] = transpose ? result[i].divide(row.get(i)) : vector[permutation[i]];
                    } else if (service != null && row.size() == (transpose ? 0 : 1)) {
                        if (!service.getAsBoolean()) return false;
                    } else if ((i & 255) == 255) budget.checkpoint();
                    entries = row.entrySet().iterator();
                }
                while (pending != null || entries.hasNext()) {
                    if (pending == null) pending = entries.next();
                    int j = pending.getKey();
                    if (j != i) {
                        if (!pay.getAsBoolean()) return false;
                        if (transpose) result[j] = result[j].subtract(pending.getValue().multiply(result[i]));
                        else result[i] = result[i].subtract(pending.getValue().multiply(result[j]));
                    }
                    pending = null;
                }
                if (backward && !transpose) result[i] = result[i].divide(row.get(i));
                entries = null;
                i += backward ? -1 : 1;
            }
            if (transpose) {
                while (copied < result.length) {
                    if (service != null && !service.getAsBoolean()) return false;
                    vector[permutation[copied]] = result[copied];
                    copied++;
                }
            } else System.arraycopy(result, 0, vector, 0, result.length);
            return true;
        }
    }

    long bytes() {
        return memory;
    }

    private void reserve(long bytes) {
        if (!budget.tryReserve(bytes)) throw new Stop();
        memory += bytes;
    }

    private boolean charge() {
        if (left <= 0) {
            budget.checkpoint();
            throw new Stop();
        }
        budget.check();
        left--;
        return true;
    }

    @Override
    public void close() {
        building = null;
        budget.release(memory);
        memory = 0;
    }
}
