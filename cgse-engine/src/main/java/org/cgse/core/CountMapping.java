// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/** Exact affine pullback of rows and forbidden conjunctions; never approximates a literal. */
final class CountMapping {

    record Expression(Map<Integer, BigInteger> terms, BigInteger constant) {

        Expression {
            terms = Map.copyOf(terms);
        }

        static Expression variable(int id) {
            return new Expression(Map.of(id, BigInteger.ONE), BigInteger.ZERO);
        }
    }

    private final List<Expression> coordinates;
    private final List<ExactLinearProgram.Constraint> guards;

    CountMapping(List<Expression> coordinates) {
        this(coordinates, List.of());
    }

    CountMapping(List<Expression> coordinates, List<ExactLinearProgram.Constraint> guards) {
        this.coordinates = List.copyOf(coordinates);
        this.guards = List.copyOf(guards);
    }

    List<Expression> coordinates() {
        return coordinates;
    }

    boolean unconditional() {
        return guards.isEmpty();
    }

    /** x=f(y), y=g(z): preserve exact constants and every mapping guard. */
    CountMapping then(CountMapping next, PlanningBudget budget) {
        List<Expression> result = new ArrayList<>();
        for (var expression : coordinates) {
            var mapped = next.row(new ExactLinearProgram.Constraint(expression.terms(), expression.constant().negate()), budget);
            result.add(new Expression(mapped.terms(), mapped.upper().negate()));
        }
        List<ExactLinearProgram.Constraint> conditions = new ArrayList<>(next.guards);
        for (var guard : guards) conditions.add(next.row(guard, budget));
        return new CountMapping(result, conditions);
    }

    BigInteger[] restore(BigInteger[] values, PlanningBudget budget) {
        BigInteger[] result = new BigInteger[coordinates.size()];
        for (int i = 0; i < result.length; i++) {
            var expression = coordinates.get(i);
            BigInteger value = expression.constant();
            for (var term : expression.terms().entrySet()) {
                budget.check();
                value = value.add(term.getValue().multiply(values[term.getKey()]));
            }
            result[i] = value;
        }
        return result;
    }

    ExactLinearProgram.Constraint row(ExactLinearProgram.Constraint input, PlanningBudget budget) {
        Map<Integer, BigInteger> terms = new LinkedHashMap<>();
        BigInteger upper = input.upper();
        for (var term : input.terms().entrySet()) {
            budget.check();
            Expression coordinate = coordinates.get(term.getKey());
            upper = upper.subtract(term.getValue().multiply(coordinate.constant));
            for (var entry : coordinate.terms.entrySet()) {
                budget.check();
                terms.merge(entry.getKey(), entry.getValue().multiply(term.getValue()), BigInteger::add);
            }
        }
        terms.values().removeIf(value -> value.signum() == 0);
        return new ExactLinearProgram.Constraint(terms, upper);
    }

    CountConflict conflict(CountConflict input, PlanningBudget budget) {
        List<ExactLinearProgram.Constraint> result = new ArrayList<>(guards);
        for (var assumption : input.assumptions()) result.add(row(assumption, budget));
        return new CountConflict(result);
    }

    List<CountConflict> conflicts(Collection<CountConflict> values, PlanningBudget budget) {
        List<CountConflict> result = new ArrayList<>();
        for (var value : values) result.add(conflict(value, budget));
        return result;
    }

    static CountMapping representatives(int[] indices) {
        return representatives(indices, List.of());
    }

    static CountMapping representatives(int[] indices, List<ExactLinearProgram.Constraint> guards) {
        return new CountMapping(Arrays.stream(indices).mapToObj(Expression::variable).toList(), guards);
    }

    static CountMapping sums(List<List<Integer>> groups, BigInteger[] shifts) {
        List<Expression> expressions = new ArrayList<>();
        for (var group : groups) {
            Map<Integer, BigInteger> terms = new LinkedHashMap<>();
            BigInteger constant = BigInteger.ZERO;
            for (int id : group) {
                terms.put(id, BigInteger.ONE);
                constant = constant.subtract(shifts[id]);
            }
            expressions.add(new Expression(terms, constant));
        }
        return new CountMapping(expressions);
    }

    private static final long HEADER = 128L;
    private static final long ENTRY = 192L; // row or map entry plus a small integer

    // Reserve the potential pullback before materializing its coefficient
    // maps. Distinct columns can merge, cancel, or duplicate a guard. Settle
    // only the actual normalized rows once the temporary maps are gone.
    private long workspace(CountConflict conflict, PlanningBudget budget) {
        long bytes = HEADER + ENTRY * (guards.size() + (long) conflict.assumptions().size());
        for (var guard : guards) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (guard.terms().size() > (Long.MAX_VALUE - bytes) / ENTRY) return Long.MAX_VALUE;
            bytes += ENTRY * guard.terms().size();
        }
        for (var row : conflict.assumptions()) {
            for (int id : row.terms().keySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                int width = coordinates.get(id).terms().size();
                if (width > (Long.MAX_VALUE - bytes) / ENTRY) return Long.MAX_VALUE;
                bytes += ENTRY * width;
            }
        }
        return bytes;
    }

    /**
     * Optional facts in the owner's coordinates. Each producer stays alive
     * until its exact pullback finishes or another strategy wins. A refusal
     * discards one whole conjunction, never its guard or another producer.
     */
    static final class Archive implements AutoCloseable, PlanningBudget.Reclaimable {
        private record Entry(CountConflict conflict, long bytes) {}
        private static final class Pending {
            final List<CountConflict> source;
            final CountMapping mapping;
            int next;

            Pending(List<CountConflict> source, CountMapping mapping) {
                this.source = source;
                this.mapping = mapping;
            }
        }

        private final PlanningBudget budget;
        private final List<Entry> entries = new ArrayList<>();
        private Map<Object, Pending> pending;
        private long memory;

        Archive(PlanningBudget budget) {
            this.budget = budget;
        }

        List<CountConflict> snapshot() {
            return entries.isEmpty() ? List.of() : entries.stream().map(Entry::conflict).toList();
        }

        boolean collect(Object producer, Supplier<List<CountConflict>> source, Supplier<CountMapping> mapping) {
            return collect(producer, source, mapping, null);
        }

        // An order literal means x >= lower + k. Decode each literal exactly,
        // without interpreting its Boolean truth value as an affine variable.
        boolean literals(Object producer, Supplier<List<CountConflict>> source, Function<CountConflict, CountConflict> decode) {
            return collect(producer, source, null, decode);
        }

        private boolean collect(Object producer, Supplier<List<CountConflict>> source, Supplier<CountMapping> mapping,
                                Function<CountConflict, CountConflict> decode) {
            var stream = pending == null ? null : pending.get(producer);
            if (stream == null) {
                var conflicts = source.get();
                if (conflicts.isEmpty()) return true;
                stream = new Pending(conflicts, mapping == null ? null : mapping.get());
            }
            int start = entries.size(), first = stream.next;
            try {
                while (stream.next < stream.source.size()) {
                    if (stream.next != first && budget.yieldRequested()) {
                        if (pending == null) pending = new IdentityHashMap<>();
                        pending.put(producer, stream);
                        return false;
                    }
                    budget.operation(PlanningBudget.Operation.SCAN, 0);
                    if (budget.availableBytes() < HEADER) break;
                    append(stream.source.get(stream.next++), stream.mapping, decode);
                }
                abandon(producer);
                return true;
            } catch (RuntimeException | Error failure) {
                // Preserve earlier completed turns, undo the interrupted one.
                while (entries.size() > start) drop();
                stream.next = first;
                throw failure;
            }
        }

        private void append(CountConflict input, CountMapping mapping, Function<CountConflict, CountConflict> decode) {
            long scratch = mapping != null ? mapping.workspace(input, budget)
                    : decode != null ? HEADER + 2 * ENTRY * input.assumptions().size() : 0;
            if (scratch != 0 && !budget.tryReserveSpare(scratch)) return;
            try {
                var conflict = mapping != null ? mapping.conflict(input, budget)
                        : decode != null ? decode.apply(input) : input;
                if (conflict == null) return; // A decoder must reject an unsupported conjunction as a whole.
                long bytes = HEADER;
                for (var row : conflict.assumptions()) bytes += 128L + CountConflictPool.rowBytes(row, budget);
                if (bytes > scratch && !budget.tryReserveSpare(bytes - scratch)) return;
                if (bytes < scratch) budget.release(scratch - bytes);
                scratch = bytes;
                entries.add(new Entry(conflict, bytes));
                memory += bytes;
                scratch = 0;
            } finally {
                if (scratch != 0) budget.release(scratch);
            }
        }

        /** Move the paid prefix to a branch. Its producer may still be paused. */
        long drain(Set<CountConflict> destination) {
            long transferred = 0;
            for (var entry : entries) if (destination.add(entry.conflict)) transferred += entry.bytes;
            if (transferred < memory) budget.release(memory - transferred);
            entries.clear();
            memory = 0;
            return transferred;
        }

        void abandon(Object producer) {
            if (pending != null) pending.remove(producer);
        }

        private void drop() {
            long bytes = entries.remove(entries.size() - 1).bytes;
            memory -= bytes;
            budget.release(bytes);
        }

        @Override
        public void trim(long request, PlanningBudget.Pressure level) {
            if (level != PlanningBudget.Pressure.CACHE) return;
            while (!entries.isEmpty() && budget.shortage(request) > 0) drop();
        }

        @Override
        public void close() {
            pending = null;
            entries.clear();
            if (memory != 0) budget.release(memory);
            memory = 0;
        }
    }
}
