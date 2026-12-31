// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Relax an upper bound on startup loans to an ordinary coverability
 * query. Keep the actual quantity caps separate from the marking.
 * A search can refute this relaxation, never certify an execution in it.
 */
final class SeedFunding<K> {
    private final GraphPlan<K> original;
    private final Map<K, Long> stock, mandatory;
    private final boolean force, externalTarget;
    private final PlanningBudget budget;
    private final Map<K, BigInteger> raw = new LinkedHashMap<>(), limits = new LinkedHashMap<>();
    private final Set<K> ordinary = new HashSet<>();
    private final Map<K, BigInteger> held = new LinkedHashMap<>();
    private final Set<K> withoutReturn = new HashSet<>();
    private boolean targetInput, physicalTargetInput, readers, direct, prelude;
    private final Set<K> readable = new HashSet<>();
    private int row;

    SeedFunding(GraphPlan<K> original, Map<K, Long> stock, Map<K, Long> mandatory,
            boolean force, boolean externalTarget, PlanningBudget budget) {
        this.original = original;
        this.stock = stock;
        this.mandatory = mandatory;
        this.force = force;
        this.externalTarget = externalTarget;
        this.budget = budget;
    }

    // An off-route action cannot increase an ancestor's balance: it
    // would itself be a producer. But spending that key can change the
    // role of a loan. Project only the relevant debits. Use a frozen
    // consumer index if one exists, otherwise make one resumable scan.
    private Set<K> undecided;
    private int[] consumers;
    private K inspecting;

    boolean projected(GraphCompiler<K> compiler, int seen, Set<String> excluded, Set<K> discovered, Set<K> external) {
        var catalog = compiler.catalog();
        if (undecided == null) {
            undecided = new LinkedHashSet<>();
            for (K key : discovered) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (external.contains(key)) continue;
                // A forced word must produce the target. If every such
                // producer consumes it, or every use returns it, its
                // starting balance is necessarily a cyclic loan.
                boolean bridge = direct && withoutReturn.contains(key);
                if (force && !bridge && key.equals(original.target())) continue;
                var cash = spendable(key);
                if (withoutReturn.contains(key) && !original.feasible()) {
                    var deposit = original.missingExact().getOrDefault(key, BigInteger.ZERO)
                            .min(BigInteger.valueOf(original.seeds().getOrDefault(key, 0L)));
                    if (deposit.signum() > 0) held.put(key, deposit);
                }
                if (cash.signum() == 0) continue;
                if (ordinary.contains(key) || key.equals(original.target())) raw.put(key, cash);
                else if (seen < catalog.size()) undecided.add(key);
            }
            ordinary.clear();
            withoutReturn.clear();
        }
        if (undecided.isEmpty()) return true;
        if (row == 0 && consumers == null) {
            inspecting = undecided.iterator().next();
            consumers = compiler.knownConsumers(inspecting);
        }
        budget.operation(PlanningBudget.Operation.SCAN, 0);
        if (consumers != null) {
            if (row < consumers.length) {
                var recipe = catalog.get(consumers[row++]);
                if (excluded.contains(recipe.id()) || !spends(recipe, inspecting)) return false;
                raw.put(inspecting, spendable(inspecting));
            }
            undecided.remove(inspecting);
            row = 0;
            consumers = null;
        } else {
            var recipe = catalog.get(row++);
            if (!excluded.contains(recipe.id())) for (K key : recipe.inputs().keySet()) {
                budget.operation(PlanningBudget.Operation.SCAN, 0);
                if (undecided.contains(key) && spends(recipe, key)) {
                    raw.put(key, spendable(key));
                    undecided.remove(key);
                }
            }
            if (row == catalog.size()) return true;
        }
        return undecided.isEmpty();
    }

    private boolean spends(GraphRecipe<K> recipe, K key) {
        return recipe.inputs().get(key) > recipe.outputs().getOrDefault(key, 0L);
    }

    void observe(GraphRecipe<K> recipe) {
        readers |= !recipe.reusableInputs().isEmpty();
        K root = original.target();
        prelude |= recipe.outputs().getOrDefault(root, 0L) <= recipe.inputs().getOrDefault(root, 0L);
        if (recipe.inputs().containsKey(root)) {
            targetInput = true;
            physicalTargetInput |= recipe.inputs().get(root) > recipe.reusableInputs().getOrDefault(root, 0L);
        } else if (recipe.executionOutputs().containsKey(root)) {
            direct = true;
        }
        for (K key : recipe.inputs().keySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            // A pure read can be paid from stock without creating a
            // circulating loan. A real return on another route must not
            // exclude that option. Reclassify the selected word on replay.
            if (spends(recipe, key) || recipe.reusableInputs().containsKey(key)) ordinary.add(key);
            if (recipe.reusableInputs().containsKey(key)) readable.add(key);
            if ((root.equals(key) || original.seeds().containsKey(key)) &&
                    !recipe.executionOutputs().containsKey(key)) withoutReturn.add(key);
        }
    }

    boolean hasReaders() { return readers; }

    boolean hasTargetInput() { return targetInput; }

    // Without a prelude a gain must be the very first action.
    // Support closure already checked its actual gross inputs.
    boolean pricesLaunch() { return physicalTargetInput && prelude; }

    boolean canSpend(K key) { return raw.containsKey(key); }

    boolean hasFunds(K key) { return canSpend(key) || held.containsKey(key); }

    // In a preview the bill can buy both a retained unit and a spent
    // unit of the same material. Keep those accounts distinct.
    private BigInteger spendable(K key) {
        var paid = original.missingExact().getOrDefault(key, BigInteger.ZERO);
        var retained = BigInteger.valueOf(original.seeds().getOrDefault(key, 0L));
        return PlanningInventory.exactAmount(stock, key).add(paid.subtract(retained).max(BigInteger.ZERO));
    }

    // A type challenge may increase any retained quantity. A quantity
    // challenge may not increase any coordinate. In a preview a loan
    // may exceed the initial stock, but the extra units must come back.
    BigInteger opening(K key, BigInteger limit) {
        var available = raw.getOrDefault(key, BigInteger.ZERO);
        return original.feasible() ? available.max(limit.min(PlanningInventory.exactAmount(stock, key))) :
                available.add(limit.max(held.getOrDefault(key, BigInteger.ZERO)));
    }

    void allow(Map<K, BigInteger> supply, K key, BigInteger cap) {
        limits.put(key, cap);
        supply.put(key, opening(key, cap));
    }

    Map<K, BigInteger> start() {
        limits.clear();
        var opening = new LinkedHashMap<>(raw);
        held.forEach((key, credit) -> {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            opening.merge(key, credit, BigInteger::add);
        });
        return opening;
    }

    // A trial may trade larger quantities for fewer types. Its proof
    // marking must cover every legal loan. For a proposed ordering of
    // the incumbent counts try the lower endpoint instead. A paid loan
    // outside this support is deliberately absent from that proposal.
    Map<K, BigInteger> minimumOpening() {
        var opening = new LinkedHashMap<>(raw);
        for (var entry : limits.entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            K key = entry.getKey();
            var floor = BigInteger.valueOf(mandatory.getOrDefault(key, 1L)).min(entry.getValue());
            if (original.feasible()) floor = floor.min(PlanningInventory.exactAmount(stock, key));
            opening.merge(key, floor, BigInteger::max);
        }
        return opening;
    }

    Map<K, BigInteger> typeTrial() {
        var base = start();
        for (K key : mandatory.keySet()) allow(base, key, ExactAmounts.LONG_MAX);
        return base;
    }

    // Existing collateral can serve a pure read. If it is consumed
    // and comes back, a word with no cyclic loan must contain a
    // producer independent of this key. A closed optimistic reachability
    // check rules out only the extra collateral, never the ordinary loan.
    void restrictCollateral(Map<K, BigInteger> supply, SeedSupport<K> support) {
        // A forced word must gain the target. If the optimistic closure
        // without target readers cannot produce it, trace any such gain
        // through its input producers: some active path must read the
        // target itself. SeedLoops then charges the whole required prefix
        // as a loan. Leave the rest of the original stock aside for
        // delivery, which goals() still accounts for via forcedGain().
        if (force && physicalTargetInput && !externalTarget && original.feasible()) {
            K key = original.target();
            var limit = limits.getOrDefault(key, BigInteger.ZERO);
            if (supply.getOrDefault(key, BigInteger.ZERO).compareTo(limit) > 0 &&
                    !support.independent(key, supply)) supply.put(key, limit);
        }
        for (var entry : held.entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            K key = entry.getKey();
            var limit = limits.getOrDefault(key, BigInteger.ZERO);
            if (entry.getValue().compareTo(limit) <= 0 || readable.contains(key)) continue;
            if (!support.independent(key, supply))
                supply.put(key, raw.getOrDefault(key, BigInteger.ZERO).add(limit));
        }
    }

    // This relaxation is for lower bounds only. Keep the unprojected
    // marking for the search, including any actually usable deposits.
    boolean needsLoan(Map<K, BigInteger> opening, SeedSupport<K> support) {
        var limit = limits.getOrDefault(original.target(), BigInteger.ZERO);
        return launchMinimum(opening, support).compareTo(limit) > 0;
    }

    BigInteger launchMinimum(Map<K, BigInteger> opening, SeedSupport<K> support) {
        K target = original.target();
        var available = opening.getOrDefault(target, BigInteger.ZERO);
        if (!force && available.compareTo(BigInteger.valueOf(original.amount())) >= 0) return BigInteger.ZERO;
        var cash = raw.getOrDefault(target, BigInteger.ZERO);
        if (held.isEmpty()) return support.floor(opening).subtract(cash).max(BigInteger.ZERO);
        long bytes = 256L + 128L * opening.size();
        if (!budget.tryReserveSpare(bytes)) return BigInteger.ZERO;
        try {
            // Consider any accepted word. Ignore pure reads and order the
            // material/firing SCCs topologically, retaining chronology
            // inside each SCC. No internal prefix loses a prior credit or
            // gains a later debit. Predecessor pools cover all their
            // consumers by final non-negativity.
            //
            // Using more than cash + cap requires repayment (no net
            // debit) and no physical return loop through that key.
            // Otherwise SeedLoops would require the whole prefix as a
            // loan. All its producers thus precede all its consumers in
            // this order, so even the excess deposit can be removed.
            var projected = new LinkedHashMap<>(opening);
            for (K key : held.keySet()) {
                budget.check();
                var cap = limits.getOrDefault(key, BigInteger.ZERO);
                projected.computeIfPresent(key, (k, v) -> v.min(raw.getOrDefault(k, BigInteger.ZERO).add(cap)));
            }
            return support.floor(projected).subtract(cash).max(BigInteger.ZERO);
        } finally {
            budget.release(bytes);
        }
    }

    boolean allowed(Map<K, Long> seeds) {
        for (var entry : seeds.entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            if (BigInteger.valueOf(entry.getValue()).compareTo(limits.getOrDefault(entry.getKey(), BigInteger.ZERO)) > 0)
                return false;
        }
        return true;
    }

    // The prepaid, retained part of an old invoice can finance a
    // noncyclic prefix as well. It is never additional spendable stock
    // and cannot be counted a second time on top of a new loan.
    boolean repaid(K key, BigInteger need, BigInteger delta) {
        BigInteger deposit = held.get(key);
        if (deposit == null || delta.signum() < 0) return false;
        var cash = spendable(key);
        if (original.target().equals(key) && cash.add(delta).compareTo(BigInteger.valueOf(original.amount())) < 0)
            return false;
        return need.compareTo(cash.add(deposit)) <= 0;
    }

    boolean covers(K key, BigInteger need, long retained) {
        var available = original.feasible() ? PlanningInventory.exactAmount(stock, key) :
                spendable(key).add(BigInteger.valueOf(retained));
        return need.compareTo(available) <= 0;
    }

    // Search priority only. In a preview distinguish purchases and
    // tools that can instead be read without a circulating loan.
    boolean restrictedReturn(Object key, BigInteger supplied) {
        return (original.feasible() || readable.contains(key) || original.missingExact().containsKey(key)) &&
                supplied.compareTo(limits.getOrDefault(key, BigInteger.ZERO)) > 0;
    }

    Set<K> selected() { return limits.keySet(); }

    // A net-consuming word may still need bridge financing. Declare
    // every such paid unit explicitly; recheck its return after delivery.
    BigInteger unfundedPrefix(K key, BigInteger need) {
        return original.feasible() ? BigInteger.ZERO : need.subtract(spendable(key)).max(BigInteger.ZERO);
    }

    private BigInteger forcedGain() {
        K key = original.target();
        var delivery = BigInteger.valueOf(original.amount());
        // External supply can cover the entire reserve, never the
        // obligation to manufacture. With target inputs we use a
        // separate gross output place and verify net gain on replay.
        if (externalTarget) return delivery;
        var gain = delivery.subtract(spendable(key));
        if (original.feasible()) gain = gain.add(BigInteger.valueOf(mandatory.getOrDefault(key, 0L)));
        return gain.max(physicalTargetInput ? BigInteger.ONE : delivery);
    }

    boolean needsOutput() {
        return force && targetInput && (externalTarget ||
                forcedGain().compareTo(BigInteger.valueOf(original.amount())) < 0);
    }

    Map<K, BigInteger> goals(Map<K, BigInteger> supplied) {
        Map<K, BigInteger> goals = new LinkedHashMap<>();
        supplied.forEach((key, value) -> {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            var repay = value.subtract(raw.getOrDefault(key, BigInteger.ZERO));
            if (mandatory.containsKey(key)) repay = repay.max(BigInteger.valueOf(mandatory.get(key)));
            if (repay.signum() > 0) goals.put(key, repay);
        });
        K key = original.target();
        BigInteger delivery = BigInteger.valueOf(original.amount());
        if (force) {
            // Keep only the prefix loan in the marking. The rest of
            // available target stock can pay for delivery. With gross
            // target inputs net gain need only be positive. Recheck the
            // physical production obligation on the recovered word.
            BigInteger gain = forcedGain();
            goals.put(key, supplied.getOrDefault(key, BigInteger.ZERO).add(gain));
        } else goals.merge(key, delivery, BigInteger::add);
        return goals;
    }

    boolean displacesIncumbent(Set<K> purchased) {
        for (var entry : original.seeds().entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            K loan = entry.getKey();
            if ((hasFunds(loan) || purchased.contains(loan)) &&
                    BigInteger.valueOf(entry.getValue()).compareTo(limits.getOrDefault(loan, BigInteger.ZERO)) > 0) {
                return true;
            }
        }
        return false;
    }
}
