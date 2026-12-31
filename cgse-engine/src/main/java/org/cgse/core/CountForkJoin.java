// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Optional constructive probe for a peeled suffix. Index shortest arms from
 * initially fundable binary forks. A join must trace to opposite arms of one fork
 * and return a resource it used. A missed path or unfunded word has no proof value.
 */
final class CountForkJoin<K> implements CountShellCompilation.Proposal {
    private record Path<K>(int fork, K arm, int via, K predecessor) {}
    private record Action(int id, BigInteger runs) {}
    private static final class Stop extends RuntimeException {
        Stop() { super(null, null, false, false); }
    }

    private final RecipeCountModel<K> model;
    private final CountShellCompilation<K> shell;
    private final PlanningBudget budget;
    private final Map<K, List<Integer>> edges = new HashMap<>();
    private final Map<K, Path<K>> paths = new HashMap<>();
    private final Deque<K> queue = new ArrayDeque<>();
    private final List<Integer> joins = new ArrayList<>();
    private final List<PlanStep> program = new ArrayList<>();
    private final Map<K, BigInteger> held = new HashMap<>();
    private BigInteger[] counts;
    private PlanStep witness;
    private int cursor, nextJoin;
    private Iterator<Integer> adjacent = Collections.emptyIterator();
    private K from;
    private long memory;

    static <K> CountForkJoin<K> create(RecipeCountModel<K> model, CountShellCompilation<K> shell) {
        if (!shell.possibleForkJoin() || !shell.targetPeeled() || model.graphMode != GraphMode.FULL ||
                model.budget.proofJournal() != null) return null;
        // One predecessor per key, one edge per unary arm recipe. Accepted
        // words use disjoint recipes, including their compressed repetitions.
        long bytes = 4096L + 1536L * model.recipes.size() + 2048L * model.keys.size();
        if (!model.budget.tryReserve(bytes)) return null;
        try {
            return new CountForkJoin<>(model, shell, bytes);
        } catch (RuntimeException | Error failure) {
            model.budget.release(bytes);
            throw failure;
        }
    }

    private CountForkJoin(RecipeCountModel<K> model, CountShellCompilation<K> shell, long bytes) {
        this.model = model;
        this.shell = shell;
        this.memory = bytes;
        budget = model.budget;
        counts = new BigInteger[model.recipes.size()];
    }

    @Override
    public boolean step() {
        try {
            return advance();
        } catch (Stop stop) {
            return true;
        }
    }

    private void charge(int bits) {
        budget.operation(PlanningBudget.Operation.INTEGER, bits);
    }

    private boolean advance() {
        budget.check();
        if (cursor < counts.length) {
            index(cursor++);
            return false;
        }
        if (adjacent.hasNext()) {
            int id = adjacent.next();
            K output = model.recipes.get(id).outputs().keySet().iterator().next();
            Path<K> parent = paths.get(from);
            visit(output, new Path<>(parent.fork(), parent.arm(), id, from));
            return false;
        }
        if (!queue.isEmpty()) {
            from = queue.remove();
            adjacent = edges.getOrDefault(from, List.of()).iterator();
            return false;
        }
        if (nextJoin < joins.size()) {
            join(joins.get(nextJoin++));
            return false;
        }
        if (program.isEmpty()) return true;
        for (var goal : shell.remainingGoals().entrySet()) {
            budget.check();
            if (available(goal.getKey()).compareTo(goal.getValue()) < 0) return true;
        }
        counts = shell.restorePrefixAndCheck(model, counts);
        if (counts != null) {
            witness = shell.lift(model, new PlanStep.Sequence(program));
            budget.note("count_fork_join", "blocks=" + program.size() + "; paths=" + paths.size());
        }
        return true;
    }

    private void visit(K key, Path<K> path) {
        if (paths.putIfAbsent(key, path) == null) queue.add(key);
    }

    private void index(int id) {
        var recipe = model.recipes.get(id);
        if (shell.fixed(id) != null || !recipe.configurationInputs().isEmpty() ||
                !recipe.reusableInputs().isEmpty()) return;
        K missing = null;
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            if (recipe.outputs().containsKey(input.getKey())) return;
            if (model.stock.getOrDefault(input.getKey(), 0L) >= input.getValue()) continue;
            if (missing != null) {
                if (recipe.outputs().size() > 1) joins.add(id);
                return;
            }
            missing = input.getKey();
        }
        if (missing == null && recipe.outputs().size() == 2) {
            for (K key : recipe.outputs().keySet()) if (model.stock.getOrDefault(key, 0L) > 0) return;
            for (K key : recipe.outputs().keySet()) visit(key, new Path<>(id, key, -1, null));
        } else if (missing != null && recipe.outputs().size() == 1)
            edges.computeIfAbsent(missing, ignored -> new ArrayList<>()).add(id);
    }

    // Per-action and per-key storage includes the first 128 bytes. Wider
    // retained numbers draw on the request account, never a local work cap.
    private void account(BigInteger value) {
        long extra = (value.bitLength() + 7L) / 8 - 128;
        if (extra <= 0) return;
        if (!budget.tryReserve(extra)) throw new Stop();
        memory += extra;
    }

    private BigInteger available(K key) {
        BigInteger value = held.get(key);
        if (value != null) return value;
        value = PlanningInventory.exactAmount(model.stock, key);
        return value;
    }

    private void join(int id) {
        var recipe = model.recipes.get(id);
        K a = null, b = null;
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            K key = input.getKey();
            if (recipe.outputs().containsKey(key)) return;
            if (model.stock.getOrDefault(key, 0L) >= input.getValue()) continue;
            if (!paths.containsKey(key)) return;
            if (a == null) a = key;
            else if (b == null) b = key;
            else return;
        }
        if (b == null) return;
        Path<K> left = paths.get(a), right = paths.get(b);
        if (left.fork() != right.fork() || left.arm().equals(right.arm()) || counts[left.fork()] != null) return;
        var split = model.recipes.get(left.fork());
        BigInteger copies = BigInteger.ZERO;
        boolean recycled = false;
        for (var output : recipe.outputs().entrySet()) {
            budget.check();
            K key = output.getKey();
            recycled |= split.inputs().containsKey(key);
            BigInteger deficit = shell.remainingGoals().getOrDefault(key, BigInteger.ZERO).subtract(available(key));
            if (deficit.signum() > 0)
                copies = copies.max(CheckedAmounts.ceilDiv(deficit, BigInteger.valueOf(output.getValue())));
        }
        if (!recycled || copies.signum() == 0) return;
        // One join consumes both paths. Back-substitution rounds each
        // production lot up, and the same fork runs fund both first edges.
        Deque<Action> word = new ArrayDeque<>();
        word.add(new Action(id, BigInteger.ONE));
        var x = trace(a, recipe.inputs().get(a), word);
        var y = trace(b, recipe.inputs().get(b), word);
        if (x == null || y == null) return;
        word.addFirst(new Action(left.fork(), x.max(y)));
        fund(word, copies);
    }

    private BigInteger trace(K key, long units, Deque<Action> word) {
        BigInteger need = BigInteger.valueOf(units);
        while (true) {
            charge(need.bitLength());
            var path = paths.get(key);
            var recipe = model.recipes.get(path.via() < 0 ? path.fork() : path.via());
            BigInteger runs = CheckedAmounts.ceilDiv(need, BigInteger.valueOf(recipe.outputs().get(key)));
            if (path.via() < 0) return runs;
            word.addFirst(new Action(path.via(), runs));
            key = path.predecessor();
            need = runs.multiply(BigInteger.valueOf(recipe.inputs().get(key)));
            account(need);
        }
    }

    /** A prefix's balance is affine in the copy index. Testing its minimum
     * at copy zero or the final copy covers every intervening firing. */
    private void fund(Deque<Action> word, BigInteger copies) {
        Map<K, BigInteger> delta = new HashMap<>(), required = new HashMap<>();
        for (Action action : word) {
            var recipe = model.recipes.get(action.id());
            for (var input : recipe.inputs().entrySet()) {
                charge(action.runs().bitLength());
                BigInteger debit = BigInteger.valueOf(input.getValue()).multiply(action.runs());
                BigInteger balance = delta.merge(input.getKey(), debit.negate(), BigInteger::add);
                if (balance.signum() < 0) required.merge(input.getKey(), balance.negate(), BigInteger::max);
            }
            for (var output : recipe.outputs().entrySet()) {
                charge(action.runs().bitLength());
                delta.merge(output.getKey(), BigInteger.valueOf(output.getValue()).multiply(action.runs()), BigInteger::add);
            }
        }
        for (var entry : required.entrySet()) {
            K key = entry.getKey();
            charge(copies.bitLength() + delta.get(key).bitLength());
            BigInteger lost = delta.get(key).min(BigInteger.ZERO).multiply(copies.subtract(BigInteger.ONE));
            if (available(key).add(lost).compareTo(entry.getValue()) < 0) return;
        }
        for (var entry : delta.entrySet()) {
            charge(copies.bitLength() + entry.getValue().bitLength());
            var next = available(entry.getKey()).add(entry.getValue().multiply(copies));
            account(next);
            held.put(entry.getKey(), next);
        }
        var body = new ArrayList<PlanStep>();
        for (Action action : word) {
            charge(action.runs().bitLength() + copies.bitLength());
            counts[action.id()] = action.runs().multiply(copies);
            account(counts[action.id()]);
            body.add(PlanStep.batch(model.recipes.get(action.id()).id(), action.runs()));
        }
        PlanStep block = new PlanStep.Sequence(body);
        program.add(copies.equals(BigInteger.ONE) ? block : PlanStep.repeat(block, copies));
    }

    @Override
    public BigInteger[] counts() { return counts; }

    @Override
    public PlanStep witness() { return witness; }

    @Override
    public void close() {
        budget.release(memory);
        memory = 0;
    }
}
