// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * Request-local projections of a captured flow. Prices are just a heuristic:
 * only the second pass, using every physical candidate and co-product, emits
 * inequalities. The original material and slot equations remain authoritative.
 */
final class CapturedPoolBounds<K> implements AutoCloseable {
    private enum Phase { INDEX, PRICES, MATERIALS, PROJECT, PEEL, RESIDUE, EMIT, DONE }

    private static final class Material {
        final int id, depth;
        final List<Integer> producers = new ArrayList<>();
        TreeMap<Integer, ExactRational> pivot;
        ExactRational price;
        BigInteger weight, step = BigInteger.ZERO;
        Material next;
        boolean marked, live;

        Material(int id, int depth) { this.id = id; this.depth = depth; }
    }

    private static final class Layer {
        final Map<Integer, BigInteger> delta = new LinkedHashMap<>();
        Material head;
        BigInteger upper = BigInteger.ZERO;
    }

    private final int size;
    private final IntFunction<CapturedRecipe<K>> recipes;
    private final IntUnaryOperator columns;
    private final K target;
    private final Function<K, BigInteger> available;
    private final Set<K> external;
    private final Map<K, Long> seeds;
    private final Map<K, Integer> supplies;
    private final PlanningBudget budget;
    private final Map<K, Material> byKey = new HashMap<>();
    private final List<Material> materials = new ArrayList<>();
    private final List<K> keys = new ArrayList<>();
    private final List<Layer> layers = new ArrayList<>();
    private record Arc(int from, int to) {}
    private final Map<Arc, List<Integer>> conversions = new HashMap<>();
    private final List<Integer> reversible = new ArrayList<>();
    private Map<K, Long> units;
    private final List<ExactLinearProgram.Constraint> cuts = new ArrayList<>();
    private final ArrayDeque<Integer> empty = new ArrayDeque<>();
    private final Map<Integer, BigInteger> frontier = new TreeMap<>();
    private Iterator<Map.Entry<Integer, BigInteger>> changes, coefficients;
    private ExactLinearProgram.RowBuilder row;
    private boolean tightens;
    private long rowBytes;
    private final int[] liveOutputs;
    private long left, memory, retained, incidences;
    private Phase phase = Phase.INDEX;
    private int rule, output, anchor, slot, candidate, depth, cursor, last;
    private Material first;
    private BigInteger firstAmount, cheapest;
    private TreeMap<Integer, ExactRational> balance = new TreeMap<>(), equation;
    private Iterator<Map.Entry<Integer, ExactRational>> terms;
    private ExactRational factor, value;
    private BigInteger scale = BigInteger.ONE, upper = BigInteger.ZERO, residues = BigInteger.ZERO, minimum;
    private int marked, trapLast = -1;
    private Iterator<Integer> removing;

    CapturedPoolBounds(int size, IntFunction<CapturedRecipe<K>> recipes, IntUnaryOperator columns,
                       K target, Function<K, BigInteger> available, Set<K> external, Map<K, Long> seeds,
                       Map<K, Integer> supplies, PlanningBudget budget, long allowance) {
        this.size = size;
        this.recipes = recipes;
        this.columns = columns;
        this.target = target;
        this.available = available;
        this.external = external;
        this.seeds = seeds;
        this.supplies = supplies;
        this.budget = budget;
        left = Math.min(allowance, budget.remainingCompilationWork() / 2);
        if (left <= 0 || !reserve(2048L + 4L * size)) {
            liveOutputs = null;
            phase = Phase.DONE;
        } else {
            liveOutputs = new int[size];
        }
    }

    // A slice can pause in a wide slot, a sparse elimination or a trap walk.
    // Dropping an unfinished projection leaves the underlying model intact.
    boolean step() {
        try {
            for (int i = 0; i < 32 && phase != Phase.DONE; i++) {
                if (left-- <= 0 || budget.remainingCompilationWork() == 0) {
                    phase = Phase.DONE;
                    break;
                }
                budget.compilationCheck();
                switch (phase) {
                    case INDEX -> index();
                    case PRICES -> price();
                    case MATERIALS -> activate();
                    case PROJECT -> project();
                    case PEEL -> peel();
                    case RESIDUE -> residue();
                    case EMIT -> emit();
                    case DONE -> { }
                }
            }
        } catch (ExactRational.PrecisionLimit tooWide) {
            phase = Phase.DONE;
        }
        return phase == Phase.DONE;
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) {
            phase = Phase.DONE;
            return false;
        }
        memory += bytes;
        return true;
    }

    private Material material(K key, int level) {
        var existing = byKey.get(key);
        if (existing != null) return existing;
        if ((external.contains(key) && key.equals(target)) || !reserve(1280)) {
            phase = Phase.DONE;
            return null;
        }
        var m = new Material(materials.size(), level);
        materials.add(m);
        keys.add(key);
        byKey.put(key, m);
        while (layers.size() <= level) layers.add(new Layer());
        return m;
    }

    // Prefer equal debit within a choice, and equal aggregate input/output
    // across conversions. Discovery order pivots products before raw inputs.
    // These advisory equations never constrain the integer solution.
    private void index() {
        if (materials.isEmpty()) {
            material(target, 0);
            return;
        }
        if (equation != null) {
            eliminate();
            return;
        }
        if (rule == size) {
            cursor = materials.size();
            phase = Phase.PRICES;
            return;
        }
        var r = recipes.apply(rule);
        if (r.captureBounded()) { phase = Phase.DONE; return; }
        // Producers are discovered from requested outputs. A previously
        // unseen co-product in position zero is not the requested output.
        if (depth == 0 && r.outputs().size() > 1 && anchor < r.outputs().size()) {
            var known = byKey.get(r.outputs().get(anchor++).what());
            if (known != null) depth = known.depth + 1;
            return;
        }
        if (output < r.outputs().size()) {
            var out = r.outputs().get(output++);
            if (out.amount() <= 0 || !reserve(128)) { phase = Phase.DONE; return; }
            var m = material(out.what(), depth);
            if (m == null) return;
            if (depth == 0) depth = m.depth + 1;
            m.producers.add(rule);
            var amount = BigInteger.valueOf(out.amount());
            m.step = m.step.gcd(amount);
            add(balance, m.id, ExactRational.of(amount));
        } else if (slot < r.inputs().size()) {
            var input = r.inputs().get(slot);
            if (input.candidates().isEmpty() || input.multiplier() <= 0) { phase = Phase.DONE; return; }
            var c = input.candidates().get(candidate++);
            if (c.remaining() != null || c.family() != null || c.configuration() || c.reusable() ||
                    c.stack().amount() <= 0) { phase = Phase.DONE; return; }
            var m = material(c.stack().what(), depth);
            if (m == null) return;
            var amount = BigInteger.valueOf(c.stack().amount());
            var debit = amount.multiply(BigInteger.valueOf(input.multiplier()));
            m.step = m.step.gcd(r.mixed(input) ? amount : debit);
            if (candidate == 1) {
                first = m;
                firstAmount = amount;
                add(balance, m.id, ExactRational.of(debit.negate()));
            } else {
                equation = new TreeMap<>();
                add(equation, first.id, ExactRational.of(firstAmount));
                add(equation, m.id, ExactRational.of(amount.negate()));
            }
            if (candidate == input.candidates().size()) { slot++; candidate = 0; }
        } else {
            equation = balance;
            balance = new TreeMap<>();
            rule++;
            depth = output = slot = anchor = 0;
        }
    }

    private void add(TreeMap<Integer, ExactRational> row, int id, ExactRational amount) {
        var old = row.get(id);
        if (old == null && !reserve(768)) return;
        var sum = old == null ? amount : old.add(amount);
        if (sum.signum() != 0) row.put(id, sum);
        else {
            row.remove(id);
            discardTerms(1);
        }
    }

    private void discardTerms(int n) {
        long bytes = 768L * n;
        budget.release(bytes);
        memory -= bytes;
    }

    private void eliminate() {
        if (terms != null && terms.hasNext()) {
            var term = terms.next();
            add(equation, term.getKey(), term.getValue().multiply(factor));
            return;
        }
        terms = null;
        // An inconsistent exchange can force the entire price vector to
        // zero. Ignore that preference and retain its exact residual later.
        if (equation.size() < 2) {
            discardTerms(equation.size());
            equation = null;
            return;
        }
        var lead = equation.firstEntry();
        var m = materials.get(lead.getKey());
        if (m.pivot == null) {
            m.pivot = equation;
            equation = null;
        } else {
            factor = lead.getValue().negate().divide(m.pivot.firstEntry().getValue());
            terms = m.pivot.entrySet().iterator();
        }
    }

    private void price() {
        if (terms != null && terms.hasNext()) {
            var term = terms.next();
            value = value.subtract(term.getValue().multiply(materials.get(term.getKey()).price));
            return;
        }
        if (terms != null) {
            var m = materials.get(cursor);
            m.price = value.divide(m.pivot.firstEntry().getValue());
            discardTerms(m.pivot.size());
            m.pivot = null;
            var d = m.price.denominator();
            scale = ExactRational.of(scale.divide(scale.gcd(d)).multiply(d)).numerator();
            terms = null;
        }
        if (cursor == 0) { phase = Phase.MATERIALS; return; }
        var m = materials.get(--cursor);
        if (m.pivot == null) m.price = ExactRational.ONE;
        else {
            value = ExactRational.ZERO;
            terms = m.pivot.entrySet().iterator();
            terms.next();
        }
    }

    private void activate() {
        if (cursor == materials.size()) {
            rule = cursor = 0;
            phase = Phase.PROJECT;
            return;
        }
        K key = keys.get(cursor);
        var m = materials.get(cursor++);
        // Unlimited inputs carry no finite capacity and cannot witness a
        // required remaining token. All other coefficients must be positive.
        if (external.contains(key)) {
            m.weight = BigInteger.ZERO;
            return;
        }
        var numerator = m.price.numerator().abs();
        m.weight = numerator.signum() == 0 ? scale : scale.divide(m.price.denominator()).multiply(numerator);
        var capacity = available.apply(key);
        // Preserve the physical quantum while the projection already has it.
        // The stock walk only uses whole multiples and checks each port again.
        if (materials.size() < Long.SIZE && m.step.compareTo(BigInteger.ONE) > 0 && m.step.bitLength() < Long.SIZE) {
            if (units == null) units = new HashMap<>();
            units.put(key, m.step.longValue());
        }
        var layer = layers.get(m.depth);
        layer.upper = layer.upper.add(capacity.multiply(m.weight));
        Integer credit = supplies.get(key);
        if (credit != null) delta(m.depth, credit, m.weight.negate());
        // Every change is a multiple of step. A variable credit destroys
        // that congruence, and forced target stock is not a physical balance.
        else if (!key.equals(target) && m.step.signum() > 0) {
            var remainder = capacity.mod(m.step).multiply(m.weight);
            layer.upper = layer.upper.subtract(remainder);
            residues = residues.add(remainder);
        }
        m.live = !key.equals(target) && seeds.getOrDefault(key, 0L) == 0;
        m.marked = capacity.signum() > 0;
    }

    // A layer prices every key outside it at zero. Consequently a slot
    // contributes nothing until its LAST option enters, then exactly the
    // cheapest full debit. Only store these changes, not a dense layer table.
    private void project() {
        if (rule == size) { phase = Phase.PEEL; return; }
        var r = recipes.apply(rule);
        int column = columns.applyAsInt(rule);
        if (output < r.outputs().size()) {
            var out = r.outputs().get(output++);
            var m = byKey.get(out.what());
            if (m.live) liveOutputs[rule]++;
            delta(m.depth, column, m.weight.multiply(BigInteger.valueOf(out.amount())).negate());
        } else if (slot < r.inputs().size()) {
            var input = r.inputs().get(slot);
            var option = input.candidates().get(candidate++).stack();
            var m = byKey.get(option.what());
            var cost = m.weight.multiply(BigInteger.valueOf(option.amount()));
            cheapest = cheapest == null ? cost : cheapest.min(cost);
            last = Math.max(last, m.depth);
            if (candidate == input.candidates().size()) {
                delta(last, column, cheapest.multiply(BigInteger.valueOf(input.multiplier())));
                last = candidate = 0;
                cheapest = null;
                slot++;
            }
        } else {
            if (liveOutputs[rule] == 0) empty.addLast(rule);
            conversion(r, column);
            rule++;
            output = slot = 0;
        }
    }

    private void conversion(CapturedRecipe<K> r, int column) {
        if (r.outputs().size() != 1 || r.inputs().size() != 1) return;
        var in = r.inputs().get(0);
        if (in.candidates().size() != 1) return;
        var a = in.candidates().get(0).stack();
        var b = r.outputs().get(0);
        var from = byKey.get(a.what());
        var to = byKey.get(b.what());
        if (from == to || from.weight.signum() == 0) return;
        var cost = from.weight.multiply(BigInteger.valueOf(a.amount())).multiply(BigInteger.valueOf(in.multiplier()));
        if (!cost.equals(to.weight.multiply(BigInteger.valueOf(b.amount()))) || !reserve(256)) return;
        var direct = new Arc(from.id, to.id);
        var opposite = conversions.get(new Arc(to.id, from.id));
        if (opposite != null) {
            if (!conversions.containsKey(direct)) reversible.addAll(opposite);
            reversible.add(column);
        }
        conversions.computeIfAbsent(direct, ignored -> new ArrayList<>()).add(column);
    }

    private void delta(int level, int column, BigInteger change) {
        if (change.signum() != 0 && reserve(320)) merge(layers.get(level).delta, column, change);
    }

    private static void merge(Map<Integer, BigInteger> row, int column, BigInteger change) {
        if (row.merge(column, change, BigInteger::add).signum() == 0) row.remove(column);
    }

    // Greatest trap excluding the target and all promised reserves. If a
    // firing can consume the last token without returning one, remove all
    // its possible inputs and propagate loss of its producers' last output.
    private void peel() {
        if (removing != null && removing.hasNext()) {
            int producer = removing.next();
            if (--liveOutputs[producer] == 0) empty.addLast(producer);
        } else if (empty.isEmpty()) {
            if (trapLast < 0) phase = Phase.RESIDUE;
            else shrink();
        } else {
            var inputs = recipes.apply(empty.getFirst()).inputs();
            if (slot == inputs.size()) {
                empty.removeFirst();
                slot = 0;
                return;
            }
            var options = inputs.get(slot).candidates();
            var m = byKey.get(options.get(candidate++).stack().what());
            if (m.live) remove(m);
            if (candidate == options.size()) { slot++; candidate = 0; }
        }
    }

    private void remove(Material m) {
        m.live = false;
        if (trapLast >= 0 && m.marked) marked--;
        removing = m.producers.iterator();
    }

    private void residue() {
        if (cursor < materials.size()) {
            var m = materials.get(cursor++);
            if (m.live) {
                if (m.marked) marked++;
                var layer = layers.get(m.depth);
                m.next = layer.head;
                layer.head = m;
                minimum = minimum == null ? m.weight : minimum.min(m.weight);
            }
            return;
        }
        // The same final token can witness both bounds. Never add them.
        residues = marked > 0 ? minimum.subtract(residues).max(BigInteger.ZERO) : BigInteger.ZERO;
        cursor = 0;
        trapLast = layers.size() - 1;
        phase = residues.signum() > 0 ? Phase.PEEL : Phase.EMIT;
    }

    /**
     * Find the first layer containing a marked trap. Peel the deepest
     * remaining layer, propagating each lost return just as above. Once
     * the last mark disappears the pre-removal prefix still guaranteed a
     * token. Outer supplies cannot replace that token until they actually
     * enter the inner pool. Each live material is removed at most once.
     */
    private void shrink() {
        if (marked == 0 || trapLast == 0) { phase = Phase.EMIT; return; }
        var layer = layers.get(trapLast);
        if (layer.head == null) {
            trapLast--;
        } else {
            var m = layer.head;
            layer.head = m.next;
            if (m.live) remove(m);
        }
    }

    // A wide frontier can contain every active producer. Freeze each row
    // incrementally in column order without sorting or copying it at yield.
    private void emit() {
        if (changes != null) {
            if (changes.hasNext()) {
                var term = changes.next();
                merge(frontier, term.getKey(), term.getValue());
                return;
            }
            changes = null;
            if (cursor == 1 || frontier.isEmpty() && upper.signum() >= 0) return;
            rowBytes = 256L + upper.bitLength() / 8L;
            if (!reserve(rowBytes)) return;
            row = new ExactLinearProgram.RowBuilder();
            tightens = upper.signum() < 0;
            coefficients = frontier.entrySet().iterator();
        } else if (coefficients != null) {
            if (coefficients.hasNext()) {
                var term = coefficients.next();
                long bytes = 192L + term.getValue().bitLength() / 8L;
                if (!reserve(bytes)) return;
                rowBytes += bytes;
                tightens |= term.getValue().signum() > 0;
                row.add(term.getKey(), term.getValue());
                return;
            }
            if (tightens) {
                cuts.add(row.build(upper));
                retained += rowBytes;
                incidences += frontier.size();
            } else {
                budget.release(rowBytes);
                memory -= rowBytes;
            }
            row = null;
            coefficients = null;
        } else if (cursor < layers.size()) {
            var layer = layers.get(cursor);
            var rhs = cursor++ == trapLast ? layer.upper.subtract(residues) : layer.upper;
            upper = upper.add(rhs);
            if (!layer.delta.isEmpty() || rhs.signum() < 0) changes = layer.delta.entrySet().iterator();
        } else phase = Phase.DONE;
    }

    // A redundant row must not push an otherwise admissible model past
    // the shared count engine's indexing or workspace boundary.
    boolean fits(int variables, int rows, long terms) {
        if (cuts.isEmpty()) return false;
        rows += cuts.size();
        terms += incidences;
        long work = budget.remainingWork() / 8;
        long keep = retained + preferenceBytes();
        long need = 32L * variables + CountLcg.workspaceBytes(variables, rows, terms);
        return (work >= 1024 || work > variables + (long) rows + terms) &&
                CountModelViews.admissible(variables, rows, terms, budget) &&
                need - (memory - keep) <= budget.availableBytes();
    }

    private long preferenceBytes() {
        return (reversible.isEmpty() ? 0 : 64L + 32L * reversible.size()) +
                (units == null ? 0 : 128L + 128L * units.size());
    }

    List<Integer> reversible() { return reversible; }
    Map<K, Long> units() { return units == null ? Map.of() : units; }

    long admit(List<ExactLinearProgram.Constraint> rows) {
        if (cuts.isEmpty()) return 0;
        rows.addAll(cuts);
        budget.note("flow_pools", "materials=" + materials.size() + "; cuts=" + cuts.size());
        retained += preferenceBytes();
        memory -= retained;
        return retained;
    }

    @Override public void close() {
        budget.release(memory);
        memory = 0;
    }
}
