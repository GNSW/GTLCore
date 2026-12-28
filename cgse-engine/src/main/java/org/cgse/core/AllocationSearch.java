// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Native bounded allocation search after the selected-region fast path. Each edge
 * is an executable, compressed batch. Branches share immutable recipes and roll
 * back only changed ledger entries; no branch clones a crafting tree or inventory.
 * Failure here is UNKNOWN, never a proof that the network lacks ingredients.
 */
final class AllocationSearch<K> {

    private final GraphCompiler<K> compiler;
    private final K target;
    private final long amount, started;
    private final Map<K, Long> stock;
    private final Map<K, Long> requiredSeeds;
    private final Set<K> external;
    private final boolean preserve, force;
    private final BigInteger productionGoal;
    private final PlanningBudget budget;
    private final Set<String> excluded;
    private final Map<K, BigInteger> goals = new LinkedHashMap<>();
    private final Deque<K> pending = new ArrayDeque<>();
    private final Set<K> discovered = new HashSet<>();
    private final Map<String, GraphRecipe<K>> relevant = new LinkedHashMap<>();
    private final List<GraphRecipe<K>> recipes = new ArrayList<>();
    private final List<SequenceSummary<K>> summaries = new ArrayList<>();
    private final Map<String, Map<String, BigInteger>> actionCounts = new HashMap<>();
    private PartialOrder<K> partialOrder;
    private long orderedAway;
    // This search models the available network plus hypothetical recipe deltas,
    // not the CPU's physical inventory. Stock at Long.MAX_VALUE must not forbid
    // a recipe with a positive byproduct: the final witness borrows only its
    // required prefix and independently checks all actual long-sized balances.
    private final Map<K, BigInteger> held = new LinkedHashMap<>();
    private final List<Change<K>> undo = new ArrayList<>();
    private final List<PlanStep> path = new ArrayList<>();
    private final Deque<Frame> stack = new ArrayDeque<>();
    private final Map<Stamp, List<BitSet>> visited = new HashMap<>();

    private static final class Item {
        final int id;
        long unit;

        Item(int id) { this.id = id; }
    }

    private final Map<K, Item> items = new HashMap<>();
    private Iterator<GraphRecipe<K>> discovering;
    private K discoveringKey;
    private int phase, index;
    private long hash1, hash2, memory;
    private Candidate<K> checking;
    private CapturedStockFrontier<K> walk;
    private boolean lastWasWalk;
    private DemandExpansion<K> expansion;
    private LinearMacroCompilation<K> macros;
    private GraphPlan<K> result;
    private final List<GraphCompiler.QuantityCertificate<K>> certificates;
    private final PlanningBudget.Meter service = new PlanningBudget.Meter();
    private OrderProofs<K> proofs;

    AllocationSearch<K> proofs(OrderProofs<K> value) {
        proofs = value;
        return this;
    }

    AllocationSearch(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> requiredSeeds,
                     boolean preserve, boolean force, Set<String> excluded, PlanningBudget budget, long started) {
        this.compiler = compiler;
        this.target = target;
        this.amount = amount;
        this.stock = stock;
        this.requiredSeeds = requiredSeeds;
        this.external = external;
        this.preserve = preserve;
        this.force = force;
        productionGoal = force ? PlanningInventory.exactAmount(stock, target).add(BigInteger.valueOf(amount)) : null;
        this.excluded = excluded;
        this.budget = budget;
        this.started = started;
        certificates = compiler.quantityCertificates(excluded);
        goals.put(target, BigInteger.valueOf(amount));
        pending.add(target);
        requiredSeeds.forEach((key, count) -> goals.merge(key, BigInteger.valueOf(count), BigInteger::add));
        pending.addAll(requiredSeeds.keySet());
    }

    boolean step() {
        String previousFailure = budget.failureDetail();
        try (var visit = service.enter(budget)) {
            return advance();
        } catch (PlanningBudget.Exhausted failure) {
            if (failure.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw failure;
            // This is an optional executable-prefix strategy, not the owner
            // of the order. Release its retained closure and summaries before
            // handing back to source/count search. No failure proof is learned.
            discard();
            budget.failureDetail(previousFailure);
            budget.note("allocation", "workspace_exhausted; other_frontiers_retained");
            return true;
        }
    }

    /** Work performed by this retained frontier, excluding other strategies' turns. */
    long searchWork() { return service.search(); }

    private Item item(K key) {
        return items.computeIfAbsent(key, ignored -> new Item(items.size()));
    }

    private void indexPorts(Map<K, Long> ports) {
        for (var port : ports.entrySet()) {
            budget.operation(PlanningBudget.Operation.SCAN, 0);
            var material = item(port.getKey());
            material.unit = CheckedAmounts.commonUnit(material.unit, port.getValue());
        }
    }

    private boolean advance() {
        budget.check();
        budget.phase(PlanningBudget.Phase.SOLVE);
        if (phase == 0) {
            discover();
            return false;
        }
        if (phase == 1) {
            if (index < recipes.size()) {
                var recipe = recipes.get(index++);
                summaries.add(SequenceSummary.recipe(recipe));
                actionCounts.put(recipe.id(), macros == null ? Map.of(recipe.id(), BigInteger.ONE) : macros.counts(recipe.id()));
                indexPorts(recipe.inputs());
                indexPorts(recipe.outputs());
                reserve(256L + 128L * (recipe.inputs().size() + recipe.outputs().size()));
            } else {
                item(target);
                for (K key : items.keySet()) {
                    BigInteger available = PlanningInventory.exactAmount(stock, key);
                    // A finite, explicitly permitted external requirement for this
                    // candidate. This is not physical stock or a MAX_VALUE sentinel.
                    if (external.contains(key)) available = available.max(goals.getOrDefault(key, BigInteger.ZERO));
                    set(key, available, false);
                }
                // Sleep sets preserve an executable representative of adjacent
                // independent permutations without assuming a fixed multiset.
                // Bound the optional pair cache, not the admissible recipe graph.
                if (recipes.size() <= 256 && recipes.stream().noneMatch(GraphRecipe::batchSensitiveInputs))
                    partialOrder = new PartialOrder<>(summaries, budget);
                stack.push(new Frame(0, 0, new BitSet()));
                visit(new BitSet());
                Map<K, BigInteger> required = new LinkedHashMap<>();
                BigInteger reserve = BigInteger.valueOf(requiredSeeds.getOrDefault(target, 0L));
                BigInteger targetGoal = BigInteger.valueOf(amount).add(force ? reserve.max(PlanningInventory.exactAmount(stock, target)) : reserve);
                required.put(target, targetGoal);
                requiredSeeds.forEach((key, count) -> required.merge(key, BigInteger.valueOf(count), BigInteger::max));
                expansion = new DemandExpansion<>(relevant, held, required, external, budget);
                phase = 4;
                if (compiler.mode() == GraphMode.FULL)
                    walk = CapturedStockFrontier.fixed(recipes, items.keySet(), key -> Math.max(1L, items.get(key).unit),
                            target, amount, stock, external, requiredSeeds, force, budget);
            }
            return false;
        }
        if (phase == 5) {
            if (!macros.step()) return false;
            relevant.clear();
            relevant.putAll(macros.recipes());
            recipes.addAll(relevant.values());
            phase = 1;
            return false;
        }
        if (phase == 3) return true;
        if (checking != null) {
            if (!checking.step()) return false;
            result = checking.plan;
            checking.close();
            checking = null;
            if (phase == 4) retirePrefix();
            if (result != null) {
                finish();
                return true;
            }
        }
        if (phase == 4) return proposePrefix();
        if (stack.isEmpty()) {
            finish();
            return true;
        }
        Frame frame = stack.peek();
        if (!frame.checkedGoal) {
            frame.checkedGoal = true;
            if (backjump()) return false;
            if (provenResourceConflict()) frame.recipe = recipes.size();
            BigInteger goal = BigInteger.valueOf(amount);
            if (force) goal = goal.add(PlanningInventory.exactAmount(stock, target));
            if (held.getOrDefault(target, BigInteger.ZERO).compareTo(goal) >= 0) {
                checking = candidate(new PlanStep.Sequence(path));
                return false;
            }
        }
        if (frame.recipe >= recipes.size()) {
            rollback(frame.mark);
            while (path.size() > frame.pathSize) path.remove(path.size() - 1);
            if (stack.size() > 1) {
                memory -= 96;
                budget.release(96);
            }
            stack.pop();
            return false;
        }
        int recipeIndex = frame.recipe;
        if (frame.sleeping.get(recipeIndex)) {
            orderedAway++;
            frame.recipe++;
            frame.nextRuns = 0;
            return false;
        }
        if (frame.nextRuns == 0) {
            frame.maximum = maximum(recipeIndex);
            frame.nextRuns = frame.maximum;
        }
        long runs = frame.nextRuns;
        // Enumerate all small allocations, and the useful maximum / half / one
        // breakpoints for large ones. The latter is deliberately not exhaustive.
        if (runs <= 1) {
            frame.sleeping.set(recipeIndex);
            frame.recipe++;
            frame.nextRuns = 0;
        } else frame.nextRuns = frame.maximum <= 32 ? runs - 1 : runs > 2 ? runs / 2 : 1;
        if (runs == 0) return false;
        int mark = undo.size(), size = path.size();
        var summary = summaries.get(recipeIndex);
        for (var entry : summary.delta().entrySet()) {
            budget.check();
            BigInteger next = held.getOrDefault(entry.getKey(), BigInteger.ZERO)
                    .add(entry.getValue().multiply(BigInteger.valueOf(runs)));
            set(entry.getKey(), next, true);
        }
        BitSet sleeping = partialOrder == null ? new BitSet() : partialOrder.after(frame.sleeping, recipeIndex);
        if (!visit(sleeping)) {
            rollback(mark);
            return false;
        }
        path.add(new PlanStep.Batch(recipes.get(recipeIndex).id(), runs));
        reserve(96);
        if (stack.size() >= 4096) {
            // This bounded strategy has not proved failure. Let the owning
            // planner try other source selections instead of aborting the order
            // long before its cumulative work/time/memory budget is exhausted.
            finish();
            return true;
        }
        stack.push(new Frame(mark, size, sleeping));
        return false;
    }

    private void discover() {
        if (discovering != null) {
            if (!discovering.hasNext()) {
                discovering = null;
                return;
            }
            GraphRecipe<K> recipe = discovering.next();
            if (excluded.contains(recipe.id())) return;
            relevant.putIfAbsent(recipe.id(), recipe);
            BigInteger count = CheckedAmounts.ceilDiv(goals.get(discoveringKey), BigInteger.valueOf(recipe.outputs().get(discoveringKey)));
            for (var input : recipe.inputs().entrySet()) {
                budget.check();
                goals.merge(input.getKey(), BigInteger.valueOf(input.getValue()).multiply(count), BigInteger::max);
                if (!discovered.contains(input.getKey())) pending.add(input.getKey());
            }
            return;
        }
        if (pending.isEmpty()) {
            if (relevant.size() >= 32) {
                macros = new LinearMacroCompilation<>(relevant, target, requiredSeeds.keySet(), budget);
                phase = 5;
            } else {
                recipes.addAll(relevant.values());
                phase = 1;
            }
            return;
        }
        discoveringKey = pending.removeFirst();
        if (discovered.add(discoveringKey)) discovering = compiler.producers(discoveringKey).iterator();
    }

    private long maximum(int index) {
        SequenceSummary<K> summary = summaries.get(index);
        long bound = Long.MAX_VALUE, useful = 0;
        boolean changed = false;
        // These are one-recipe summaries (also for compiled macro recipes).
        // Their delta map retains every input, including zero net changes, in
        // the same order as keys(). No per-node union or support cache is needed.
        for (var term : summary.delta().entrySet()) {
            budget.check();
            K key = term.getKey();
            BigInteger current = held.getOrDefault(key, BigInteger.ZERO);
            BigInteger required = summary.required(key);
            if (current.compareTo(required) < 0) return 0;
            BigInteger delta = term.getValue();
            changed |= delta.signum() != 0;
            if (delta.signum() < 0) {
                if (current.bitLength() <= 63 && required.bitLength() <= 63 && delta.bitLength() <= 63 &&
                        delta.longValue() != Long.MIN_VALUE) {
                    long subsequent = (current.longValue() - required.longValue()) / -delta.longValue();
                    // Compare before adding: MAX subsequent runs already reach
                    // the long batch cap and MAX + 1 would overflow.
                    if (subsequent < bound) bound = Math.min(bound, subsequent + 1);
                } else bound = Math.min(bound, ExactAmounts.capped(current.subtract(required).divide(delta.negate()).add(BigInteger.ONE)));
            }
            else if (delta.signum() > 0) {
                BigInteger goal = goals.getOrDefault(key, BigInteger.ZERO);
                if (force && key.equals(target)) goal = goal.max(productionGoal);
                if (goal.compareTo(current) > 0) {
                    long needed = goal.bitLength() <= 63 && current.bitLength() <= 63 && delta.bitLength() <= 63 ?
                            CheckedAmounts.ceilDiv(goal.longValue() - current.longValue(), delta.longValue()) :
                            ExactAmounts.capped(CheckedAmounts.ceilDiv(goal.subtract(current), delta));
                    useful = Math.max(useful, needed);
                }
            }
        }
        // A transformation with an identically zero vector cannot help a material
        // objective. A catalyst-returning productive recipe has nonzero other keys.
        if (!changed) return 0;
        bound = Math.min(bound, Math.max(useful, 1));
        if (proofs != null && proofs.hasPrefixConflicts())
            return ExactAmounts.capped(proofs.maximumAdditional(cumulativeCounts(), actionCounts.get(recipes.get(index).id()), BigInteger.valueOf(bound)));
        return bound;
    }

    private void set(K key, BigInteger value, boolean record) {
        if (value.signum() < 0) throw new IllegalArgumentException("Negative search inventory");
        BigInteger old = held.getOrDefault(key, BigInteger.ZERO);
        if (old.equals(value)) return;
        if (record) {
            undo.add(new Change<>(key, old));
            reserve(96);
        }
        long id = items.get(key).id + 1L;
        hash1 ^= mix(id * 0x9e3779b97f4a7c15L ^ old.longValue()) ^ mix(id * 0x9e3779b97f4a7c15L ^ value.longValue());
        hash2 ^= mix(id * 0xd6e8feb86659fd93L + old.hashCode()) ^ mix(id * 0xd6e8feb86659fd93L + value.hashCode());
        if (value.signum() == 0) held.remove(key);
        else held.put(key, value);
    }

    private void rollback(int mark) {
        while (undo.size() > mark) {
            budget.check();
            Change<K> change = undo.remove(undo.size() - 1);
            set(change.key(), change.previous(), false);
            memory -= 96;
            budget.release(96);
        }
    }

    private boolean visit(BitSet sleeping) {
        // This is only a negative search heuristic. Neither a hash nor search
        // exhaustion is ever accepted as a material witness or an impossibility proof.
        var labels = visited.computeIfAbsent(new Stamp(hash1, hash2), ignored -> new ArrayList<>());
        if (labels.stream().anyMatch(old -> PartialOrder.subset(old, sleeping))) return false;
        // Reaching the same marking with fewer sleeping actions can expose a
        // continuation that the old representative was forbidden to explore.
        for (var it = labels.iterator(); it.hasNext();) {
            var old = it.next();
            if (!PartialOrder.subset(sleeping, old)) continue;
            it.remove();
            // Replaced labels are no longer retained. Charging their cumulative
            // history can exhaust memory while the live cache stays small.
            long released = 96L + old.toLongArray().length * 8L;
            memory -= released;
            budget.release(released);
        }
        labels.add((BitSet) sleeping.clone());
        reserve(96L + sleeping.toLongArray().length * 8L);
        return true;
    }

    private static long mix(long value) {
        value = (value ^ value >>> 30) * 0xbf58476d1ce4e5b9L;
        value = (value ^ value >>> 27) * 0x94d049bb133111ebL;
        return value ^ value >>> 31;
    }

    private void reserve(long bytes) {
        budget.reserve(bytes);
        memory += bytes;
    }

    // Alternate complete slices. Keep the other continuation alive through
    // physical verification: rejecting one proposal says nothing about it.
    private boolean proposePrefix() {
        lastWasWalk = walk != null && (expansion == null || !lastWasWalk || walk.assembling());
        PlanStep steps;
        if (lastWasWalk) {
            if (!walk.step()) return false;
            steps = walk.steps();
        } else {
            if (!expansion.step()) return false;
            steps = expansion.result();
        }
        if (steps == null) retirePrefix();
        else checking = candidate(steps);
        return false;
    }

    private void retirePrefix() {
        if (lastWasWalk) {
            walk.close();
            walk = null;
        } else {
            expansion.close();
            expansion = null;
        }
        if (walk == null && expansion == null) phase = 2;
    }

    private void finish() {
        if (phase != 3 && orderedAway > 0) budget.note("allocation_partial_order", "sleep_pruned=" + orderedAway);
        phase = 3;
        if (checking != null) checking.close();
        checking = null;
        if (walk != null) walk.close();
        walk = null;
        if (expansion != null) expansion.close();
        expansion = null;
        if (macros != null) macros.close();
        macros = null;
        budget.release(memory);
        memory = 0;
    }

    // Let an in-flight witness reach physical verification before a local
    // handoff. The global order budget and cancellation still apply.
    boolean verifying() { return (checking != null || walk != null && walk.assembling()); }

    /** Retain the compiled frontier while another bounded strategy tries its counts. */
    boolean readyForCountSearch() { return phase == 2 && checking == null; }

    void discard() { finish(); }

    GraphPlan<K> verifiedResult() { return result; }

    GraphPlan<K> result() {
        if (phase != 3) throw new IllegalStateException("Allocation search incomplete");
        return result;
    }

    private record Change<K>(K key, BigInteger previous) {}

    private record Stamp(long first, long second) {}

    private static final class Frame {

        final int mark, pathSize;
        int recipe;
        long maximum, nextRuns;
        boolean checkedGoal;
        final BitSet sleeping;

        Frame(int mark, int pathSize, BitSet sleeping) {
            this.mark = mark;
            this.pathSize = pathSize;
            this.sleeping = sleeping;
        }
    }

    private Candidate<K> candidate(PlanStep witness) {
        return new Candidate<>(macros == null ? witness : macros.expand(witness), relevant, target, amount, stock,
                requiredSeeds, external, preserve, force, false, budget, started, compiler.mode()).startupCatalog(compiler.mode() == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded);
    }

    private boolean provenResourceConflict() {
        for (var certificate : certificates) {
            BigInteger available = BigInteger.ZERO, required = BigInteger.ZERO;
            boolean applicable = true;
            for (var entry : certificate.weights().entrySet()) {
                budget.check();
                K key = entry.getKey();
                if (external.contains(key) && entry.getValue().signum() != 0) {
                    applicable = false;
                    break;
                }
                BigInteger goal = BigInteger.valueOf(requiredSeeds.getOrDefault(key, 0L));
                if (key.equals(target)) {
                    if (force) goal = goal.max(PlanningInventory.exactAmount(stock, key));
                    goal = goal.add(BigInteger.valueOf(amount));
                }
                required = required.add(entry.getValue().multiply(goal));
                available = available.add(entry.getValue().multiply(held.getOrDefault(key, BigInteger.ZERO)));
            }
            if (applicable && available.compareTo(required) < 0) return true;
        }
        return false;
    }

    private boolean backjump() {
        if (proofs == null || !proofs.hasPrefixConflicts()) return false;
        Map<String, BigInteger> counts = cumulativeCounts();
        if (!proofs.rejectedPrefix(counts)) return false;
        int firstForbidden = path.size();
        while (firstForbidden > 0) {
            var batch = (PlanStep.Batch) path.get(firstForbidden - 1);
            addCounts(counts, batch, BigInteger.valueOf(batch.runs()).negate());
            if (!proofs.rejectedPrefix(counts)) break;
            firstForbidden--;
        }
        int previousDepth = stack.size();
        // Every suffix of this prefix is impossible under a shared, proved
        // count clause. Skip directly to its last relevant execution decision.
        while (!stack.isEmpty() && path.size() >= firstForbidden) {
            Frame frame = stack.pop();
            rollback(frame.mark);
            while (path.size() > frame.pathSize) path.remove(path.size() - 1);
            if (!stack.isEmpty()) {
                memory -= 96;
                budget.release(96);
            }
        }
        budget.note("allocation_backjump", "levels=" + previousDepth + "->" + stack.size());
        return true;
    }

    private Map<String, BigInteger> cumulativeCounts() {
        Map<String, BigInteger> counts = new LinkedHashMap<>();
        for (PlanStep step : path) {
            budget.check();
            var batch = (PlanStep.Batch) step;
            addCounts(counts, batch, BigInteger.valueOf(batch.runs()));
        }
        return counts;
    }

    private void addCounts(Map<String, BigInteger> counts, PlanStep.Batch batch, BigInteger times) {
        for (var entry : actionCounts.get(batch.recipe()).entrySet()) {
            budget.check();
            counts.merge(entry.getKey(), entry.getValue().multiply(times), BigInteger::add);
        }
    }

    /** Shared material/seed assembly for every native executable witness. */
    static final class Candidate<K> implements AutoCloseable {

        final Map<String, GraphRecipe<K>> relevant;
        final K target;
        final long amount, started;
        final Map<K, Long> stock;
        final Map<K, Long> requiredSeeds;
        Map<K, Long> productionSeeds;
        final Set<K> external;
        final boolean preserve, force, preview;
        private Set<K> purchases;
        final GraphMode mode;
        final PlanningBudget budget;

        final PlanStep witness;
        final Deque<PlanStep> collecting = new ArrayDeque<>();
        final Set<PlanStep> collected = Collections.newSetFromMap(new IdentityHashMap<>());
        final Map<String, GraphRecipe<K>> used = new LinkedHashMap<>();
        final SeedLoops<K> loops = new SeedLoops<>();
        private Set<String> dormant;
        final Map<K, Long> seeds = new LinkedHashMap<>();
        final Map<K, BigInteger> initial = new LinkedHashMap<>();
        boolean initialBeyondLong;
        final Map<K, BigInteger> missing = new LinkedHashMap<>();
        SummaryComputation<K> computation;
        SequenceSummary<K> summary;
        CountProgramSummaries<K> sharedSummaries;
        Iterator<K> keys;
        private boolean checkStartup;
        private boolean intermediateDeficit;

        /** A positive answer refers to the exact word and original billing
         * inputs checked by this assembly. A loan or a changed stock view
         * still needs normalization and replay by its owner. */
        boolean terminalDeficits() { return !intermediateDeficit; }

        // Only this path tracks zero-run bindings during collection.
        boolean allBindingsUsed() {
            return mode == GraphMode.FULL && preserve && (dormant == null || dormant.isEmpty());
        }

        boolean checkedBill(GraphPlan<K> bill, GraphCompiler<K> source, Map<K, Long> opening, Set<K> emitted) {
            return plan == bill && PlanRetention.preview(plan) && stock == opening &&
                    external == emitted && startupRecipes == (source.mode() == GraphMode.FULL ?
                    source.verificationCatalog() : source.catalog());
        }
        int stage;
        GraphPlan<K> plan;
        GraphPlan<K> proposed;
        PlanVerification<K> verifying;
        ForceCraftProof<K> productionProof;
        SeedStartupGuard<K> startupGuard;
        CapturedStateReturnClosure<K> isolatedWear;
        Collection<GraphRecipe<K>> startupRecipes;
        Set<String> startupExcluded = Set.of();
        Map<K, Long> startupLoans = Map.of();
        long startupBytes;
        private CountSchedule.Fold<K> scheduleFold;
        private long foldBytes;

        Candidate<K> fromSchedule(CountSchedule.Fold<K> fold) {
            if (stage != 0 || scheduleFold != null) throw new IllegalStateException("Assembly already started");
            // Flow pruning and program optimization may change the word.
            if (fold != null && witness == fold.word() && budget.tryReserve(fold.bytes())) {
                scheduleFold = fold;
                foldBytes = fold.bytes();
            }
            return this;
        }

        private void releaseFold() {
            budget.release(foldBytes);
            foldBytes = 0;
            scheduleFold = null;
        }

        @Override
        public void close() {
            if (computation != null) computation.close();
            if (verifying != null) verifying.close();
            verifying = null;
            if (productionProof != null) productionProof.close();
            productionProof = null;
            if (startupGuard != null) startupGuard.close();
            startupGuard = null;
            budget.release(startupBytes); startupBytes = 0;
            releaseFold();
        }

        Candidate(PlanStep witness, Map<String, GraphRecipe<K>> relevant, K target, long amount, Map<K, Long> stock,
                  Map<K, Long> requiredSeeds, Set<K> external, boolean preserve, boolean force, boolean preview,
                  PlanningBudget budget, long started) {
            this(witness, relevant, target, amount, stock, requiredSeeds, external, preserve, force, preview, budget, started, GraphMode.FULL);
        }

        Candidate(PlanStep witness, Map<String, GraphRecipe<K>> relevant, K target, long amount, Map<K, Long> stock,
                  Map<K, Long> requiredSeeds, Set<K> external, boolean preserve, boolean force, boolean preview,
                  PlanningBudget budget, long started, GraphMode mode) {
            try (var costs = budget.trace(PlanningCostTrace.Stage.ASSEMBLE)) {
                this.mode = mode;
                this.witness = PlanFlowPruning.optimize(PlanEGraph.optimize(witness, budget), relevant, budget,
                        target, amount, requiredSeeds, preserve, mode);
                this.relevant = relevant;
                startupRecipes = relevant.values();
                this.target = target;
                this.amount = amount;
                this.stock = stock;
                this.requiredSeeds = Map.copyOf(requiredSeeds);
                productionSeeds = this.requiredSeeds;
                this.external = external;
                this.preserve = preserve;
                this.force = force;
                this.preview = preview;
                this.budget = budget;
                this.started = started;
                collecting.push(this.witness);
                seeds.putAll(requiredSeeds);
            }
        }

        boolean step() {
            try (var costs = budget.trace(PlanningCostTrace.Stage.ASSEMBLE)) {
                return stepMeasured();
            }
        }

        /**
         * A terminal-boundary search treats the allowed purchases as
         * available. Assembly still charges those keys against the actual
         * inventory and uses the original production and seed contract.
         */
        Candidate<K> countContract(GraphCompiler<K> compiler, Set<String> excluded,
                                   Map<K, Long> originalSeeds, Set<K> terminals) {
            startupCatalog(mode == GraphMode.FULL ? compiler.verificationCatalog() : compiler.catalog(), excluded);
            productionContract(originalSeeds);
            purchases = preview ? terminals : null;
            return this;
        }

        // The forced, gross-output case has already completed both the
        // physical replay and production proof on this very plan. A normal
        // assembly (including one with sufficient net output) still needs
        // its first physical replay. Never transfer this receipt to a copy,
        // another stock view or a funded preview.
        PlanVerification<K> pendingReplay() {
            if (preview || plan == null || plan != proposed)
                throw new IllegalStateException("Replay requires this assembly's funded plan");
            return stage == 6 ? null : new PlanVerification<>(plan, budget, this);
        }

        long witnessBytes() {
            if (plan == null) throw new IllegalStateException("No completed witness");
            return 1024L + 192L * collected.size() + (plan.knownPatternTimes() == null ? 160L : 416L) * plan.recipes().size() +
                    320L * (plan.initialExact().size() + plan.missingExact().size() + plan.seeds().size());
        }

        Candidate<K> startupCatalog(Collection<GraphRecipe<K>> available, Set<String> excluded) {
            if (stage != 0) throw new IllegalStateException("Candidate assembly already started");
            startupRecipes = available; startupExcluded = excluded;
            checkStartup = true; // This catalog may contain producers outside the word.
            return this;
        }

        // If the selected recipes cover the startup catalog, their physical
        // outputs include every net producer. The startup relaxation has
        // no roots unless delivery spends one of those keys.
        private boolean startupRoot(K key) {
            return loops.produces(key) && !external.contains(key) &&
                    SeedStartupGuard.spendsAfterDelivery(summary, key, target, amount);
        }

        /** Extra retention goals may help construct a word, but must not make
         * otherwise unnecessary target turnover a forced-production proof. */
        Candidate<K> productionContract(Map<K, Long> originalSeeds) {
            if (stage != 0) throw new IllegalStateException("Candidate assembly already started");
            productionSeeds = Map.copyOf(originalSeeds);
            return this;
        }

        private boolean stepMeasured() {
            budget.check();
            if (stage == 0) {
                if (!collecting.isEmpty()) {
                    PlanStep step = collecting.pop();
                    if (!collected.add(step)) return false;
                    if (step instanceof PlanStep.Repeat repeat) {
                        if (repeat.times() > 0) collecting.push(repeat.body());
                        return false;
                    }
                    if (step instanceof PlanStep.Sequence sequence) {
                        for (int i = sequence.children().size() - 1; i >= 0; i--) {
                            budget.check();
                            collecting.push(sequence.children().get(i));
                        }
                        return false;
                    }
                    var batch = (PlanStep.Batch) step;
                    String id = batch.recipe();
                    GraphRecipe<K> recipe = relevant.get(id);
                    boolean first = used.putIfAbsent(id, recipe) == null;
                    if (first && scheduleFold != null && scheduleFold.bindings().get(id) != recipe) releaseFold();
                    if (preserve && mode == GraphMode.FULL) {
                        // A zero-run opcode still names a binding but adds
                        // no edge until a live occurrence uses that recipe.
                        if (batch.runs() > 0) {
                            if (first || dormant != null && dormant.remove(id)) loops.include(recipe);
                        } else if (first) {
                            if (dormant == null) dormant = new HashSet<>();
                            dormant.add(id);
                        }
                    }
                } else {
                    if (scheduleFold != null && scheduleFold.bindings().size() != used.size()) releaseFold();
                    if (scheduleFold != null) summary = scheduleFold.summary();
                    else if (sharedSummaries != null) summary = sharedSummaries.get(witness);
                    if (summary == null) {
                        // Cache counts only while folding the final word. A
                        // nested word stays on the ordinary counting path.
                        long bytes = 256L * used.size();
                        boolean batches = !preview &&
                                witness instanceof PlanStep.Sequence && budget.tryReserve(bytes);
                        if (batches) foldBytes = bytes;
                        computation = new SummaryComputation<>(witness, used, budget, batches);
                    }
                    stage = 1;
                }
            } else if (stage == 1) {
                if (summary == null) {
                    if (!computation.step()) return false;
                    summary = computation.result();
                    if (sharedSummaries != null) sharedSummaries.put(witness, summary);
                }
                // A productive startup may consume an initial target seed.
                // Requiring the entire order as NET gain would discard valid
                // integer schedules after the count model already found them.
                // Admit positive-gain candidates to the same final production
                // proof as regional plans; gross turnover alone is insufficient.
                if (force && summary.delta(target).signum() <= 0) return true;
                if (preserve && mode == GraphMode.FULL)
                    checkStartup |= used.size() != relevant.size() || startupRoot(target);
                keys = summary.required().keySet().iterator();
                stage = 2;
            } else if (stage == 2) {
                if (!preserve || mode == GraphMode.ACYCLIC) {
                    stage = 3;
                    return false;
                }
                if (loops.pending() != null) {
                    K key = loops.pending();
                    if (loops.advance(budget)) {
                        // A batched loan may not fit the ledger. Decline
                        // this order only, never truncate the obligation.
                        if (summary.required(key).compareTo(ExactAmounts.LONG_MAX) > 0) {
                            budget.note("allocation_seed", "candidate_declined; reason=seed_capacity");
                            return true;
                        }
                        seeds.merge(key, CheckedAmounts.amount(summary.required(key)), Math::max);
                    }
                } else if (keys.hasNext()) {
                    K key = keys.next();
                    if (!checkStartup) checkStartup = startupRoot(key);
                    if (summary.required(key).signum() > 0 && summary.delta(key).signum() >= 0) loops.begin(key);
                } else {
                    if (!checkStartup) { stage = 3; return false; }
                    startupGuard = new SeedStartupGuard<>(startupRecipes, startupExcluded, summary, stock, seeds, external, target, amount, budget);
                    startupGuard.isolatedWear(isolatedWear);
                    stage = 7;
                }
            } else if (stage == 3) {
                keys = PlanAssembly.fundingKeys(summary, target, seeds);
                stage = 4;
            } else if (stage == 4) {
                if (keys.hasNext()) {
                    K key = keys.next();
                    BigInteger goal = BigInteger.valueOf(seeds.getOrDefault(key, 0L));
                    if (key.equals(target)) goal = goal.add(BigInteger.valueOf(amount));
                    BigInteger required = summary.required(key).max(goal.subtract(summary.delta(key)));
                    if (!external.contains(key) && required.compareTo(PlanningInventory.exactAmount(stock, key)) > 0) {
                        if (!preview || purchases != null && !purchases.contains(key)) return true;
                        if (!(startupRecipes instanceof GraphRecipeCatalog<?> catalog) ||
                                !catalog.producerIndexAvailable() || catalog.hasProducer(key)) intermediateDeficit = true;
                        missing.put(key, required.subtract(PlanningInventory.exactAmount(stock, key)));
                    }
                    if (required.signum() > 0) {
                        initialBeyondLong |= required.bitLength() > Long.SIZE - 1;
                        initial.put(key, required);
                    }
                } else {
                    proposed = new GraphPlan<>(target, amount, preserve, witness, used, initial, seeds, missing,
                            missing.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : GraphPlan.Result.MISSING_INPUT,
                            budget.nodes(), System.nanoTime() - started);
                    if (scheduleFold != null && scheduleFold.counts() != null) proposed.retainCounts(scheduleFold.counts());
                else if (computation != null) proposed.retainBatches(computation, used);
                    if (force && summary.delta(target).compareTo(BigInteger.valueOf(amount)) < 0) {
                        // Replay this exact word with its deficits funded. The
                        // resulting receipt applies to the bill, never to the
                        // original stock unless the order is already funded.
                        verifying = proposed.feasible() ? new PlanVerification<>(proposed, budget, this) :
                                PlanVerification.folded(proposed.fundedForVerification(), budget, witness, summary);
                        stage = 5;
                        return false;
                    }
                    proposed.retainNetAssembly(this);
                    plan = proposed;
                    return true;
                }
            } else if (stage == 5) {
                if (!verifying.step()) return false;
                if (productionProof == null) productionProof = new ForceCraftProof<>(proposed, verifying, productionSeeds, budget);
                if (!productionProof.step()) return false;
                if (productionProof.proved()) plan = proposed;
                close();
                stage = 6;
                return true;
            } else if (stage == 6) {
                return true;
            } else if (stage == 7) {
                if (!startupGuard.step()) return false;
                long bytes = 96L * startupGuard.lost().size();
                budget.reserve(bytes); startupBytes = bytes;
                startupLoans = new LinkedHashMap<>(startupGuard.lost());
                startupGuard.lost().forEach((key, value) -> seeds.merge(key, value, Math::max));
                startupGuard.close();
                startupGuard = null;
                stage = 3;
            }
            return false;
        }
    }
}
