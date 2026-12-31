// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Goal-aware reduction of a completed refill word, within its original supply envelope.
 * Walking right to left leaves the original prefix fixed. At each boundary its
 * inventory C funds the already shortened suffix. For a unit with net delta d,
 * each positive d imposes n >= ceil((suffixNeed - C) / d). Reducing the old count
 * to their maximum cannot worsen a nonpositive-d resource's prefix requirement.
 * Exact backward requirements then replace that suffix's need. This induction
 * preserves executability without requiring all unrequested final coproducts.
 */
final class RefillWordPruning<K> implements AutoCloseable {
    private enum Phase { RECIPES, STRUCTURE, CONSUMED, PRODUCED, ORIGINAL, INITIAL, FINAL, GOALS, NEXT, UNWRAP, SUMMARY, SUPPORT, APPLY, STEPS, DEFICITS, VERIFY, BLOCKS, NORMAL_FORMS, SPANS, BLOCK_PRUNE, PERIODS, PERIOD_PRUNE, DONE }
    private final GraphPlan<K> original;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final boolean forceCraft, ignoreTargetStock;
    private final PlanningBudget budget;
    private Collection<GraphRecipe<K>> startupRecipes;
    private Set<String> startupExcluded = Set.of();
    private GraphMode graphMode = GraphMode.FULL;
    private final Map<K, BigInteger> inventory = new LinkedHashMap<>(), required = new ReceiptAmounts<>(), missing = new ReceiptAmounts<>();
    private final List<PlanStep> reversed = new ArrayList<>(), steps = new ArrayList<>();
    private final Deque<Cursor> stack = new ArrayDeque<>();
    private Iterator<GraphRecipe<K>> recipes;
    private Iterator<Map.Entry<K, BigInteger>> entries;
    private Iterator<Map.Entry<K, Long>> seeds;
    private Deque<Iterator<PlanStep>> structure;
    private Set<K> consumed;
    private Iterator<K> ports;
    private GraphRecipe<K> inspecting;
    private GraphRecipe<K> unitRecipe;
    private boolean unitOutputs;
    private PlanVerification<K> verification;
    private SeedStartupGuard<K> startup;
    private SummaryComputation<K> computation;
    private RefillWordBlocks blocks;
    private RefillWordNormalForms normalForms;
    private RefillWordSpans spans;
    private RefillWordPruning<K> blockPruning;
    private RefillUnitPeriods periods;
    private RefillWordPruning<K> periodPruning;
    private GraphPlan<K> factored;
    private PlanStep roundedUnit;
    private boolean trackRounding, unitRounded;
    private SequenceSummary<K> summary, unitSummary;
    private PlanStep lastUnit;
    private SequenceSummary<K> lastUnitSummary;
    private boolean reuseUnit;
    private long lastUnitBytes;
    private GraphPlan<K> candidate, result;
    private GraphPlan<K> regrouped;
    private PlanStep atom, unit;
    private BigInteger oldRuns, runs, targetCredit = BigInteger.ZERO, tailTarget = BigInteger.ZERO;
    private boolean feedback, changed, allocated;
    private boolean allowBlocks = true, inheritedStructure;
    private Phase phase = Phase.RECIPES;
    private int reverseIndex, opaqueAtoms;
    private long memory, summaryBytes, unitBytes, structureBytes;

    RefillWordPruning(GraphPlan<K> original, Map<K, Long> stock, Set<K> external, boolean forceCraft,
                      boolean ignoreTargetStock, PlanningBudget budget) {
        this(original, stock, external, forceCraft, ignoreTargetStock, budget, null);
    }

    /** A completed verifier of this exact word/binding/initial tuple owns and
     * charges a borrowed summary until this pass closes. No cross-request reuse. */
    RefillWordPruning(GraphPlan<K> original, Map<K, Long> stock, Set<K> external, boolean forceCraft,
                      boolean ignoreTargetStock, PlanningBudget budget, SequenceSummary<K> verified) {
        this.original = original; this.result = original; this.stock = stock; this.external = external;
        this.forceCraft = forceCraft; this.ignoreTargetStock = ignoreTargetStock; this.budget = budget;
        summary = verified;
        recipes = original.recipes().values().iterator();
        startupRecipes = original.recipes().values();
    }

    RefillWordPruning<K> startupCatalog(Collection<GraphRecipe<K>> available, Set<String> excluded) {
        if (allocated || phase != Phase.RECIPES) throw new IllegalStateException("Refill pruning already started");
        startupRecipes = available; startupExcluded = excluded;
        return this;
    }

    RefillWordPruning<K> graphMode(GraphMode mode) {
        if (allocated) throw new IllegalStateException("Refill pruning already started");
        graphMode = Objects.requireNonNull(mode); return this;
    }

    boolean step() {
        if (phase == Phase.DONE) return true;
        String failure = budget.failureDetail();
        try {
            budget.checkpoint();
            if (!allocated) { reserve(256); allocated = true; }
            if (phase == Phase.ORIGINAL) {
                if (!verification.step()) return false;
                summary = verification.summary(); verification.close(); verification = null;
                summaryBytes = retain(summary);
                return beginOriginal();
            }
            if (phase == Phase.SUMMARY) {
                if (!computation.step()) return false;
                unitSummary = computation.result(); computation.close(); computation = null;
                unitBytes = retain(unitSummary);
                if (reuseUnit) {
                    lastUnit = unit; lastUnitSummary = unitSummary;
                    lastUnitBytes = unitBytes; unitBytes = 0;
                }
                startUnit(); return false;
            }
            if (phase == Phase.VERIFY) {
                if (startup == null && !verification.step()) return false;
                if (forceCraft && verification.verifiedDelta(original.target()).compareTo(targetCredit) < 0) return finish();
                if (candidate.preserveSeeds() && graphMode == GraphMode.FULL) {
                    if (startup == null) {
                        startup = new SeedStartupGuard<>(startupRecipes, startupExcluded, verification.summary(),
                                stock, candidate.seeds(), external, candidate.target(), candidate.amount(), budget);
                        return false;
                    }
                    if (!startup.step()) return false;
                    boolean lost = !startup.lost().isEmpty();
                    startup.close(); startup = null;
                    // A redundant delivery coproduct can still be the last
                    // restart token. Keep the verified original word when a
                    // count reduction would erase that startup capability.
                    if (lost) return finish();
                }
                if (verification.verifiedDelta(original.target()).compareTo(BigInteger.valueOf(original.amount())) >= 0)
                    candidate.markNetProductionVerified();
                return complete(true);
            }
            if (phase == Phase.BLOCKS) {
                if (!blocks.step()) return false;
                if (blocks.result() != null) return pruneBlocks(blocks.result());
                return trySpans();
            }
            if (phase == Phase.NORMAL_FORMS) {
                if (!normalForms.step()) return false;
                return startBlocks();
            }
            if (phase == Phase.SPANS) {
                if (!spans.step()) return false;
                return spans.result() == null ? finish() : pruneBlocks(spans.result());
            }
            if (phase == Phase.BLOCK_PRUNE) {
                if (!blockPruning.step()) return false;
                if (blockPruning.result() != regrouped) {
                    result = blockPruning.result();
                    if (blockPruning.roundedUnit == null) return finish();
                    periods = new RefillUnitPeriods(blockPruning.reversed, blockPruning.roundedUnit, budget);
                    phase = Phase.PERIODS; return false;
                }
                blockPruning.close(); blockPruning = null; regrouped = null;
                if (spans != null) return finish();
                if (blocks.widen()) { phase = Phase.BLOCKS; return false; }
                return trySpans();
            }
            if (phase == Phase.PERIODS) {
                if (!periods.step()) return false;
                if (periods.result() == null) return finish();
                // The accepted child and its verifier remain owned throughout.
                // Factoring proves the same complete dispatch trace, so its
                // checked fold is valid under this exact supply/binding tuple.
                factored = GraphPlan.ownedRefill(result, periods.result(), result.recipes(), result.initialExact(), result.missingExact(), result.result(), budget.nodes());
                periodPruning = new RefillWordPruning<>(factored, stock, external, forceCraft, ignoreTargetStock, budget,
                        blockPruning.verification.summary())
                        .startupCatalog(startupRecipes, startupExcluded).graphMode(graphMode);
                periodPruning.allowBlocks = false; periodPruning.inheritedStructure = true;
                periodPruning.reuseUnit = true;
                phase = Phase.PERIOD_PRUNE; return false;
            }
            if (phase == Phase.PERIOD_PRUNE) {
                if (!periodPruning.step()) return false;
                if (periodPruning.result() != factored) result = periodPruning.result();
                return finish();
            }
            do {
                budget.check();
                if (advance()) return true;
                if (phase == Phase.ORIGINAL || phase == Phase.SUMMARY || phase == Phase.VERIFY || phase == Phase.BLOCKS || phase == Phase.NORMAL_FORMS || phase == Phase.SPANS) return false;
            } while (budget.continueTurn());
            return false;
        } catch (PlanningBudget.Exhausted limit) {
            if (limit.limit() != PlanningBudget.Limit.MEMORY_LIMIT) throw limit;
            budget.failureDetail(failure); return finish();
        }
    }

    private boolean advance() {
        switch (phase) {
            case RECIPES -> {
                if (inheritedStructure) {
                    recipes = null;
                    return startOriginal();
                }
                if (recipes.hasNext()) {
                    var recipe = recipes.next();
                    if (recipe.batchSensitiveInputs()) return finish();
                    feedback |= recipe.hasInputReturns();
                } else {
                    recipes = null;
                    if (feedback) return startOriginal();
                    // A returned startup resource can cross several recipes.
                    // Inspect the actual word, not arbitrary catalog ordering.
                    // Like the flat flow pass, a later output of an already
                    // consumed key is a hint; the exact verifier remains final.
                    structure = new ArrayDeque<>(); consumed = new HashSet<>();
                    pushStructure(List.of(original.steps())); phase = Phase.STRUCTURE;
                }
            }
            case STRUCTURE, CONSUMED, PRODUCED -> {
                if (phase == Phase.CONSUMED) {
                    if (ports.hasNext()) {
                        K key = ports.next();
                        if (!consumed.contains(key)) { reserveStructure(96); consumed.add(key); }
                    } else { ports = inspecting.outputs().keySet().iterator(); phase = Phase.PRODUCED; }
                } else if (phase == Phase.PRODUCED) {
                    if (ports.hasNext()) {
                        if (consumed.contains(ports.next())) return finishStructure(true);
                    } else { ports = null; inspecting = null; phase = Phase.STRUCTURE; }
                } else if (structure.isEmpty()) return finishStructure(false);
                else if (!structure.peek().hasNext()) { structure.pop(); release(64); structureBytes -= 64; }
                else {
                    PlanStep step = structure.peek().next();
                    if (step instanceof PlanStep.Sequence sequence) pushStructure(sequence.children());
                    else if (step instanceof PlanStep.Repeat repeat) {
                        // One structural body visit regardless of its count.
                        // Never enumerate execution occurrences of a huge loop.
                        if (repeat.times() > 0) pushStructure(List.of(repeat.body()));
                    } else if (((PlanStep.Batch) step).runs() > 0) {
                        inspecting = original.recipes().get(((PlanStep.Batch) step).recipe());
                        ports = inspecting.inputs().keySet().iterator(); phase = Phase.CONSUMED;
                    }
                }
            }
            case INITIAL -> {
                if (entries.hasNext()) { var e = entries.next(); put(inventory, e.getKey(), e.getValue()); }
                else { entries = summary.delta().entrySet().iterator(); phase = Phase.FINAL; }
            }
            case FINAL -> {
                if (entries.hasNext()) {
                    var e = entries.next(); put(inventory, e.getKey(), value(inventory, e.getKey()).add(e.getValue()));
                } else {
                    if (!allowBlocks) releaseOriginal();
                    entries = null; seeds = original.seeds().entrySet().iterator(); phase = Phase.GOALS;
                    put(required, original.target(), BigInteger.valueOf(original.amount()));
                }
            }
            case GOALS -> {
                if (seeds.hasNext()) {
                    var e = seeds.next(); put(required, e.getKey(), value(required, e.getKey()).add(BigInteger.valueOf(e.getValue())));
                } else { seeds = null; push(List.of(original.steps())); phase = Phase.NEXT; }
            }
            case NEXT -> {
                if (stack.isEmpty()) {
                    if (!changed) return complete(false);
                    releaseOriginal();
                    reverseIndex = reversed.size(); phase = Phase.STEPS;
                } else if (stack.peek().index == 0) { stack.pop(); release(64); }
                else {
                    atom = stack.peek().previous();
                    // Reading the final child also closes this cursor. This
                    // does not skip any hierarchy or recipe visit; it only
                    // avoids a separate charged visit to an exhausted cursor.
                    if (stack.peek().index == 0) { stack.pop(); release(64); }
                    if (atom instanceof PlanStep.Sequence sequence) push(sequence.children());
                    else if (atom instanceof PlanStep.Batch batch) {
                        if (batch.runs() == 0) break;
                        oldRuns = BigInteger.valueOf(batch.runs());
                        unit = batch.runs() == 1 ? atom : new PlanStep.Batch(batch.recipe(), 1);
                        unitRecipe = original.recipes().get(batch.recipe()); startUnit();
                    }
                    else { unit = atom; oldRuns = BigInteger.ONE; phase = Phase.UNWRAP; }
                }
            }
            case UNWRAP -> {
                if (oldRuns.signum() == 0) { phase = Phase.NEXT; break; }
                if (unit instanceof PlanStep.Repeat repeat) { oldRuns = oldRuns.multiply(BigInteger.valueOf(repeat.times())); unit = repeat.body(); }
                else if (unit instanceof PlanStep.Sequence sequence && sequence.children().size() == 1) unit = sequence.children().get(0);
                else {
                    if (unit instanceof PlanStep.Batch batch) {
                        oldRuns = oldRuns.multiply(BigInteger.valueOf(batch.runs())); unit = new PlanStep.Batch(batch.recipe(), 1);
                    }
                    if (oldRuns.signum() == 0) { phase = Phase.NEXT; break; }
                    if (unit instanceof PlanStep.Batch batch) {
                        // A one-firing recipe already owns the exact immutable
                        // ports. Stream them instead of rebuilding three summary
                        // maps for every occurrence; no retained cache is needed.
                        unitRecipe = original.recipes().get(batch.recipe());
                        startUnit();
                    } else {
                        // Composite repeat bodies stay opaque: never unroll or
                        // reorder their internal execution into independent batches.
                        if (reuseUnit && unit == lastUnit) {
                            unitSummary = lastUnitSummary; startUnit();
                        } else {
                            release(lastUnitBytes); lastUnitBytes = 0; lastUnit = null; lastUnitSummary = null;
                            computation = SummaryComputation.borrowed(unit, original.recipes(), budget); phase = Phase.SUMMARY;
                        }
                    }
                }
            }
            case SUPPORT -> {
                if (!visitUnit(false)) {
                    if (runs.compareTo(oldRuns) > 0) return finish();
                    unitKeys(); phase = Phase.APPLY;
                    if (runs.signum() == 0 || !visitUnit(true)) emit();
                }
            }
            case APPLY -> {
                if (runs.signum() == 0 || !visitUnit(true)) {
                    emit();
                } else if (unitKeysFinished()) emit();
            }
            case STEPS -> {
                if (reverseIndex > 0) { reserve(16); steps.add(reversed.get(--reverseIndex)); }
                else { entries = required.entrySet().iterator(); phase = Phase.DEFICITS; }
            }
            case DEFICITS -> {
                if (entries.hasNext()) {
                    var e = entries.next(); K key = e.getKey(); BigInteger need = e.getValue();
                    if (need.compareTo(original.initialExact().getOrDefault(key, BigInteger.ZERO)) > 0) return finish();
                    BigInteger have = ignoreTargetStock && key.equals(original.target()) ? BigInteger.ZERO : PlanningInventory.exactAmount(stock, key);
                    BigInteger deficit = external.contains(key) ? BigInteger.ZERO : need.subtract(have).max(BigInteger.ZERO);
                    if (deficit.compareTo(original.missingExact().getOrDefault(key, BigInteger.ZERO)) > 0) return finish();
                    if (deficit.signum() > 0) put(missing, key, deficit);
                } else {
                    entries = null;
                    candidate = GraphPlan.ownedRefill(original, FrozenPlanSteps.owned(steps), original.recipes(), required, missing,
                            missing.isEmpty() ? GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL : original.result(), budget.nodes());
                    verification = verify(candidate); phase = Phase.VERIFY;
                }
            }
            default -> throw new IllegalStateException("Unexpected refill pruning phase " + phase);
        }
        return false;
    }

    private void startUnit() { unitKeys(); runs = BigInteger.ZERO; unitRounded = false; phase = Phase.SUPPORT; }
    private void emit() {
        changed |= !runs.equals(oldRuns);
        var delta = unitDelta(original.target());
        if (delta.signum() != 0) tailTarget = tailTarget.add(delta.multiply(runs));
        if (runs.signum() > 0) {
            reserve(64);
            var kept = runs.equals(oldRuns) ? atom : PlanStep.repeat(unit, runs);
            reversed.add(kept);
            if (unitRounded && roundedUnit == null) roundedUnit = kept;
            if (!(atom instanceof PlanStep.Batch)) opaqueAtoms++;
        }
        entries = null; ports = null;
        atom = null; unit = null; unitSummary = null; unitRecipe = null; phase = Phase.NEXT;
        release(unitBytes); unitBytes = 0;
    }
    private void unitKeys() {
        if (unitRecipe == null) entries = unitSummary.delta().entrySet().iterator();
        else { ports = unitRecipe.inputs().keySet().iterator(); unitOutputs = false; }
    }
    private boolean unitKeysFinished() {
        if (unitRecipe == null) return !entries.hasNext();
        if (!ports.hasNext() && !unitOutputs) {
            ports = unitRecipe.outputs().keySet().iterator(); unitOutputs = true;
        }
        return unitOutputs && !ports.hasNext();
    }
    private BigInteger unitDelta(K key) {
        // Both ports are nonnegative longs, so their difference fits in long.
        return unitRecipe == null ? unitSummary.delta(key) : BigInteger.valueOf(
                unitRecipe.outputs().getOrDefault(key, 0L) - unitRecipe.inputs().getOrDefault(key, 0L));
    }
    /** One port per charged cursor visit, including duplicate returned outputs. */
    private boolean visitUnit(boolean applying) {
        K key; BigInteger delta;
        if (unitRecipe == null) {
            if (!entries.hasNext()) return false;
            var e = entries.next(); key = e.getKey(); delta = e.getValue();
        } else {
            if (!ports.hasNext()) {
                if (unitOutputs) return false;
                ports = unitRecipe.outputs().keySet().iterator(); unitOutputs = true;
                if (!ports.hasNext()) return false;
            }
            key = ports.next();
            if (unitOutputs && unitRecipe.inputs().containsKey(key)) return true;
            delta = unitDelta(key);
        }
        if (applying) {
            BigInteger need = unitRecipe == null ? unitSummary.required(key) : BigInteger.valueOf(unitRecipe.inputs().getOrDefault(key, 0L));
            BigInteger first = need.add(delta.negate().max(BigInteger.ZERO).multiply(runs.subtract(BigInteger.ONE)));
            put(required, key, first.max(value(required, key).subtract(delta.multiply(runs))));
        } else {
            BigInteger before = value(inventory, key).subtract(delta.multiply(oldRuns));
            put(inventory, key, before);
            if (delta.signum() > 0) {
                supportRuns(value(required, key).subtract(before), delta);
                if (forceCraft && key.equals(original.target())) {
                    BigInteger prefix = before.subtract(original.initialExact().getOrDefault(key, BigInteger.ZERO));
                    supportRuns(targetCredit.subtract(prefix).subtract(tailTarget), delta);
                }
            }
        }
        return true;
    }

    private void supportRuns(BigInteger gap, BigInteger gain) {
        var bound = ceil(gap, gain);
        if (trackRounding && unitRecipe == null) {
            int comparison = bound.compareTo(runs);
            if (comparison >= 0) {
                boolean rounded = gap.signum() > 0 && gain.multiply(bound).compareTo(gap) > 0;
                unitRounded = comparison > 0 ? rounded : unitRounded && rounded;
            }
        }
        runs = runs.max(bound);
    }

    private boolean startOriginal() {
        if (summary != null) return beginOriginal();
        verification = verify(original); phase = Phase.ORIGINAL; return false;
    }
    private void reserveStructure(long bytes) { reserve(bytes); structureBytes += bytes; }
    private void pushStructure(List<PlanStep> children) { reserveStructure(64); structure.push(children.iterator()); }
    private boolean finishStructure(boolean found) {
        // Drop private scratch without an unbounded clear loop. No published
        // plan or borrowed summary can reference these traversal containers.
        structure = null; consumed = null; ports = null; inspecting = null;
        release(structureBytes); structureBytes = 0;
        return found ? startOriginal() : finish();
    }

    private boolean beginOriginal() {
        if (forceCraft) {
            targetCredit = summary.delta(original.target());
            // Some indivisible forced plans need a separate count proof.
            // Preserve those unchanged, rather than weakening its premise.
            if (targetCredit.compareTo(BigInteger.valueOf(original.amount())) < 0) return finish();
        }
        entries = original.initialExact().entrySet().iterator(); phase = Phase.INITIAL; return false;
    }

    private static BigInteger ceil(BigInteger gap, BigInteger gain) { return CheckedAmounts.ceilDiv(gap.max(BigInteger.ZERO), gain); }
    private BigInteger value(Map<K, BigInteger> map, K key) { return map.getOrDefault(key, BigInteger.ZERO); }
    private void put(Map<K, BigInteger> map, K key, BigInteger value) {
        if (value.signum() == 0) { if (map.remove(key) != null) release(128); return; }
        if (!map.containsKey(key)) reserve(128);
        map.put(key, value);
    }
    private long retain(SequenceSummary<K> value) {
        long bytes = 128L * ((long) value.delta().size() + value.required().size() + value.peak().size());
        reserve(bytes); return bytes;
    }
    private PlanVerification<K> verify(GraphPlan<K> plan) {
        var funded = GraphPlan.ownedRefill(plan, plan.steps(), plan.recipes(), plan.initialExact(), Map.of(),
                GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL, budget.nodes());
        return lastUnitSummary == null ? PlanVerification.refill(funded, budget) :
                PlanVerification.refillFolded(funded, budget, lastUnit, lastUnitSummary);
    }
    private void push(List<PlanStep> children) { reserve(64); stack.push(new Cursor(children)); }
    private static final class Cursor {
        final List<PlanStep> children;
        int index;
        Cursor(List<PlanStep> children) { this.children = children; index = children.size(); }
        PlanStep previous() { return children.get(--index); }
    }
    private void releaseOriginal() {
        summary = null; release(summaryBytes); summaryBytes = 0;
    }
    private boolean complete(boolean accept) {
        if (accept) result = candidate;
        if (!allowBlocks || reversed.size() < 4) return finish();
        // Intern exact dispatch identities once, including equal opaque bodies
        // and harmless wrappers. Flat batches already have value equality.
        if (opaqueAtoms > 0) {
            normalForms = new RefillWordNormalForms(reversed, budget);
            phase = Phase.NORMAL_FORMS; return false;
        }
        return startBlocks();
    }
    private boolean startBlocks() {
        var word = normalForms == null || normalForms.result() == null ? reversed : normalForms.result();
        if (word.size() < 4) return finish();
        blocks = new RefillWordBlocks(word, budget, 2);
        phase = Phase.BLOCKS; return false;
    }
    private boolean trySpans() {
        if (!blocks.hasSpans()) return finish();
        // The same index also identifies nonoverlapping copies around gaps.
        // Their relative positions stay fixed until the exact suffix walk.
        spans = new RefillWordSpans(blocks, budget);
        phase = Phase.SPANS; return false;
    }
    private boolean pruneBlocks(PlanStep word) {
        regrouped = GraphPlan.ownedRefill(result, word, result.recipes(), result.initialExact(), result.missingExact(),
                result.result(), budget.nodes());
        // Exact grouping preserves every batch boundary and its order. The
        // owning verifier stays charged until this child closes.
        var known = verification != null && result == candidate ? verification.summary() : summary;
        blockPruning = new RefillWordPruning<>(regrouped, stock, external, forceCraft, ignoreTargetStock, budget,
                known).startupCatalog(startupRecipes, startupExcluded).graphMode(graphMode);
        // This parent already checked every recipe for batch-sensitive inputs
        // and admitted this unchanged execution trace. Only grouping differs;
        // a repeated binding/feedback scan adds no information. The child still
        // verifies all resulting supplies, force credit, delivery and seeds.
        blockPruning.inheritedStructure = true;
        // A newly exposed pair shares its immutable body. Retain just its last
        // computed fold across intervening flat steps, in this binding/pass.
        // It replaces the normal unit lease, has no preparation quota, and is
        // evicted before folding a different body. Existing passes stay first.
        blockPruning.reuseUnit = normalForms != null || spans != null;
        // A rounded requirement can hide a smaller dispatch period inside
        // an opaque unit. Factoring is admitted by exact trace equality.
        blockPruning.trackRounding = opaqueAtoms > 0;
        blockPruning.allowBlocks = false; phase = Phase.BLOCK_PRUNE; return false;
    }
    private boolean finish() {
        phase = Phase.DONE;
        budget.note("refill_word", (result != original ? "pruned" : "retained_original"));
        return true;
    }
    GraphPlan<K> result() { return result; }
    private void reserve(long bytes) {
        budget.reserve(bytes); memory += bytes;
    }
    private void release(long bytes) { budget.release(bytes); memory -= bytes; }
    @Override public void close() {
        if (startup != null) { startup.close(); startup = null; }
        if (periodPruning != null) { periodPruning.close(); periodPruning = null; }
        if (periods != null) { periods.close(); periods = null; }
        if (blockPruning != null) { blockPruning.close(); blockPruning = null; }
        if (spans != null) { spans.close(); spans = null; }
        if (blocks != null) { blocks.close(); blocks = null; }
        if (normalForms != null) { normalForms.close(); normalForms = null; }
        summary = null;
        lastUnit = null; lastUnitSummary = null; lastUnitBytes = 0;
        if (verification != null) { verification.close(); verification = null; }
        if (computation != null) { computation.close(); computation = null; }
        entries = null; seeds = null; recipes = null;
        structure = null; consumed = null; ports = null; inspecting = null; unitRecipe = null;
        budget.release(memory); memory = 0;
    }
}
