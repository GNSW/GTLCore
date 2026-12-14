// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Positive-only forward recovery over factorized captured inputs. Each selected
 * combination spends real current inventory before adding its exact returns;
 * reachable keys are never treated as an inventory supply. Failure is heuristic.
 */
final class CapturedReachableWitness<K> implements AutoCloseable {

    record Variant<K>(int entry, BigInteger ordinal, GraphRecipe<K> recipe) {}

    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<K, List<Integer>> producers;
    private final K target;
    private final long amount, started = System.nanoTime();
    private final Map<K, Long> stock, seeds;
    private final Set<K> external;
    private final boolean preserve, force;
    private final PlanningBudget budget;
    private final long workStarted, allowance;
    private final BigInteger targetGoal;
    private final ArrayDeque<K> keys = new ArrayDeque<>();
    private final Map<K, List<Integer>> consumers = new LinkedHashMap<>();
    private final BitSet blocked = new BitSet();
    private final Set<Integer> relevant = new HashSet<>(), declined = new HashSet<>();
    private final List<Integer> order = new ArrayList<>();
    private final Map<Integer, CapturedRecipeDomain<K>> domains = new LinkedHashMap<>();
    private final Map<K, BigInteger> inventory = new LinkedHashMap<>(), needed = new LinkedHashMap<>();
    private final List<Map<Integer, Long>> choices = new ArrayList<>();
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final Map<String, Variant<K>> variants = new LinkedHashMap<>();
    private final List<PlanStep> steps = new ArrayList<>();
    private final Map<K, Guard> guards = new LinkedHashMap<>();
    private int prefix = -1, changed, tracked;
    private long span = 1;
    private boolean disabled, capacityChecked;
    private List<Integer> providers = List.of();
    private int provider, discovering = -1, position = -1, discoverSlot, discoverCandidate;
    private int cursor, slot, candidate;
    private boolean indexed, done, repairable;
    private long memory;
    private CapturedInputAllocation<K> repair;
    private AllocationSearch.Candidate<K> assembly;
    private PlanVerification<K> verification;
    private ForceCraftProof<K> production;
    private PlanningBudget.CandidateObservation observation;
    private GraphPlan<K> result;

    CapturedReachableWitness(List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                            K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> seeds,
                            boolean preserve, boolean force, PlanningBudget budget) {
        this.entries = entries; this.producers = producers; this.target = target; this.amount = amount;
        this.stock = stock; this.external = external; this.seeds = seeds; this.preserve = preserve;
        this.force = force; this.budget = budget;
        workStarted = budget.nodes();
        allowance = budget.remainingWork() / 8;
        BigInteger reserve = BigInteger.valueOf(seeds.getOrDefault(target, 0L));
        targetGoal = BigInteger.valueOf(amount).add(force ? reserve.max(PlanningInventory.exactAmount(stock, target)) : reserve);
        if (allowance < 1024 || !reserve(1024)) { done = true; return; }
        try {
            discover(target);
            for (K key : seeds.keySet()) { budget.compilationCheck(); discover(key); }
            budget.note("candidate_reachable", "start; allowance=" + allowance + "; exact_returns=true; negative_proofs=false");
        } catch (RuntimeException | Error failure) { close(); throw failure; }
    }

    boolean step() {
        if (done) return true;
        var observed = observation;
        long observedWork = observed == null ? 0 : budget.threadWork();
        long observedNanos = observed == null ? 0 : System.nanoTime();
        try (var costs = budget.trace(PlanningCostTrace.Origin.ALLOCATION,
                !indexed ? PlanningCostTrace.Stage.PREPARE : assembly == null ? PlanningCostTrace.Stage.SEARCH : PlanningCostTrace.Stage.VERIFY)) {
            budget.checkpoint();
            // The exploratory share ends at proposal. Physical replay and
            // force-craft verification still debit the full request budget.
            if (assembly == null && verification == null && budget.nodes() - workStarted >= allowance)
                return stop("local_work_limit");
            if (!indexed) index();
            else if (verification != null) verify();
            else if (assembly != null) {
                if (assembly.step()) {
                    if (assembly.plan == null) return stop("assembly_declined");
                    verification = new PlanVerification<>(assembly.plan, budget, assembly);
                }
            } else if (goalsReached()) {
                observation = budget.observeCandidate(PlanningBudget.CandidateOrigin.ALLOCATION);
                long work = budget.threadWork(), nanos = System.nanoTime();
                try {
                    assembly = new AllocationSearch.Candidate<>(new PlanStep.Sequence(steps), recipes, target, amount, stock,
                            seeds, external, preserve, force, false, budget, started);
                } finally { if (observation != null) observation.step(work, nanos); }
            } else choose();
            return done;
        } catch (PlanningBudget.Exhausted failure) {
            if (failure.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw failure;
            return stop("workspace_declined");
        } catch (ArithmeticException overflow) {
            return stop("unrepresentable_candidate");
        } finally {
            if (observed != null) observed.step(observedWork, observedNanos);
        }
    }

    private void discover(K key) {
        if (!consumers.containsKey(key)) {
            if (!reserve(160)) return;
            consumers.put(key, new ArrayList<>()); keys.addLast(key);
        }
    }

    private void index() {
        budget.compilationCheck();
        if (discovering >= 0) {
            var recipe = entries.get(discovering).recipe();
            if (discoverSlot == recipe.inputs().size()) { discovering = -1; return; }
            var input = recipe.inputs().get(discoverSlot);
            if (discoverCandidate == input.candidates().size()) { discoverSlot++; discoverCandidate = 0; return; }
            var value = input.candidates().get(discoverCandidate++);
            if (value.configuration() || value.reusable()) declined.add(discovering);
            discover(value.stack().what());
            if (budget.nextEnabled() && !done) {
                var readers = consumers.get(value.stack().what());
                if (readers.isEmpty() || readers.get(readers.size() - 1) != position) {
                    if (!reserve(48)) return;
                    readers.add(position);
                }
            }
        } else if (provider < providers.size()) {
            int entry = providers.get(provider++);
            if (relevant.add(entry)) {
                var recipe = entries.get(entry).recipe();
                if (!reserve(256L + 256L * recipe.inputs().size())) return;
                order.add(entry);
            }
        } else if (!keys.isEmpty()) {
            providers = producers.getOrDefault(keys.removeFirst(), List.of()); provider = 0;
        } else if (position + 1 < order.size()) {
            discovering = order.get(++position); discoverSlot = discoverCandidate = 0;
        } else {
            indexed = true;
            if (order.isEmpty()) stop("no_relevant_producers");
        }
    }

    private BigInteger have(K key) {
        var value = inventory.get(key);
        return value == null ? PlanningInventory.exactAmount(stock, key) : value;
    }

    private boolean supplied(K key) { return external.contains(key) && (!force || !key.equals(target)); }

    private boolean goalsReached() {
        budget.check();
        // Inventory only changes at firing boundaries. Record the goal tests
        // once per firing, including a final reserve that is already funded.
        boolean boundary = prefix >= 0 && cursor == 0 && slot == 0 && candidate == 0;
        if (!supplied(target) && !funded(target, targetGoal, boundary)) return false;
        for (var seed : seeds.entrySet()) {
            budget.check();
            if (!seed.getKey().equals(target) && !supplied(seed.getKey()) &&
                    !funded(seed.getKey(), BigInteger.valueOf(seed.getValue()), boundary)) return false;
        }
        return !force || !steps.isEmpty();
    }

    private void choose() {
        budget.check();
        if (cursor == order.size()) { stop("no_executable_combination"); return; }
        int entry = order.get(cursor);
        var recipe = entries.get(entry).recipe();
        if (declined.contains(entry)) { next(); return; }
        if (slot == recipe.inputs().size()) { fire(entry, domain(entry).ordinal(choices)); return; }
        var input = recipe.inputs().get(slot);
        if (candidate == input.candidates().size()) {
            if (!repairable) { next(); return; }
            if (repair == null) repair = domain(entry).rematch(this::balance);
            if (!repair.step()) return;
            var ordinal = repair.result();
            repair.close(); repair = null;
            if (ordinal == null) next();
            else fire(entry, ordinal);
            return;
        }
        int at = candidate++;
        var value = input.candidates().get(at).stack();
        BigInteger quantity = BigInteger.valueOf(value.amount()).multiply(BigInteger.valueOf(input.multiplier()));
        if (quantity.signum() <= 0) { declined.add(entry); next(); return; }
        BigInteger total = needed.getOrDefault(value.what(), BigInteger.ZERO).add(quantity);
        if (!supplied(value.what()) && !funded(value.what(), total, true)) {
            boolean split = input.multiplier() > 1 && recipe.mixed(input) && input.candidates().size() > 1;
            if (budget.nextEnabled() && !repairable && (split || needed.containsKey(value.what())) &&
                    funded(value.what(), split ? BigInteger.valueOf(value.amount()) : quantity, true))
                repairable = true;
            return;
        }
        needed.put(value.what(), total);
        choices.add(Map.of(at, input.multiplier()));
        slot++; candidate = 0; repairable = false;
    }

    private BigInteger balance(K key, BigInteger maximum) {
        if (supplied(key)) return null;
        var value = have(key);
        // Above saturation the exact balance cannot change the match.
        // Below it guard both directions before repeating a firing word.
        if (prefix >= 0 && !funded(key, maximum, true)) {
            funded(key, value, true);
            funded(key, value.add(BigInteger.ONE), true);
        }
        return value;
    }

    private void next() {
        if (budget.nextEnabled() && prefix < 0) blocked.set(cursor);
        cursor = blocked.nextClearBit(cursor + 1);
        slot = candidate = 0; repairable = false; needed.clear(); choices.clear();
    }

    private CapturedRecipeDomain<K> domain(int entry) {
        var domain = domains.get(entry);
        if (domain == null) { domain = entries.get(entry).recipe().domain(budget); domains.put(entry, domain); }
        return domain;
    }

    private void fire(int entry, BigInteger ordinal) {
        var source = entries.get(entry);
        String id = source.id() + "#" + ordinal;
        var recipe = recipes.get(id);
        boolean repeated = recipe != null;
        if (recipe == null) {
            var resolved = domain(entry).resolve(ordinal);
            if (!reserve(512L + 192L * (resolved.slots().size() + resolved.outputs().size()))) return;
            recipe = new GraphRecipe<>(id, source.binding(), resolved.slots(), resolved.outputs());
            recipes.put(id, recipe); variants.put(id, new Variant<>(entry, ordinal, recipe));
        }
        BigInteger deltaTarget = BigInteger.valueOf(recipe.outputs().getOrDefault(target, 0L))
                .subtract(BigInteger.valueOf(recipe.inputs().getOrDefault(target, 0L)));
        // Target batches depend on the exact deficit. Never extrapolate one
        // across a changing deficit, even if the material guards are stable.
        boolean targetBatch = deltaTarget.signum() > 0 && targetGoal.compareTo(have(target)) > 0;
        BigInteger runs = deltaTarget.signum() > 0 ? targetGoal.subtract(have(target)).max(BigInteger.ONE)
                .add(deltaTarget).subtract(BigInteger.ONE).divide(deltaTarget) : BigInteger.ONE;
        runs = runs.min(BigInteger.valueOf(Long.MAX_VALUE));
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            if (supplied(input.getKey())) continue;
            BigInteger required = BigInteger.valueOf(input.getValue());
            if (!funded(input.getKey(), required, true)) { next(); return; }
            BigInteger loss = required.subtract(BigInteger.valueOf(recipe.outputs().getOrDefault(input.getKey(), 0L)));
            if (loss.signum() > 0 && runs.compareTo(BigInteger.ONE) > 0)
                runs = runs.min(have(input.getKey()).subtract(required).divide(loss).add(BigInteger.ONE));
        }
        for (var input : recipe.inputs().entrySet()) {
            budget.check();
            if (!supplied(input.getKey())) put(input.getKey(), have(input.getKey()).subtract(BigInteger.valueOf(input.getValue()).multiply(runs)));
        }
        for (var output : recipe.outputs().entrySet()) {
            budget.check();
            if (!supplied(output.getKey())) put(output.getKey(), have(output.getKey()).add(BigInteger.valueOf(output.getValue()).multiply(runs)));
        }
        if (!reserve(64)) return;
        steps.add(PlanStep.batch(id, runs));
        slot = candidate = 0; repairable = false; needed.clear(); choices.clear();
        if (budget.nextEnabled() && repeated && !capacityChecked && !done && !supplied(target) &&
                have(target).compareTo(targetGoal) < 0) {
            capacityChecked = true;
            if (belowGoal()) { stop("target_ceiling"); return; }
        }
        // Distinct bindings on a long state chain need no tracking. Start
        // observing only after binding reuse outside a variable target batch.
        if (budget.nextEnabled() && !done && !disabled &&
                (prefix >= 0 || repeated && !targetBatch)) progress(targetBatch);
        // A periodic trace must observe the rejected candidates too.
        if (prefix >= 0) blocked.clear();
        cursor = blocked.nextClearBit(0);
    }

    /**
     * Check this forward trajectory only, after its first repeated binding.
     * Bound each target slot by stock plus all of its direct suppliers.
     * Suppliers can spend the same raw inventory independently and every
     * deeper produced input is unbounded. This optimistic relaxation can
     * discard a stalled attempt, never prove the original order impossible.
     */
    private boolean belowGoal() {
        long scratch = 256L + 256L * consumers.size() + 96L * order.size();
        if (!budget.tryReserve(scratch)) return false;
        try {
            var targets = new HashSet<Integer>();
            for (int source : producers.getOrDefault(target, List.of())) {
                budget.check();
                if (!declined.contains(source)) targets.add(source);
            }
            var supply = new LinkedHashMap<K, BigInteger>();
            var suppliers = new HashSet<Integer>();
            for (int idx : targets) {
                budget.check();
                for (var slot : entries.get(idx).recipe().inputs()) for (var c : slot.candidates()) {
                    budget.check();
                    // A container may itself deliver the requested product.
                    if (target.equals(c.remaining())) return false;
                    K key = c.stack().what();
                    if (supply.putIfAbsent(key, have(key)) == null)
                        for (int source : producers.getOrDefault(key, List.of())) {
                            budget.check();
                            if (!declined.contains(source)) suppliers.add(source);
                        }
                }
            }
            // A null ceiling means unlimited. Self-returns cannot bootstrap a
            // missing tool. Any other incoming return is allowed without limit.
            for (int idx : suppliers) {
                budget.check();
                var recipe = entries.get(idx).recipe();
                var runs = ceiling(recipe, null);
                for (var output : recipe.outputs()) {
                    budget.check();
                    var n = supply.get(output.what());
                    if (n == null || output.amount() <= 0) continue;
                    supply.put(output.what(), runs == null ? null : n.add(runs.multiply(BigInteger.valueOf(output.amount()))));
                }
                for (var slot : recipe.inputs()) for (var c : slot.candidates()) {
                    budget.check();
                    if (c.remaining() != null && !c.remaining().equals(c.stack().what()) && supply.containsKey(c.remaining()))
                        supply.put(c.remaining(), null);
                }
            }
            var total = have(target);
            for (int idx : targets) {
                budget.check();
                var recipe = entries.get(idx).recipe();
                var runs = ceiling(recipe, supply);
                if (runs == null) return false;
                for (var output : recipe.outputs()) {
                    budget.check();
                    if (target.equals(output.what()) && output.amount() > 0)
                        total = total.add(runs.multiply(BigInteger.valueOf(output.amount())));
                }
                if (total.compareTo(targetGoal) >= 0) return false;
            }
            return true;
        } finally { budget.release(scratch); }
    }

    private BigInteger ceiling(CapturedRecipe<K> recipe, Map<K, BigInteger> supply) {
        BigInteger limit = null;
        slots: for (var slot : recipe.inputs()) {
            BigInteger units = BigInteger.ZERO;
            if (slot.multiplier() <= 0) return null;
            for (var c : slot.candidates()) {
                budget.check();
                K key = c.stack().what();
                if (supplied(key) || c.stack().amount() <= 0) continue slots;
                var n = supply == null ? (producers.containsKey(key) ? null : have(key)) : supply.get(key);
                if (n == null || n.signum() > 0 && key.equals(c.remaining())) continue slots;
                units = units.add(n.divide(BigInteger.valueOf(c.stack().amount())));
            }
            var count = units.divide(BigInteger.valueOf(slot.multiplier()));
            limit = limit == null ? count : limit.min(count);
            if (limit.signum() == 0) break;
        }
        return limit;
    }

    private void put(K key, BigInteger value) {
        if (!inventory.containsKey(key) && !reserve(160)) return;
        // Reconsider every failed consumer of a changed input, even on
        // withdrawal: less stock can change which substitute is tried.
        if (!blocked.isEmpty()) {
            for (int index : consumers.getOrDefault(key, List.of())) {
                budget.check();
                blocked.clear(index);
            }
        }
        if (prefix >= 0) {
            var guard = guard(key, have(key));
            if (guard != null) changed += guard.update(value);
        }
        inventory.put(key, value);
    }

    // Smallest upward and downward changes that would flip any observed
    // comparison on this key. Both thresholds are strictly positive.
    private static final class Guard {
        final BigInteger initial;
        BigInteger up, down;
        boolean flipped;

        Guard(BigInteger initial) { this.initial = initial; }

        int update(BigInteger value) {
            var delta = value.subtract(initial);
            boolean now = delta.signum() > 0 ? up != null && delta.compareTo(up) >= 0
                    : down != null && delta.negate().compareTo(down) >= 0;
            if (now == flipped) return 0;
            flipped = now;
            return now ? 1 : -1;
        }
    }

    private Guard guard(K key, BigInteger value) {
        var existing = guards.get(key);
        if (existing != null) return existing;
        if (guards.size() == tracked) {
            if (!budget.tryReserve(320)) {
                // Keep the original greedy attempt if optional tracking cannot fit.
                disabled = true;
                prefix = -1;
                return null;
            }
            tracked++;
            memory += 320;
        }
        var guard = new Guard(value);
        guards.put(key, guard);
        return guard;
    }

    private boolean funded(K key, BigInteger threshold, boolean observe) {
        var value = have(key);
        boolean ok = value.compareTo(threshold) >= 0;
        if (!observe || prefix < 0) return ok;
        var guard = guard(key, value);
        if (guard == null) return ok;
        budget.operation(PlanningBudget.Operation.INTEGER, Math.max(value.bitLength(), threshold.bitLength()));
        if (ok) {
            var down = value.subtract(threshold).add(BigInteger.ONE);
            guard.down = guard.down == null ? down : guard.down.min(down);
        } else {
            var up = threshold.subtract(value);
            guard.up = guard.up == null ? up : guard.up.min(up);
        }
        changed += guard.update(value);
        return ok;
    }

    private void resetPrefix(int start) {
        guards.clear();
        prefix = start;
        changed = 0;
    }

    /**
     * At a firing boundary choices restart at the first entry. Repeating a
     * word with net change D shifts each comparison in copy j by j*D.
     * A failed test with gap g first succeeds at ceil(g/D) when D > 0.
     * A paid test with slack s first fails at ceil((s+1)/-D) when D < 0.
     * Before either event all choices repeat, including rejected candidates
     * and shared-slot debits. This describes only this greedy trajectory.
     */
    private void progress(boolean targetBatch) {
        if (targetBatch) {
            if (prefix >= 0) resetPrefix(-1);
            span = 1;
            return;
        }
        if (prefix < 0) {
            resetPrefix(steps.size());
            return;
        }
        if (changed != 0) {
            // Doubling checkpoints amortize the scan on long changing chains.
            if (steps.size() - prefix >= span) {
                span *= 2;
                resetPrefix(steps.size());
            }
            return;
        }
        BigInteger copies = null;
        for (var entry : guards.entrySet()) {
            budget.check();
            var guard = entry.getValue();
            var delta = have(entry.getKey()).subtract(guard.initial);
            var gap = delta.signum() > 0 ? guard.up : guard.down;
            if (delta.signum() == 0 || gap == null) continue;
            budget.operation(PlanningBudget.Operation.INTEGER, Math.max(delta.bitLength(), gap.bitLength()));
            BigInteger first = CheckedAmounts.ceilDiv(gap, delta.abs());
            copies = copies == null ? first : copies.min(first);
        }
        if (copies == null) {
            stop("stable_prefix");
            return;
        }
        if (copies.compareTo(BigInteger.ONE) > 0) {
            int length = steps.size() - prefix;
            if (!reserve(128L + 16L * length + copies.bitLength() / 8)) return;
            var tail = steps.subList(prefix, steps.size());
            PlanStep word = length == 1 ? tail.get(0) : new PlanStep.Sequence(List.copyOf(tail));
            tail.clear();
            steps.add(PlanStep.repeat(word, copies));
            for (var entry : guards.entrySet()) {
                K key = entry.getKey();
                BigInteger base = entry.getValue().initial, gain = have(key).subtract(base);
                if (gain.signum() == 0) continue;
                budget.operation(PlanningBudget.Operation.INTEGER, gain.bitLength() + copies.bitLength());
                inventory.put(key, base.add(gain.multiply(copies)));
            }
        }
        span = 1;
        resetPrefix(steps.size());
    }

    private void verify() {
        if (!verification.step()) return;
        if (force) {
            if (production == null) production = new ForceCraftProof<>(assembly.plan, verification, seeds, budget);
            if (!production.step()) return;
            if (!production.proved()) { stop("production_not_proved"); return; }
        }
        result = assembly.plan; done = true;
        finishObservation(PlanningBudget.CandidateOutcome.ACCEPTED);
        budget.note("candidate_reachable", "verified_execution; variants=" + variants.size() + "; batches=" + steps.size() +
                "; work=" + (budget.nodes() - workStarted));
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) { stop("workspace_declined"); return false; }
        memory += bytes; return true;
    }

    private boolean stop(String reason) {
        done = true;
        finishObservation(reason.equals("assembly_declined") || reason.equals("production_not_proved") ?
                PlanningBudget.CandidateOutcome.REJECTED : PlanningBudget.CandidateOutcome.INCONCLUSIVE);
        budget.note("candidate_reachable", reason + "; variants=" + variants.size() + "; work=" + (budget.nodes() - workStarted));
        return true;
    }

    GraphPlan<K> result() { return result; }
    List<Variant<K>> variants() { return List.copyOf(variants.values()); }

    /** Bounded scheduling estimate, never evidence of feasibility or reachability. */
    boolean promising(long remainingWork) {
        if (remainingWork <= 0) return false;
        budget.operation(PlanningBudget.Operation.SCAN, 0);
        if (assembly != null || verification != null) return true;
        if (!indexed) return false;
        BigInteger available = have(target);
        budget.operations(PlanningBudget.Operation.INTEGER, Math.max(available.bitLength(), targetGoal.bitLength()) + 64, 8);
        BigInteger progress = available.subtract(PlanningInventory.exactAmount(stock, target));
        if (progress.signum() <= 0) return false;
        long spent = budget.nodes() - workStarted;
        BigInteger left = targetGoal.subtract(available).max(BigInteger.ZERO);
        // Use the observed cost per net target gain and keep one spent prefix
        // for assembly/verification. Long requests with negligible progress do
        // not qualify merely because a few legal firings were found.
        BigInteger predicted = left.multiply(BigInteger.valueOf(spent)).add(progress.subtract(BigInteger.ONE)).divide(progress)
                .add(BigInteger.valueOf(spent));
        return predicted.compareTo(BigInteger.valueOf(remainingWork)) <= 0;
    }

    private void finishObservation(PlanningBudget.CandidateOutcome outcome) {
        if (observation != null) observation.finish(outcome);
        observation = null;
    }

    @Override public void close() {
        finishObservation(PlanningBudget.CandidateOutcome.ABANDONED);
        if (repair != null) repair.close(); repair = null;
        if (production != null) production.close(); production = null;
        if (verification != null) verification.close(); verification = null;
        if (assembly != null) assembly.close(); assembly = null;
        domains.values().forEach(CapturedRecipeDomain::close); domains.clear();
        guards.clear();
        budget.release(memory); memory = 0; done = true;
    }
}
