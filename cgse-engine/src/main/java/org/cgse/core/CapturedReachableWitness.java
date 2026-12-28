// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.Iterator;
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
    private final Map<Integer, Set<K>> alternativeReturns = new LinkedHashMap<>();
    private final BitSet blocked = new BitSet();
    private final Set<Integer> relevant = new HashSet<>(), declined = new HashSet<>();
    private final List<Integer> order = new ArrayList<>();
    private final Map<Integer, CapturedRecipeDomain<K>> domains = new LinkedHashMap<>();
    private final Map<K, BigInteger> inventory = new LinkedHashMap<>(), needed = new LinkedHashMap<>();
    private final Map<K, BigInteger> reversible = new LinkedHashMap<>();
    private final List<Map<Integer, Long>> choices = new ArrayList<>();
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final Map<String, Variant<K>> variants = new LinkedHashMap<>();
    private final Map<String, Integer> uses = new LinkedHashMap<>();
    private final List<PlanStep> steps = new ArrayList<>();
    private final Map<K, Guard> guards = new LinkedHashMap<>();
    private int prefix = -1, changed, tracked;
    private long span = 1;
    private boolean disabled, capacityChecked;
    private List<Integer> providers = List.of();
    private int provider, discovering = -1, position = -1, discoverSlot, discoverCandidate;
    private int cursor, slot, candidate;
    private boolean indexed, done, repairable, checkGoals = true;
    private long memory;
    private CapturedInputAllocation<K> repair;
    private Exchange exchange;
    private int repairFrom;
    private boolean canExchange;
    private BigInteger unlocked;
    private AllocationSearch.Candidate<K> assembly;
    private PlanVerification<K> verification;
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
        long observedWork = observed == null ? 0 : budget.threadTicks();
        long observedNanos = observed == null ? 0 : System.nanoTime();
        try (var costs = budget.trace(PlanningCostTrace.Origin.ALLOCATION,
                !indexed ? PlanningCostTrace.Stage.PREPARE : assembly == null ? PlanningCostTrace.Stage.SEARCH : PlanningCostTrace.Stage.VERIFY)) {
            budget.checkpoint();
            // The exploratory share ends at proposal. Physical replay and
            // force-craft verification still debit the full request budget.
            if (assembly == null && verification == null && budget.nodes() - workStarted >= allowance)
                return stop("local_work_limit");
            if (!indexed) index();
            else if (verification != null) {
                if (verification.step()) acceptWitness();
            } else if (assembly != null) {
                if (assembly.step()) {
                    if (assembly.plan == null) return stop("assembly_declined");
                    verification = assembly.pendingReplay();
                    if (verification == null) acceptWitness();
                }
            } else if (exchange != null) {
                if (exchange.step()) {
                    String reason = exchange.reason;
                    exchange.close();
                    exchange = null;
                    if (reason != null) return stop(reason);
                }
            } else if (goalsReached()) {
                observation = budget.observeCandidate(PlanningBudget.CandidateOrigin.ALLOCATION);
                long work = budget.threadTicks(), nanos = System.nanoTime();
                try {
                    assembly = new AllocationSearch.Candidate<>(new PlanStep.Sequence(steps), recipes, target, amount, stock,
                            seeds, external, preserve, force, false, budget, started);
                } finally { if (observation != null) observation.visit(work, nanos); }
            } else choose();
            return done;
        } catch (PlanningBudget.Exhausted failure) {
            if (failure.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw failure;
            return stop("workspace_declined");
        } catch (ArithmeticException overflow) {
            return stop("unrepresentable_candidate");
        } finally {
            if (observed != null) observed.visit(observedWork, observedNanos);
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
            if (!done) {
                if (value.remaining() != null && input.candidates().size() > 1 &&
                        alternativeReturns.computeIfAbsent(discovering, k -> new HashSet<>()).add(value.remaining()) &&
                        !reserve(256)) return;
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
        if (!checkGoals) return false;
        checkGoals = false;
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
        if (cursor == order.size()) { stalled("no_executable_combination"); return; }
        int entry = order.get(cursor);
        if (unlocked != null) {
            var ordinal = unlocked;
            unlocked = null;
            fire(entry, ordinal);
            return;
        }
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
            if (!repairable && (split || needed.containsKey(value.what())) &&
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
        if (prefix < 0) blocked.set(cursor);
        cursor = blocked.nextClearBit(cursor + 1);
        slot = candidate = 0; repairable = false; needed.clear(); choices.clear();
    }

    private CapturedRecipeDomain<K> domain(int entry) {
        var domain = domains.get(entry);
        if (domain == null) { domain = entries.get(entry).recipe().domain(budget); domains.put(entry, domain); }
        return domain;
    }

    private GraphRecipe<K> binding(int entry, BigInteger ordinal) {
        var source = entries.get(entry);
        String id = source.id() + "#" + ordinal;
        var recipe = recipes.get(id);
        if (recipe == null) {
            var resolved = domain(entry).resolve(ordinal);
            if (!reserve(640L + 192L * (resolved.slots().size() + resolved.outputs().size()))) return null;
            recipe = new GraphRecipe<>(id, source.binding(), resolved.slots(), resolved.outputs());
            recipes.put(id, recipe); variants.put(id, new Variant<>(entry, ordinal, recipe));
        }
        return recipe;
    }

    private void fire(int entry, BigInteger ordinal) {
        var recipe = binding(entry, ordinal);
        if (recipe == null) return;
        String id = recipe.id();
        boolean repeated = uses.containsKey(id);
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
        checkGoals = true;
        uses.merge(id, 1, Integer::sum);
        if (!canExchange && entries.get(entry).recipe().size() > 1) {
            repairFrom = steps.size() - 1;
            canExchange = true;
        }
        // A choice made before the first repeat can still be repriced.
        // The optimistic ceiling must not decide it was irrevocable.
        if (canExchange && !capacityChecked && entries.get(entry).recipe().size() > 1) {
            for (var input : recipe.slots()) {
                budget.check();
                if (entries.get(entry).recipe().inputs().get(input.inputSlot()).candidates().size() <= 1) continue;
                if (!reversible.containsKey(input.key()) && !reserve(160)) return;
                reversible.merge(input.key(), BigInteger.valueOf(input.amount()).multiply(runs), BigInteger::add);
            }
        }
        slot = candidate = 0; repairable = false; needed.clear(); choices.clear();
        if (repeated && !capacityChecked && !done && !supplied(target) &&
                have(target).compareTo(targetGoal) < 0) {
            capacityChecked = true;
            if (belowGoal()) { stalled("target_ceiling"); return; }
        }
        // Distinct bindings on a long state chain need no tracking. Start
        // observing only after binding reuse outside a variable target batch.
        if (!done && !disabled &&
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
                    if (supply.putIfAbsent(key, ceilingStock(key)) == null)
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

    private BigInteger ceilingStock(K key) {
        return have(key).add(reversible.getOrDefault(key, BigInteger.ZERO));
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
                var n = supply == null ? (producers.containsKey(key) ? null : ceilingStock(key)) : supply.get(key);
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
            stalled("stable_prefix");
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

    private void stalled(String reason) {
        long bytes = 2048L + (order.size() + 7L) / 4;
        if (canExchange && steps.size() > repairFrom && budget.tryReserve(bytes))
            exchange = new Exchange(reason, bytes);
        else stop(reason);
    }

    /**
     * Repair an actual stall, without reserving stock on successful paths. Walk
     * the trace backwards. For each key, after is stock just after the batch,
     * slack the least stock during the unchanged suffix (including the instant
     * after paying each firing but before crediting its returns). Thus changing
     * an earlier binding cannot borrow a later receipt, even for a tool.
     */
    private final class Exchange implements AutoCloseable {
        private final Map<K, BigInteger> after = new LinkedHashMap<>(), slack = new LinkedHashMap<>();
        private final BitSet tried = new BitSet(), deferred = new BitSet();
        private final Map<K, BigInteger> bill = new LinkedHashMap<>(), refundable = new LinkedHashMap<>();
        private final Set<K> returns = new HashSet<>();
        private String reason;
        private int index = steps.size(), reader, successor;
        private PlanStep.Batch batch;
        private Variant<K> old;
        private Iterator<K> spent, receipts;
        private List<Integer> readers = List.of();
        private CapturedInputAllocation<K> pending;
        private CapturedTraceRematch<K> joint;
        private int frame, install, checkSlot, checkOption;
        private boolean committing, screening;
        private BigInteger available = BigInteger.ZERO;
        private Iterator<Map.Entry<K, BigInteger>> restore, publish;
        private BigInteger follow, runs;
        private long scratch, trial;

        Exchange(String reason, long bytes) { this.reason = reason; scratch = bytes; }

        boolean step() {
            budget.check();
            if (screening) return screen();
            if (joint != null) return jointStep();
            if (pending != null) {
                if (!pending.step()) return false;
                var ordinal = pending.result();
                pending.close();
                pending = null;
                if (ordinal == null) return retry();
                if (runs == null) return demand(ordinal);
                if (ordinal.equals(old.ordinal())) return retry();
                return replace(ordinal);
            }
            if (batch == null) {
                // A compressed multi-recipe period is opaque. Never unroll it.
                if (index <= repairFrom || !(steps.get(index - 1) instanceof PlanStep.Batch b))
                    return startJoint();
                index--;
                batch = b;
                old = variants.get(b.recipe());
                if (entries.get(old.entry()).recipe().size() <= 1) return rewind();
                tried.clear();
                spent = old.recipe().inputs().keySet().iterator();
                receipts = alternativeReturns.getOrDefault(old.entry(), Set.of()).iterator();
                if (!seeds.isEmpty() && have(target).compareTo(targetGoal) >= 0) return demand(null);
                return false;
            }
            if (reader < readers.size()) {
                int next = readers.get(reader++);
                if (tried.get(next) || declined.contains(order.get(next))) return false;
                tried.set(next);
                if (reason.equals("no_executable_combination")) deferred.set(next);
                successor = next;
                var d = domain(order.get(next));
                if (d.size().equals(BigInteger.ONE)) return demand(BigInteger.ZERO);
                pending = d.rematch((k, max) -> supplied(k) ? null :
                        have(k).add(paid(k).multiply(BigInteger.valueOf(batch.runs()))));
                return false;
            }
            if (!spent.hasNext()) {
                if (!receipts.hasNext()) return rewind();
                K key = receipts.next();
                // A substitute can make a new return, even when the blocked
                // successor never consumed any key from the original bill.
                if (!supplied(key) && returns.add(key)) {
                    if (!budget.tryReserve(128)) return true;
                    scratch += 128;
                    readers = consumers.getOrDefault(key, List.of());
                    reader = 0;
                }
                return false;
            }
            K key = spent.next();
            if (!supplied(key)) {
                if (!refundable.containsKey(key)) {
                    if (!budget.tryReserve(192)) return true;
                    scratch += 192;
                }
                refundable.merge(key, paid(key).multiply(BigInteger.valueOf(batch.runs())), BigInteger::add);
                readers = consumers.getOrDefault(key, List.of());
                reader = 0;
            }
            return false;
        }

        private BigInteger paid(K key) { return BigInteger.valueOf(old.recipe().inputs().getOrDefault(key, 0L)); }
        private BigInteger made(K key) { return BigInteger.valueOf(old.recipe().outputs().getOrDefault(key, 0L)); }
        private BigInteger post(K key) { return after.getOrDefault(key, have(key)); }
        private BigInteger room(K key) { return slack.getOrDefault(key, have(key)); }

        // A greedy successor bill may itself compete for another ingredient.
        // If the cheap exchanges failed, price the existing word and one more
        // firing jointly. Keep the old word intact until physical replay passes.
        private boolean startJoint() {
            successor = deferred.nextSetBit(0);
            if (successor < 0) return true;
            deferred.clear(successor);
            checkSlot = checkOption = 0;
            available = BigInteger.ZERO;
            screening = true;
            return false;
        }

        // Optimistic marginal check only. Allow every former debit back
        // and any new container return, but don't build a model for a
        // successor which would still be missing an unrelated ingredient.
        private boolean screen() {
            var recipe = entries.get(order.get(successor)).recipe();
            if (checkSlot < recipe.inputs().size()) {
                var input = recipe.inputs().get(checkSlot);
                if (checkOption == input.candidates().size()) return startJoint();
                var stack = input.candidates().get(checkOption++).stack();
                K key = stack.what();
                if (!supplied(key) && !returns.contains(key) && stack.amount() > 0) {
                    var copies = have(key).add(refundable.getOrDefault(key, BigInteger.ZERO))
                            .divide(BigInteger.valueOf(stack.amount()));
                    available = recipe.mixed(input) ? available.add(copies) : copies;
                    if (available.compareTo(BigInteger.valueOf(input.multiplier())) < 0) return false;
                }
                checkSlot++;
                checkOption = 0;
                available = BigInteger.ZERO;
                return false;
            }
            screening = false;
            joint = new CapturedTraceRematch<>(entries, k -> supplied(k) ? null : post(k),
                    CapturedReachableWitness.this::domain, budget);
            frame = index;
            return false;
        }

        private boolean jointStep() {
            if (committing) return commitJoint();
            if (frame < steps.size()) {
                var step = (PlanStep.Batch) steps.get(frame++);
                joint.append(variants.get(step.recipe()).entry(), step.runs());
                return false;
            }
            if (frame == steps.size()) {
                joint.append(order.get(successor), 1);
                frame++;
                return false;
            }
            if (!joint.step()) return false;
            if (!joint.accepted()) {
                joint.close();
                joint = null;
                return startJoint();
            }
            resetPrefix(-1);
            span = 1;
            blocked.clear();
            restore = after.entrySet().iterator();
            publish = joint.stock().entrySet().iterator();
            committing = true;
            return false;
        }

        private boolean commitJoint() {
            if (frame > index + 1) {
                frame--;
                drop(((PlanStep.Batch) steps.remove(steps.size() - 1)).recipe());
                return false;
            }
            if (install < joint.picks().size()) {
                var pick = joint.picks().get(install++);
                var recipe = binding(pick.entry(), pick.ordinal());
                if (recipe == null || !reserve(64)) return true;
                uses.merge(recipe.id(), 1, Integer::sum);
                steps.add(PlanStep.batch(recipe.id(), pick.runs()));
                return false;
            }
            // A superseded payment or receipt may not appear in any new
            // binding. Restore its pre-word balance before applying changes.
            if (restore.hasNext() || publish.hasNext()) {
                var e = restore.hasNext() ? restore.next() : publish.next();
                put(e.getKey(), e.getValue());
                return false;
            }
            cursor = 0;
            checkGoals = true;
            repairFrom = steps.size();
            canExchange = false;
            budget.note("candidate_exchange", "joint; batches=" + install + "; successor=" + successor);
            reason = null;
            return true;
        }

        private boolean rewind() {
            for (var key : old.recipe().inputs().keySet()) {
                if (!rewind(key)) return true;
            }
            for (var key : old.recipe().outputs().keySet()) {
                if (!old.recipe().inputs().containsKey(key) && !rewind(key)) return true;
            }
            batch = null;
            return false;
        }

        private boolean rewind(K key) {
            budget.check();
            if (supplied(key)) return true;
            if (!after.containsKey(key)) {
                if (!budget.tryReserve(384)) return false;
                scratch += 384;
            }
            var end = post(key);
            var start = end.add(paid(key).subtract(made(key)).multiply(BigInteger.valueOf(batch.runs())));
            slack.put(key, room(key).min(start.subtract(paid(key))).min(end.subtract(made(key))));
            after.put(key, start);
            return true;
        }

        // A null successor represents the explicit final inventory constraints.
        // A real successor pays gross inputs, never net of its own returns.
        private boolean demand(BigInteger ordinal) {
            follow = ordinal;
            if (ordinal == null) {
                if (!charge(256L * (seeds.size() + 1L))) return true;
                for (var entry : seeds.entrySet()) {
                    budget.check();
                    bill.put(entry.getKey(), BigInteger.valueOf(entry.getValue()));
                }
                bill.put(target, targetGoal);
            } else {
                var d = domain(order.get(successor));
                long mark = d.markResolved();
                try {
                    var slots = d.resolve(ordinal).slots();
                    if (!charge(256L * slots.size())) return true;
                    for (var slot : slots) {
                        budget.check();
                        bill.merge(slot.key(), BigInteger.valueOf(slot.amount()), BigInteger::add);
                    }
                } finally { budget.release(d.transferResolved(mark)); }
            }
            runs = BigInteger.ZERO;
            for (var e : bill.entrySet()) {
                budget.check();
                K key = e.getKey();
                if (supplied(key)) continue;
                var missing = e.getValue().subtract(have(key));
                if (missing.signum() <= 0) continue;
                if (paid(key).signum() == 0) return retry();
                runs = runs.max(CheckedAmounts.ceilDiv(missing, paid(key)));
            }
            if (runs.signum() == 0 || runs.compareTo(BigInteger.valueOf(batch.runs())) > 0) return retry();
            pending = domain(old.entry()).rematch(this::capacity);
            return false;
        }

        // For one firing with no intervening steps this is H+D-max(O,N).
        // For a tail of r identical firings constrain both endpoints, suffix
        // slack and the successor. Recheck the actual returns before commit.
        private BigInteger capacity(K key, BigInteger maximum) {
            if (supplied(key)) return null;
            var debit = paid(key);
            var start = post(key).add(debit.subtract(made(key)).multiply(runs));
            var free = room(key).min(post(key).subtract(made(key)))
                    .min(have(key).subtract(bill.getOrDefault(key, BigInteger.ZERO)));
            return start.min(debit.multiply(runs).add(free).divide(runs)).max(BigInteger.ZERO);
        }

        private boolean replace(BigInteger ordinal) {
            var d = domain(old.entry());
            long mark = d.markResolved();
            try {
                var resolved = d.resolve(ordinal);
                var original = old.recipe();
                if (!charge(512L + 512L * (resolved.slots().size() + resolved.outputs().size() +
                        original.inputs().size() + original.outputs().size()))) return true;
                var entry = entries.get(old.entry());
                var replacement = new GraphRecipe<>(entry.id() + "#" + ordinal, entry.binding(),
                        resolved.slots(), resolved.outputs());
                var delta = new LinkedHashMap<K, BigInteger>();
                add(delta, original.inputs(), 1);
                add(delta, original.outputs(), -1);
                add(delta, replacement.inputs(), -1);
                add(delta, replacement.outputs(), 1);
                for (var change : delta.entrySet()) {
                    budget.check();
                    K key = change.getKey();
                    var start = post(key).add(paid(key).subtract(made(key)).multiply(runs));
                    var diff = change.getValue().multiply(runs);
                    if (start.compareTo(BigInteger.valueOf(replacement.inputs().getOrDefault(key, 0L))) < 0 ||
                            post(key).add(diff).compareTo(BigInteger.valueOf(replacement.outputs().getOrDefault(key, 0L))) < 0 ||
                            room(key).add(diff).signum() < 0 ||
                            have(key).add(diff).compareTo(bill.getOrDefault(key, BigInteger.ZERO)) < 0)
                        return retry();
                    change.setValue(diff);
                }
                apply(replacement, ordinal, delta);
                return true;
            } finally { budget.release(d.transferResolved(mark)); }
        }

        private void add(Map<K, BigInteger> delta, Map<K, Long> amounts, int sign) {
            for (var e : amounts.entrySet()) {
                budget.check();
                if (!supplied(e.getKey())) delta.merge(e.getKey(), BigInteger.valueOf(e.getValue() * sign), BigInteger::add);
            }
        }

        private void apply(GraphRecipe<K> recipe, BigInteger ordinal, Map<K, BigInteger> delta) {
            if (!reserve(96L + (recipes.containsKey(recipe.id()) ? 0 : 640L + domain(old.entry()).resolvedBytes()))) return;
            recipes.putIfAbsent(recipe.id(), recipe);
            variants.putIfAbsent(recipe.id(), new Variant<>(old.entry(), ordinal, recipe));
            uses.merge(recipe.id(), 1, Integer::sum);
            long keep = batch.runs() - runs.longValueExact();
            if (keep > 0) {
                steps.set(index, new PlanStep.Batch(batch.recipe(), keep));
                steps.add(index + 1, PlanStep.batch(recipe.id(), runs));
            } else {
                steps.set(index, PlanStep.batch(recipe.id(), runs));
                drop(batch.recipe());
            }
            resetPrefix(-1);
            span = 1;
            blocked.clear();
            for (var e : delta.entrySet()) {
                budget.check();
                if (e.getValue().signum() != 0) put(e.getKey(), have(e.getKey()).add(e.getValue()));
            }
            // Commit only a progressing exchange. Dispatch the paid successor
            // before another greedy alternative can steal its input again.
            repairFrom = steps.size();
            canExchange = false;
            checkGoals = true;
            cursor = follow == null ? 0 : successor;
            unlocked = follow;
            budget.note("candidate_exchange", "batch=" + index + "; suffix=" + (steps.size() - index - 1) +
                    "; successor=" + (follow == null ? "reserve" : successor) + "; runs=" + runs);
            reason = null;
        }

        private void drop(String id) {
            if (uses.merge(id, -1, Integer::sum) == 0) {
                recipes.remove(id);
                variants.remove(id);
                uses.remove(id);
            }
        }

        private boolean charge(long bytes) {
            if (!budget.tryReserve(bytes)) return false;
            trial += bytes;
            return true;
        }

        private boolean retry() {
            runs = follow = null;
            bill.clear();
            budget.release(trial);
            trial = 0;
            return false;
        }

        @Override public void close() {
            if (pending != null) pending.close();
            if (joint != null) joint.close();
            budget.release(trial + scratch);
            trial = scratch = 0;
        }
    }

    private PlanChannel<K> publisher;

    void publishTo(PlanChannel<K> owner) { publisher = owner; }

    private void acceptWitness() {
        result = assembly.plan; done = true;
        if (publisher != null && !preserve && result.feasible()) publisher.witness(result, false);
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
        finishObservation(reason.equals("assembly_declined") ?
                PlanningBudget.CandidateOutcome.REJECTED : PlanningBudget.CandidateOutcome.INCONCLUSIVE);
        budget.note("candidate_reachable", reason + "; variants=" + variants.size() + "; work=" + (budget.nodes() - workStarted));
        return true;
    }

    GraphPlan<K> result() { return result; }
    List<Variant<K>> variants() { return List.copyOf(variants.values()); }

    /** Export only bindings already owned by this verified word. No activation,
     * recipe decoding or enumeration of discarded candidates during handoff. */
    CapturedCatalog.Coverage witnessCoverage(long revision, java.util.function.IntFunction<BigInteger> prefix) {
        if (result == null) throw new IllegalStateException("Unverified forward witness");
        var ordinals = new LinkedHashMap<Integer, List<BigInteger>>();
        for (var variant : variants.values())
            ordinals.computeIfAbsent(variant.entry(), k -> new ArrayList<>()).add(variant.ordinal());
        var scopes = new ArrayList<CapturedCatalog.DomainCoverage>(ordinals.size());
        ordinals.forEach((index, extra) -> {
            var domain = domains.get(index);
            var expanded = prefix.apply(index);
            if (expanded.signum() != 0) extra.removeIf(o -> o.compareTo(expanded) < 0);
            scopes.add(new CapturedCatalog.DomainCoverage(entries.get(index).id(), expanded,
                    domain.size(), extra, domain.captureComplete()));
        });
        return new CapturedCatalog.Coverage(revision, scopes, false);
    }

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
        if (exchange != null) exchange.close(); exchange = null;
        if (repair != null) repair.close(); repair = null;
        if (verification != null) verification.close(); verification = null;
        if (assembly != null) assembly.close(); assembly = null;
        domains.values().forEach(CapturedRecipeDomain::close); domains.clear();
        guards.clear();
        budget.release(memory); memory = 0; done = true;
    }
}
