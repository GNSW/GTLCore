// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Function;
import java.util.function.IntFunction;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * Reprice a stalled word and a blocked successor together. Slot marginals
 * count copies or indivisible stacks. A single carry column per touched key
 * passes stock between batches; no product of the option lists is built.
 * A batch with internal returns uses a relaxation, so recovered batches are
 * paid again in order. This model supplies witnesses only, never a proof.
 */
final class CapturedTraceRematch<K> implements AutoCloseable {
    record Pick(int entry, BigInteger ordinal, BigInteger runs) {}

    private static final class Frame {
        final int entry;
        final BigInteger runs;
        final List<Map<Integer, BigInteger>> slots = new ArrayList<>();
        final Map<Integer, Integer> options = new HashMap<>();
        Frame(int entry, long runs) {
            this.entry = entry;
            this.runs = BigInteger.valueOf(runs);
        }
    }

    private static final class Balance {
        final Map<Integer, BigInteger> debit = new LinkedHashMap<>(), returns = new LinkedHashMap<>();
        BigInteger output = ZERO;
    }

    private final PlanningBudget budget;
    private final List<CapturedCatalog.Entry<K>> entries;
    private final Function<K, BigInteger> initial;
    private final IntFunction<CapturedRecipeDomain<K>> domains;
    private final List<Frame> frames = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    private final List<BigInteger> upper = new ArrayList<>();
    private final Map<K, Integer> carry = new LinkedHashMap<>();
    private final Map<K, Balance> balances = new LinkedHashMap<>();
    private final Map<K, BigInteger> stock = new LinkedHashMap<>();
    private final List<Pick> picks = new ArrayList<>();
    private Iterator<Map.Entry<K, Balance>> accounts;
    private CountLcg search;
    private BigInteger[] counts;
    private CapturedAllocationRecovery<K> recovery;
    private Iterator<BigInteger> ordinals;
    private Map<BigInteger, BigInteger> batches;
    private long memory;
    private int frame, slot, candidate, output;
    private boolean done, accepted;

    CapturedTraceRematch(List<CapturedCatalog.Entry<K>> entries, Function<K, BigInteger> initial,
                         IntFunction<CapturedRecipeDomain<K>> domains, PlanningBudget budget) {
        this.entries = entries;
        this.initial = initial;
        this.domains = domains;
        this.budget = budget;
        reserve(1536);
    }

    void append(int entry, long runs) {
        if (reserve(256)) frames.add(new Frame(entry, runs));
    }

    boolean step() {
        if (done) return true;
        budget.check();
        if (counts != null) recover(frames.get(frame));
        else if (search != null) {
            if (!search.step()) return false;
            counts = search.counts();
            search.close();
            search = null;
            if (counts == null) done = true;
            frame = 0;
        } else if (frame < frames.size()) build(frames.get(frame));
        else {
            if (!reserve(48L * upper.size())) return true;
            var low = new BigInteger[upper.size()];
            Arrays.fill(low, ZERO);
            search = CountLcg.proposal(rows, low, upper.toArray(BigInteger[]::new), budget, budget.remainingWork(), true);
        }
        return done;
    }

    private void build(Frame f) {
        var recipe = entries.get(f.entry).recipe();
        if (slot < recipe.inputs().size()) {
            var input = recipe.inputs().get(slot);
            if (candidate == 0) {
                if (!reserve(768L + 256L * input.candidates().size())) return;
                f.slots.add(new LinkedHashMap<>());
            }
            boolean mix = recipe.mixed(input);
            var copies = BigInteger.valueOf(input.multiplier());
            var total = mix ? copies.multiply(f.runs) : f.runs;
            var terms = f.slots.get(slot);
            if (candidate == input.candidates().size()) {
                if (terms.isEmpty()) { done = true; return; }
                equal(terms, total);
                slot++;
                candidate = 0;
                return;
            }
            int at = candidate++;
            var opt = input.candidates().get(at);
            var scale = mix ? ONE : copies;
            var cost = BigInteger.valueOf(opt.stack().amount()).multiply(scale);
            if (opt.configuration() || opt.reusable() || cost.signum() <= 0 || cost.bitLength() > 63) return;
            K key = opt.stack().what();
            var available = limit(key);
            if (available != null && available.compareTo(cost) < 0) return;
            if (!reserve(1024)) return;
            int id = upper.size();
            upper.add(total);
            // Preserve candidate coordinates until recovery, including gaps.
            terms.put(id, ONE);
            f.options.put(id, at);
            if (available != null) account(key).debit.put(id, cost);
            if (opt.remaining() != null && initial.apply(opt.remaining()) != null)
                account(opt.remaining()).returns.put(id, scale);
        } else if (output < recipe.outputs().size()) {
            var value = recipe.outputs().get(output++);
            if (initial.apply(value.what()) != null) {
                var balance = account(value.what());
                balance.output = balance.output.add(BigInteger.valueOf(value.amount()));
            }
        } else {
            if (accounts == null) accounts = balances.entrySet().iterator();
            if (accounts.hasNext()) {
                var e = accounts.next();
                carry(e.getKey(), e.getValue(), f.runs);
            } else {
                balances.clear();
                accounts = null;
                slot = output = 0;
                frame++;
            }
        }
    }

    private BigInteger limit(K key) {
        Integer col = carry.get(key);
        return col == null ? initial.apply(key) : upper.get(col);
    }

    private Balance account(K key) {
        return balances.computeIfAbsent(key, k -> {
            reserve(1792);
            return new Balance();
        });
    }

    private void equal(Map<Integer, BigInteger> terms, BigInteger rhs) {
        rows.add(new ExactLinearProgram.Constraint(terms, rhs));
        var inverse = new LinkedHashMap<Integer, BigInteger>();
        for (var e : terms.entrySet()) {
            budget.check();
            inverse.put(e.getKey(), e.getValue().negate());
        }
        rows.add(new ExactLinearProgram.Constraint(inverse, rhs.negate()));
    }

    private void carry(K key, Balance b, BigInteger runs) {
        var maximum = limit(key).add(b.output.multiply(runs));
        Integer previous = carry.get(key);
        var start = previous == null ? initial.apply(key) : ZERO;
        if (previous != null) b.debit.put(previous, ONE.negate());
        // The first execution must be paid before any return. With no
        // internal source the same holds for the entire batch.
        if (runs.equals(ONE) || b.returns.isEmpty() && b.output.signum() == 0)
            rows.add(new ExactLinearProgram.Constraint(b.debit, start));
        for (var credit : b.returns.entrySet()) {
            budget.check();
            maximum = maximum.add(upper.get(credit.getKey()).multiply(credit.getValue()));
            b.debit.merge(credit.getKey(), credit.getValue().negate(), BigInteger::add);
        }
        int next = upper.size();
        upper.add(maximum);
        b.debit.put(next, ONE);
        equal(b.debit, start.add(b.output.multiply(runs)));
        carry.put(key, next);
    }

    private void recover(Frame f) {
        if (ordinals != null) {
            if (ordinals.hasNext()) {
                var ordinal = ordinals.next();
                var runs = batches.get(ordinal);
                if (!reserve(256L + ordinal.bitLength() / 8L) || !pay(domains.apply(f.entry), ordinal, runs)) {
                    done = true;
                    return;
                }
                picks.add(new Pick(f.entry, ordinal, runs));
            } else {
                recovery.close();
                recovery = null;
                batches = null;
                ordinals = null;
                slot = 0;
                if (++frame == frames.size()) accepted = done = true;
            }
        } else if (recovery != null) {
            if (!recovery.step()) return;
            if (!recovery.complete()) { done = true; return; }
            batches = recovery.batches();
            ordinals = recovery.results().iterator();
        } else if (slot < f.slots.size()) {
            var allocation = new LinkedHashMap<Integer, BigInteger>();
            for (int id : f.slots.get(slot).keySet()) {
                budget.check();
                if (counts[id].signum() > 0) allocation.put(f.options.get(id), counts[id]);
            }
            f.slots.set(slot++, allocation);
        } else {
            recovery = new CapturedAllocationRecovery<>(entries.get(f.entry).recipe(), domains.apply(f.entry),
                    f.runs, f.slots, budget);
        }
    }

    private boolean pay(CapturedRecipeDomain<K> domain, BigInteger ordinal, BigInteger runs) {
        long mark = domain.markResolved();
        try {
            var binding = domain.resolve(ordinal);
            var paid = new LinkedHashMap<K, BigInteger>();
            for (var s : binding.slots()) {
                budget.check();
                paid.merge(s.key(), BigInteger.valueOf(s.amount()), BigInteger::add);
            }
            for (var e : paid.entrySet()) {
                budget.check();
                var key = e.getKey();
                var before = stock.getOrDefault(key, initial.apply(key));
                if (before == null) continue;
                var returned = BigInteger.valueOf(binding.outputs().getOrDefault(key, 0L));
                var loss = e.getValue().subtract(returned);
                var last = before.subtract(loss.multiply(runs.subtract(ONE)));
                if (before.min(last).compareTo(e.getValue()) < 0) return false;
                stock.put(key, before.subtract(e.getValue().multiply(runs)));
            }
            for (var e : binding.outputs().entrySet()) {
                budget.check();
                var key = e.getKey();
                var before = stock.getOrDefault(key, initial.apply(key));
                if (before != null) stock.put(key, before.add(BigInteger.valueOf(e.getValue()).multiply(runs)));
            }
            return true;
        } finally { budget.release(domain.transferResolved(mark)); }
    }

    boolean accepted() { return accepted; }
    List<Pick> picks() { return picks; }
    Map<K, BigInteger> stock() { return stock; }

    private boolean reserve(long bytes) {
        if (done || !budget.tryReserve(bytes)) { done = true; return false; }
        memory += bytes;
        return true;
    }

    @Override public void close() {
        if (search != null) search.close();
        if (recovery != null) recovery.close();
        budget.release(memory);
        memory = 0;
        done = true;
    }
}
