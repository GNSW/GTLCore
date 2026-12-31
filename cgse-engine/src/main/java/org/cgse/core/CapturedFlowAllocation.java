// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Positive-only cross-pattern flow proposal. Recipe counts and integral slot
 * choices share physical resource rows, including candidate-specific returns.
 * Net balance does NOT establish executable startup or seed preservation.
 * Only restored variants leave this view; the ordinary planner validates them.
 */
final class CapturedFlowAllocation<K> implements AutoCloseable {

    // Counts always include every repetition. A positive width starts a
    // word of unit firings to repeat in order instead of batching by row.
    record Variant(int entry, BigInteger ordinal, BigInteger firings, int width) {
        Variant(int entry, BigInteger ordinal, BigInteger firings) { this(entry, ordinal, firings, 0); }
    }

    private final List<CapturedCatalog.Entry<K>> entries;
    private final Map<K, List<Integer>> producers;
    private final Map<K, Long> stock, seeds;
    private final Map<K, BigInteger> refillCaps;
    private final Set<K> external;
    private final K target;
    private final long amount;
    private final boolean force;
    private final PlanningBudget budget;
    private final Set<K> requested = new HashSet<>();
    private final Set<Integer> seen = new HashSet<>();
    private final ArrayDeque<Integer> pending = new ArrayDeque<>();
    private final List<Pattern> patterns = new ArrayList<>();
    private final List<ExactLinearProgram.Constraint> rows = new ArrayList<>();
    private final Map<K, Map<Integer, BigInteger>> resources = new LinkedHashMap<>();
    private final List<Variant> results = new ArrayList<>();
    // The symbolic SEARCH window below is shared with the projection.
    // Building these rows is local, including across parked intervals.
    private final PlanningBudget.Meter buildCost = new PlanningBudget.Meter();
    private final long buildLimit;
    private long buildAllowance;
    private int entry = -1, slot, candidate, output, variables, restoring;
    private Pattern building;
    private boolean validated, built, done;
    // Exclude direct physical back edges before creating choice variables.
    // Cross-recipe directions are checked on the selected support.
    private Set<K> physicalOutputs = Set.of();
    private boolean[] filtered;
    private Iterator<Map.Entry<K, Map<Integer, BigInteger>>> resourceRows;
    private CountLcg search;
    private boolean countExitPending;

    private boolean hasCountTurn() { return search != null || countExitPending; }
    private BigInteger[] counts;
    private CapturedRecipeDomain<K>.Encoder domain;
    private CapturedAllocationRecovery<K> recovery;
    private long memory;
    private final Map<GroupKey<K>, Group> terminalGroups;
    private Iterator<Group> groupRows;
    private int folded, pooled;
    private CapturedFlowSupport<K> support;
    private boolean supported;
    private final List<CountConflict> guards = new ArrayList<>();
    private final List<FirstUse<K>> firstUses = new ArrayList<>();
    private int nextUse;
    private CapturedSlotMatching<K> separated;
    private int choiceTerms;
    private long solveStart, solveAllowance;
    private PlanningBudget.Meter localSearch;
    private boolean sharedWindow, boundsReserved, relaxFirst;
    private boolean matching, bindingHints;
    private boolean terminalPreview;
    private GraphMode mode;
    private boolean previews, supplying;
    private boolean approximateDispatch, stockInfeasible, countAdmissionLimited;
    private boolean producedChoice, poolsChecked, pooledModel;
    private long rowTerms;
    private CapturedPoolBounds<K> pools;
    private CapturedStockFrontier<K> frontier;
    private boolean frontierTried;
    private Map<K, Long> units = Map.of();
    private List<Integer> reversible = List.of();
    private CapturedFlowAllocation<K> supplied;
    private final Map<K, Integer> supplies = new LinkedHashMap<>();
    private final Map<K, BigInteger> gaps = new LinkedHashMap<>();
    private Map<K, BigInteger> advance = Map.of();
    private BigInteger[] provisional;
    private Set<K> projected;
    // A zero-credit improvement may still fail to start. Retain the
    // earlier count ceiling for a physical retry, never as a verified bill.
    private Map<K, BigInteger> earlierCredit = Map.of();
    private boolean retryPreviousBill;
    private int poolRows;
    private CreditFloor floor;
    private record Alternative(int column, BigInteger upper) {}
    private final ArrayDeque<Alternative> alternatives = new ArrayDeque<>();
    private Alternative restricted;
    private int pairing, pairChoices;
    private long variantBytes;
    private boolean sourcePairing, feedbackDeclined, feedbackChecked, narrowed;
    private Map<K, Integer> arrivals;
    private Map<Integer, Long> firstCopies;
    private long arrivalBytes;

    private record FirstUse<K>(K key, int variable, BigInteger input, BigInteger stock) {}

    // Ordered candidates include amount, returns, slot mode and multiplier.
    // LEGACY also depends on the enclosing recipe's mixing contract.
    private record GroupKey<K>(CapturedRecipe.Input<K> input, boolean mixed) {}

    private static final class Group {
        final Map<Integer, Integer> choices = new LinkedHashMap<>();
        final Map<Integer, BigInteger> balance = new LinkedHashMap<>();
        int position;
        BigInteger left = BigInteger.ZERO;
        Iterator<Map.Entry<Integer, Integer>> cursor;
    }

    CapturedFlowAllocation(List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                           K target, long amount, Map<K, Long> stock, Set<K> external,
                           Map<K, Long> seeds, boolean force, PlanningBudget budget) {
        this(entries, producers, target, amount, stock, external, seeds, force, budget, Map.of());
    }

    // The funded snapshot admits otherwise absent terminal choices for discovery.
    // Actual row capacity uses the original stock plus a bounded decision per key.
    CapturedFlowAllocation(List<CapturedCatalog.Entry<K>> entries, Map<K, List<Integer>> producers,
                           K target, long amount, Map<K, Long> stock, Set<K> external,
                           Map<K, Long> seeds, boolean force, PlanningBudget budget, Map<K, BigInteger> refillCaps) {
        this.entries = entries; this.producers = producers; this.target = target; this.amount = amount;
        this.stock = stock; this.external = external; this.seeds = seeds; this.force = force; this.budget = budget;
        this.refillCaps = refillCaps;
        terminalGroups = new LinkedHashMap<>();
        buildLimit = budget.remainingWork() / 4;
        buildAllowance = Math.min(131072, buildLimit);
        try (var building = buildCost.enter(budget)) {
            if (!reserve(1024)) { done = true; return; }
            for (K key : refillCaps.keySet()) {
                int supply = variable();
                if (supply < 0) return;
                term(key, supply, BigInteger.ONE.negate());
            }
            require(target);
            for (K key : seeds.keySet()) { budget.compilationCheck(); require(key); }
        } catch (RuntimeException | Error failure) { close(); throw failure; }
    }

    /** Opt in only for a wide FULL domain owned by a request accepting
     * conditional previews. Every reachable production choice must be fixed
     * independently of the matching. Any uncertainty restores hard capacity. */
    void allowTerminalPreview() {
        terminalPreview = refillCaps.isEmpty() && seeds.isEmpty() && !done;
    }

    /** Only this session owns the retry frontier. No restricted result is a proof. */
    CapturedFlowAllocation<K> symbolic(GraphMode mode, boolean conditionalPreviews) {
        this.mode = mode;
        buildAllowance = buildLimit;
        previews = conditionalPreviews;
        return this;
    }

    static long symbolicAllowance(PlanningBudget budget) { return budget.remainingWork() / 3; }

    // The projection and the general count solver spend the same
    // symbolic search share. Starting with a live dictionary advances
    // the start counter, never the deadline or the remaining work.
    void startSymbolicSearch() {
        if (sharedWindow || mode == null) throw new IllegalStateException();
        sharedWindow = true;
        solveStart = budget.searchWork();
        solveAllowance = symbolicAllowance(budget);
    }

    // A resumed projection explicitly shares one request-wide expiry.
    // A standalone proposal owns only its visits, including retries and
    // any physical frontier it runs itself. Both still pay the request.
    private long solveRemaining() {
        if (sharedWindow) return solveAllowance - (budget.searchWork() - solveStart);
        return localSearch == null ? 0 : solveAllowance - localSearch.search();
    }

    // Both stages spend the same share. After a stalled projection,
    // branch on the original relaxation before forcing a deficit supplier.
    boolean reserveCountSearch() {
        if (solveRemaining() > CountLcg.searchAllowance(budget)) return false;
        preferRelaxation();
        return true;
    }

    void openFrontier(Set<K> keys) { projected = keys; }

    // A closed projection invites a check against the whole order. It can
    // never itself waive physical search or prove stock infeasibility.
    boolean stockConflict() {
        return !supplying && projected != null && frontier != null && search != null && search.infeasible();
    }

    // The stock conflict suspended this very walk. Only the capture
    // owner may resume it with an independently certified shortage.
    void afterStockProof() {
        frontier.afterStockProof();
    }

    void preferRelaxation() { relaxFirst = true; }
    boolean relaxFirst() { return relaxFirst; }

    static long coldCountGrant(PlanningBudget budget) {
        long grant = CountLcg.searchAllowance(budget);
        // Give the integer workspace priority. Columns cost more per
        // admitted unit than rows or terms.
        return grant > 0 && grant <= Integer.MAX_VALUE &&
                budget.availableBytes() >= CountLcg.workspaceBytes((int) grant, 0, 0) ? grant : 0;
    }

    // During cold setup there is no owner of the integer turn yet.
    // Only a build-limit stop can hand it back. A completed row set,
    // rejected binding or workspace refusal does not free another turn.
    boolean countTurnUnclaimed() {
        return !built && buildCost.search() == 0 && (!done || buildCost.compilation() >= buildAllowance);
    }

    // When neither model setup nor integer indexing got as far as a
    // search, let the indexed target producers use the idle first turn.
    // This stock-only projection buys nothing and proves nothing. Use
    // original units and bindings, never the partly built count rows.
    boolean tryUnclaimedStock() {
        if (frontierTried || !done || projected == null || mode != GraphMode.FULL ||
                sharedWindow || supplying || !advance.isEmpty() || !seeds.isEmpty() ||
                !refillCaps.isEmpty() || !countAdmissionLimited && !countTurnUnclaimed()) return false;
        // Only consume an existing, finished key index. With no support
        // pass, the rows are complete only after draining all providers.
        // Individually funded slots can compete for the same stock.
        // Let the existing grant include active helpers when a leftover
        // raw quantity may resolve this conflict. No new time or credit.
        boolean contested = supported && support.contested();
        if (supported ? !support.directPossible() && !contested : resourceRows == null) return false;
        var keys = supported ? support.indexedInputs(projected) : resources.keySet();
        var orders = producers.getOrDefault(target, List.of());
        // With no credit or seeds, lane encoding takes one work unit per key.
        long left = coldCountGrant(budget) - keys.size();
        if (left <= 0 || orders.isEmpty()) return false;
        frontierTried = true;
        frontier = CapturedStockFrontier.begin(entries, contested ? entries.size() : orders.size(),
                contested ? support::activeEntry : orders::get,
                keys, Map.of(), target, amount, stock, null, external, seeds, force, budget, left);
        if (frontier != null) budget.note("candidate_flow",
                (contested ? "shared_stock" : "direct_stock") + "; unclaimed=" + left);
        return frontier != null;
    }

    boolean symbolicWorkRemaining() {
        return !done && solveRemaining() > 0;
    }

    // Only a complete physical stock check can waive the stock recheck
    // of a verified preview. Count failure alone has no such meaning.
    boolean coveredStock() {
        return supplied != null ? supplied.coveredStock() : frontier != null && frontier.stockExhausted();
    }
    // A filtered input or an inconclusive count search can still hide
    // a payable binding in the original domains.
    boolean stockUnresolved() { return approximateDispatch || !stockInfeasible; }
    boolean hasPhysicalOrder() {
        return supplied != null ? supplied.hasPhysicalOrder() : frontier != null && !frontier.path().isEmpty();
    }
    boolean unreachable() { return support != null && !support.supports(target); }

    CapturedFlowAllocation<K> symbolicSupply(GraphMode mode, boolean relaxFirst) {
        this.relaxFirst = relaxFirst;
        symbolic(mode, false);
        supplying = true;
        return this;
    }

    // A cold-flow proposal gets exactly the first debit of one circulating
    // key. Keep wide stock immutable and avoid copying unrelated inventory.
    CapturedFlowAllocation<K> symbolicStartup(Map<K, BigInteger> loan) {
        advance = loan;
        return symbolic(GraphMode.FULL, false);
    }

    Map<K, BigInteger> refill() {
        if (!advance.isEmpty()) return advance;
        if (supplied != null) return supplied.refill();
        if (frontier != null && !frontier.path().isEmpty()) return frontier.refill();
        if (supplying) return gaps;
        return separated == null || !terminalPreview ? Map.of() : separated.refill();
    }

    boolean step() {
        if (supplied != null) return supplied.step();
        if (localSearch != null) localSearch.enter(budget);
        try {
            return advance();
        } finally {
            // The first count proposal opens its clock inside advance().
            if (localSearch != null) localSearch.close();
        }
    }

    private boolean advance() {
        if (frontier != null) {
            try (var costs = budget.trace(PlanningCostTrace.Origin.ALLOCATION, PlanningCostTrace.Stage.SEARCH)) {
                if (!frontier.step()) return false;
                if (!frontier.path().isEmpty()) return true;
                closeFrontier();
                // A suspended count trial resumes in stepMeasured. After an
                // order rejection the old variants have already failed, so
                // continue the retry queue instead of publishing them again.
                if (!hasCountTurn() && !retryCurrent(true)) {
                    results.clear();
                    return true;
                }
                return false;
            }
        }
        try (var building = poolsChecked ? null : buildCost.enter(budget);
             var costs = budget.trace(PlanningCostTrace.Origin.ALLOCATION, counts != null && !matching ? PlanningCostTrace.Stage.RESTORE :
                hasCountTurn() || built && poolsChecked ? PlanningCostTrace.Stage.SEARCH : PlanningCostTrace.Stage.PREPARE)) {
            if (!stepMeasured()) return false;
            if (mode == null || restoring == patterns.size() && !results.isEmpty()) return true;
            if (built && counts == null && nextBranch()) return false;
            return !beginSupply();
        }
    }

    private boolean beginSupply() {
        if (!previews || budget.remainingWork() == 0) return false;
        // A stock-only support mask may hide whole production routes when a
        // missing terminal becomes available. Recompile from the original edges.
        close();
        previews = false;
        supplied = new CapturedFlowAllocation<>(entries, producers, target, amount, stock, external,
                seeds, force, budget).symbolicSupply(mode, relaxFirst);
        return true;
    }

    /** Called after disposing of the rejected physical witness. Try another
     * decomposition before changing a count. A branch is a local suggestion,
     * never a learned conflict about this assignment or the complete model. */
    boolean retry() { return retry(false); }

    boolean retry(boolean orderRejected) {
        if (supplied != null) return supplied.retry(orderRejected);
        try (var turn = localSearch == null ? null : localSearch.enter(budget)) {
            return retryCurrent(orderRejected);
        }
    }

    private boolean retryCurrent(boolean orderRejected) {
        if (frontier != null) {
            // Resume the exact search or the rejected count vector we suspended.
            closeFrontier();
            if (hasCountTurn()) return true;
            orderRejected = true;
        }
        if (mode == null || !done || results.isEmpty() || counts == null || budget.remainingWork() == 0)
            return false;
        // Try the cheap known co-product permutation first. Otherwise
        // separate once per stock vector, before blind column rotations.
        if (orderRejected && mode == GraphMode.FULL && (!supplying || producedChoice && !gaps.isEmpty()) &&
                refillCaps.isEmpty() && restricted == null &&
                !feedbackChecked && !feedbackDeclined && !(pairing == 0 && sourcePairing) &&
                solveRemaining() > 0) {
            feedbackChecked = true;
            if (feedback()) return true;
        }
        if (mode == GraphMode.FULL && pairing < pairChoices && solveRemaining() > 0) {
            resetRecovery();
            pairing++;
            if (separated != null) { separated.begin(counts); matching = true; }
            budget.note("candidate_pairing", "retry=" + pairing);
            return true;
        }
        if (tryFrontier()) return true;
        if (restricted == null && solveRemaining() > 0) {
            long bytes = 192L * variables;
            if (!budget.tryReserve(bytes)) return beginSupply();
            memory += bytes;
            var queued = new boolean[variables];
            // A co-producer can feed a net-balanced loop too many times
            // and leave the only payable inputs out of the marginals.
            for (var pattern : patterns) {
                budget.compilationCheck();
                if (counts[pattern.variable].compareTo(BigInteger.ONE) > 0) branch(pattern.variable, queued);
            }
            for (var pattern : patterns) {
                budget.compilationCheck();
                if (counts[pattern.variable].signum() == 0) continue;
                for (var choices : pattern.slots) {
                    budget.compilationCheck();
                    if (choices.size() > 1) for (int id : choices.values()) branch(id, queued);
                }
            }
            for (var pattern : patterns) {
                budget.compilationCheck();
                for (var product : entries.get(pattern.entry).recipe().outputs()) {
                    budget.compilationCheck();
                    if (producers.getOrDefault(product.what(), List.of()).size() > 1) branch(pattern.variable, queued);
                }
            }
        }
        return nextBranch() || beginSupply();
    }

    private boolean feedback() {
        long bytes = 2048L + 160L * variables + 448L * resources.size();
        for (var pattern : patterns) {
            budget.check();
            if (counts[pattern.variable].signum() == 0) continue;
            bytes += 768L + 768L * pattern.slots.size();
            for (int i = 0; i < pattern.slots.size(); i++) {
                budget.check();
                if (!pattern.groups.containsKey(i)) {
                    int edges = pattern.slots.get(i).size();
                    bytes += 320L * edges;
                    if (pattern.slots.size() > 1 && edges > 1) bytes += 384L + 384L * edges;
                }
            }
        }
        for (var row : resources.values()) { budget.check(); bytes += 192L * row.size(); }
        if (!budget.tryReserve(bytes)) return false;
        try {
            var pass = new CapturedStartupFeedback<>(stock, external, counts, resources, budget);
            if (supplying) pass.funded(supplies, gaps);
            for (var pattern : patterns) {
                budget.check();
                if (counts[pattern.variable].signum() > 0)
                    pass.add(pattern.variable, entries.get(pattern.entry).recipe(), pattern.slots, pattern.groups.keySet());
            }
            pass.separate();
            if (supplying) {
                // Keep the purchase columns fixed for this local rematch.
                // Check the original rows and recompute actual debits before
                // ordinary physical replay. Never learn a funded guard.
                if (!repairSupply(pass)) return false;
                resetRecovery();
                pairing = 0;
                prepareRestore();
                return true;
            }
            if (!pass.guards.isEmpty()) {
                // The published proof format does not encode local activation
                // lemmas. They never enter a proof journal or a supply model.
                if (!budget.tryReserve(pass.retained)) return false;
                memory += pass.retained;
                guards.addAll(pass.guards);
                rows.addAll(pass.rows);
                variables = pass.columns;
                narrowed = true;
                budget.note("candidate_startup", "blocked_components=" + pass.guards.size() +
                        "; funding_rows=" + pass.rows.size() + "; scope=stock_counts");
                resetRecovery();
                if (!repairSupply(pass)) releasePoint();
                feedbackChecked = false;
                pairing = 0;
                return true;
            }
            if (!pass.firstCopies.isEmpty() || pairing == 0 && pairChoices > 0 && inverted(pass.arrivals)) {
                long keep = 256L + 128L * (pass.arrivals.size() + pass.firstCopies.size());
                if (!budget.tryReserve(keep)) return false;
                memory += keep;
                arrivalBytes = keep;
                arrivals = pass.arrivals;
                firstCopies = pass.firstCopies;
                resetRecovery();
                if (separated != null) { separated.begin(counts); matching = true; }
                budget.note("candidate_pairing", "activation_order; same_marginals=true");
                return true;
            }
            return false;
        } finally { budget.release(bytes); }
    }

    private boolean inverted(Map<K, Integer> layers) {
        if (layers.isEmpty()) return false;
        for (var pattern : patterns) {
            budget.check();
            if (counts[pattern.variable].compareTo(BigInteger.ONE) <= 0) continue;
            var inputs = entries.get(pattern.entry).recipe().inputs();
            int flexible = 0;
            boolean changed = false;
            for (int i = 0; i < inputs.size(); i++) {
                budget.check();
                if (pattern.groups.containsKey(i)) continue;
                int previous = 0, positive = 0;
                for (var edge : pattern.slots.get(i).entrySet()) {
                    budget.check();
                    if (counts[edge.getValue()].signum() == 0) continue;
                    var key = inputs.get(i).candidates().get(edge.getKey()).stack().what();
                    int level = layers.getOrDefault(key, 0);
                    changed |= previous > level;
                    previous = level;
                    positive++;
                }
                if (positive > 1) flexible++;
                if (changed && flexible >= 2) return true;
            }
        }
        return false;
    }

    // A new startup lower bound often changes just the supplier count.
    // Preserve the other (possibly expensive) marginals when they still
    // satisfy every resource row and guard. This is only a candidate: the
    // ordinary matching, physical scheduling and verification still follow.
    private boolean repairSupply(CapturedStartupFeedback<K> pass) {
        long extra = 96L * (variables - counts.length);
        if (extra > budget.availableBytes()) return false;
        var candidate = Arrays.copyOf(counts, variables);
        if (!pass.rematch(candidate) && pass.increases.isEmpty()) return false;
        for (var term : pass.increases.entrySet()) {
            budget.check();
            int id = term.getKey();
            candidate[id] = candidate[id].max(term.getValue());
        }
        // Each new credit has one defining row d*y <= g*x. Credits only
        // refer to earlier columns, so one forward substitution suffices.
        int next = counts.length;
        for (var row : pass.rows) {
            var amount = row.upper();
            for (var term : row.terms().entrySet()) {
                budget.check();
                if (term.getKey() != next)
                    amount = amount.subtract(candidate[term.getKey()].multiply(term.getValue()));
            }
            candidate[next] = amount.divide(row.terms().get(next));
            next++;
        }
        for (var row : rows) {
            budget.check();
            var slack = row.upper();
            for (var term : row.terms().entrySet()) {
                budget.check();
                slack = slack.subtract(candidate[term.getKey()].multiply(term.getValue()));
            }
            if (slack.signum() < 0) return false;
        }
        for (var guard : guards) if (guard.impliedBy(candidate, candidate, budget)) return false;
        if (!budget.tryReserve(extra)) return false;
        memory += extra;
        counts = candidate;
        if (separated != null) { separated.begin(counts); matching = true; }
        budget.note("candidate_startup", "reused_counts; raised=" + pass.increases.size());
        return true;
    }

    private void releasePoint() {
        if (counts == null) return;
        long bytes = 96L * counts.length;
        budget.release(bytes); memory -= bytes;
        counts = null;
    }

    private void branch(int id, boolean[] queued) {
        budget.compilationCheck();
        if (counts[id].signum() > 0 && !queued[id]) {
            queued[id] = true;
            // Removing a selected dependency can admit a DAG. Merely
            // decreasing its multiplicity cannot break a directed cycle.
            var upper = mode == GraphMode.ACYCLIC ? BigInteger.ZERO : counts[id].subtract(BigInteger.ONE);
            alternatives.addLast(new Alternative(id, upper));
        }
    }

    private boolean nextBranch() {
        if (alternatives.isEmpty() || solveRemaining() <= 1024) return false;
        resetRecovery();
        releasePoint();
        restricted = alternatives.removeFirst();
        pairing = 0;
        // An order rejection invalidates the sequence, not the prices
        // already paid for its raw inputs. Try the same bill on the next
        // branch before allowing purchases of more or different keys.
        retryPreviousBill = relaxFirst && !gaps.isEmpty();
        budget.note("candidate_flow", "local alternative; column=" + restricted.column() + "; max=" + restricted.upper());
        return true;
    }

    private boolean tryFrontier() {
        if (frontierTried || supplying && (!done || !seeds.isEmpty())) return false;
        var credits = gaps.isEmpty() ? earlierCredit : gaps;
        if (supplying && credits.isEmpty()) return false;
        frontierTried = true;
        if (!advance.isEmpty() || !producedChoice || mode != GraphMode.FULL ||
                approximateDispatch || separated != null || !refillCaps.isEmpty() ||
                unreachable()) return false;
        long left = Math.min(solveRemaining(), budget.remainingWork());
        Set<K> keys = resources.keySet();
        if (left <= keys.size() || StockLanes.width(keys.size()) == 0) return false;
        Set<K> domain = projected != null && support != null ? support.indexedInputs(projected) : projected;
        boolean early = domain != null && !supplying && domain.size() < Long.SIZE && seeds.isEmpty() &&
                (!force || PlanningInventory.exactAmount(stock, target).signum() == 0);
        // Stock support may have hidden whole providers. Complete their
        // domain before giving the walk permission to suggest a refill.
        long temporary = 0;
        try {
            if (early && !keys.containsAll(domain)) {
                long bytes = 256L + 96L * (keys.size() + domain.size());
                if (budget.tryReserve(bytes)) {
                    temporary = bytes;
                    var all = new LinkedHashSet<>(keys);
                    all.addAll(domain);
                    if (StockLanes.width(all.size()) > 0) keys = all;
                    else early = false;
                } else early = false;
            }
            boolean all = early && entries.size() != patterns.size();
            var policy = new CapturedStockFrontier.Funding<>(producers.keySet(),
                    early || supplying ? credits : null, early);
            frontier = CapturedStockFrontier.begin(entries, all ? entries.size() : patterns.size(),
                    i -> all ? i : patterns.get(i).entry, keys, units, target, amount, stock,
                    policy, external, seeds, force, budget, left);
            // No further count step will run for this paused proposal.
            if (frontier != null && search != null && search.paused()) frontier.settlementWindow(left);
            return frontier != null;
        } finally {
            if (temporary != 0) budget.release(temporary);
        }
    }

    private void closeFrontier() {
        if (frontier == null) return;
        if (search != null) search.shareFlowWork(frontier.work());
        frontier.close();
        frontier = null;
    }

    private void resetRecovery() {
        results.clear();
        budget.release(variantBytes); memory -= variantBytes; variantBytes = 0;
        restoring = pairChoices = 0;
        sourcePairing = false;
        for (var group : terminalGroups.values()) {
            budget.compilationCheck();
            group.cursor = null; group.left = BigInteger.ZERO;
        }
        done = false;
    }

    private boolean collectCount() {
        if (countExitPending) {
            countExitPending = false;
            return true;
        }
        boolean complete = search.step();
        // A root conflict can finish the restricted stock model before
        // its stall detector runs. Try the physical domain before credit.
        boolean probe = complete && !search.paused() ? projected != null && search.infeasible()
                : search.stalledFlow();
        if (probe && tryFrontier()) {
            // A running integer attempt will resume in step(). A finished
            // pause has no further grant in this allocation. Keep its
            // local outcome for the rejection path, not the whole trail
            // while the physical witness and startup are being verified.
            if (!complete || !search.paused() || search.counts() != null) return false;
            countExitPending = true;
        }
        if (!complete) return false;
        counts = search.counts();
        if (!supplying && mode != null && restricted == null && !narrowed && counts == null) {
            stockInfeasible = search.infeasible();
            countAdmissionLimited = search.admissionWorkLimited();
        }
        boolean uncover = mode == null && counts == null && refillCaps.isEmpty() && !guards.isEmpty() && search.infeasible() && !bindingHints &&
                solveRemaining() >= 1024;
        search.close(); search = null;
        if (uncover) {
            // An unavailable first firing can become executable after a
            // refill. Keep its slot choices discoverable in the canonical
            // catalog. Relaxed counts never enter scheduling or a proof.
            bindingHints = true;
            budget.note("candidate_startup", "stock blocked; discover refill bindings");
            return false;
        }
        return !countExitPending;
    }

    private boolean stepMeasured() {
        if (done) return true;
        budget.checkpoint();
        if (sharedWindow && !boundsReserved && !symbolicWorkRemaining()) {
            done = true;
            return true;
        }
        if ((separated != null || bindingHints) && solveAllowance > 0 && (matching || counts == null) &&
                solveRemaining() <= 0) {
            done = true;
            return true;
        }
        if (matching) {
            budget.phase(PlanningBudget.Phase.SOLVE);
            long end = sharedWindow ? solveStart + solveAllowance : Long.MAX_VALUE;
            if (!separated.step(solveRemaining(), end)) return false;
            matching = false;
            if (separated.declined()) done = true;
            else if (separated.retry()) {
                long bytes = 96L * counts.length;
                budget.release(bytes); memory -= bytes;
                counts = null;
            }
        } else if (floor != null) {
            if (!floor.step()) return false;
            boolean tight = floor.tight;
            floor = null;
            budget.release(CreditFloor.BYTES);
            memory -= CreditFloor.BYTES;
            if (tight) {
                budget.note("candidate_refill", "tight pooled credit");
                prepareRestore();
            } else minimizeCredits();
        } else if (counts != null) restore();
        else if (hasCountTurn()) {
            budget.phase(PlanningBudget.Phase.SOLVE);
            if (!collectCount()) return false;
            if (retryPreviousBill && counts == null) {
                // A restricted failure cannot rule out this branch.
                // Reopen it with the original time, work and memory ledger.
                retryPreviousBill = false;
                return false;
            }
            if (provisional != null) {
                if (counts == null) counts = provisional;
                else {
                    int before = 0, after = 0;
                    boolean improved = false;
                    for (int id : supplies.values()) {
                        budget.compilationCheck();
                        if (provisional[id].signum() > 0) before++;
                        if (counts[id].signum() > 0) after++;
                        improved |= counts[id].compareTo(provisional[id]) < 0;
                    }
                    if (after == 0 && before > 0) retainCeiling();
                    if (improved) budget.note("candidate_refill", "count credit " +
                            (before == 1 ? "single-key improvement" : "bounded improvement") +
                            "; before_keys=" + before + "; after_keys=" + after + "; pending verification");
                }
                provisional = null;
            } else if (counts == null || !reserve(96L * counts.length)) {
                counts = null; done = true; return true;
            } else if (!retryPreviousBill && supplying && !supplies.isEmpty() &&
                    solveRemaining() >= 1024) {
                if (pooledModel && restricted == null && budget.tryReserve(CreditFloor.BYTES)) {
                    memory += CreditFloor.BYTES;
                    floor = new CreditFloor();
                } else minimizeCredits();
                return false;
            }
            prepareRestore();
        } else if (!built) {
            budget.compilationCheck();
            if (buildCost.compilation() >= buildAllowance) {
                budget.note("candidate_flow", "inconclusive; build_work=" + buildAllowance);
                done = true; return true;
            }
            build();
        } else {
            if (!poolsChecked) {
                if (pools == null && producedChoice && mode == GraphMode.FULL &&
                        !approximateDispatch && separated == null && refillCaps.isEmpty()) {
                    long left = buildAllowance - buildCost.compilation();
                    pools = new CapturedPoolBounds<>(patterns.size(), i -> entries.get(patterns.get(i).entry).recipe(),
                            i -> patterns.get(i).variable, target, this::available, external, seeds, supplies, budget, left);
                }
                if (pools != null) {
                    if (!pools.step()) return false;
                    if (pools.fits(variables, rows.size(), rowTerms)) {
                        reversible = pools.reversible();
                        units = pools.units();
                        poolRows = rows.size();
                        memory += pools.admit(rows);
                        pooledModel = true;
                    }
                    pools.close();
                    pools = null;
                }
                poolsChecked = true;
            }
            if (!sharedWindow && localSearch == null) {
                localSearch = new PlanningBudget.Meter().enter(budget);
                long matchWork = separated == null ? 0 : separated.matchingWork();
                // Keep room for restoration, verification and the funded pass.
                // Symbolic search has no subsequent enumeration to budget for.
                solveAllowance = mode != null ? symbolicAllowance(budget) :
                        Math.min(131072 + matchWork, budget.remainingWork() / 8);
            }
            if (!boundsReserved) {
                if (!reserve(32L * variables)) { done = true; return true; }
                boundsReserved = true;
            }
            BigInteger[] low = new BigInteger[variables], high = new BigInteger[variables];
            Arrays.fill(low, BigInteger.ZERO);
            if (pooledModel && support != null && !supplying) {
                for (var pattern : patterns) {
                    budget.compilationCheck();
                    if (support.requiredFor(pattern.entry, target)) low[pattern.variable] = BigInteger.ONE;
                }
            }
            int column = 0;
            for (var cap : refillCaps.values()) {
                budget.check();
                high[column++] = refillCaps.size() == 1 ? cap.subtract(BigInteger.ONE) : cap;
            }
            if (restricted != null) high[restricted.column()] = restricted.upper();
            if (retryPreviousBill) for (var supply : supplies.entrySet()) {
                budget.compilationCheck();
                high[supply.getValue()] = gaps.getOrDefault(supply.getKey(), BigInteger.ZERO);
            }
            if (provisional != null) for (int id : supplies.values()) {
                budget.compilationCheck();
                high[id] = provisional[id];
            }
            budget.note("candidate_flow", "patterns=" + patterns.size() + "; variables=" + variables + "; rows=" + rows.size());
            long remaining = Math.min(solveRemaining(), budget.remainingWork());
            search = CountLcg.proposal(rows, low, high, budget, remaining,
                    mode == GraphMode.FULL && refillCaps.isEmpty());
            if (relaxFirst) search.relaxBeforeSupply();
            if (!reversible.isEmpty()) search.preferZeroOnStall(reversible);
            if (column != 0) search.lowFirstColumns(column);
            // Credits are appended during row finalization, after guards
            // and with matching disabled. They form the entire suffix.
            else if (provisional != null) search.lowFirstRange(variables - supplies.size(), variables);
            if (!guards.isEmpty() && !bindingHints) {
                int learned = 0;
                for (var guard : guards) if (search.learn(guard)) learned++;
                // Never re-submit an unchanged point when a guard could
                // not be imported by this integer search.
                if (learned < guards.size()) feedbackDeclined = true;
                budget.note("candidate_startup", "admitted=" + learned + "; guards=" + guards.size());
            }
        }
        return done;
    }

    private void build() {
        if (support != null && !supported) {
            supported = support.step();
            return;
        }
        if (groupRows != null) {
            if (groupRows.hasNext()) {
                var group = groupRows.next();
                for (int id : group.choices.values()) {
                    budget.compilationCheck();
                    group.balance.put(id, BigInteger.ONE);
                }
                addRow(group.balance, BigInteger.ZERO);
                group.balance.replaceAll((id, value) -> { budget.compilationCheck(); return value.negate(); });
                addRow(group.balance, BigInteger.ZERO);
            } else {
                budget.note("terminal_slots", "fixed=" + folded + "; pooled=" + pooled + "; groups=" + terminalGroups.size());
                groupRows = null;
            }
        } else if (resourceRows != null) {
            if (nextUse < firstUses.size()) {
                addFirstUse(firstUses.get(nextUse++));
                return;
            }
            if (!resourceRows.hasNext()) {
                built = separated == null || separated.prepareStep(this::variable);
                if (separated != null && separated.declined()) done = true;
                return;
            }
            var row = resourceRows.next(); K key = row.getKey();
            if (external.contains(key) && !key.equals(target)) return;
            if (supplying && !target.equals(key) && !producers.containsKey(key)) {
                int supply = variable();
                if (supply < 0 || !reserve(384)) return;
                supplies.put(key, supply);
                term(key, supply, BigInteger.ONE.negate());
            }
            addRow(row.getValue(), available(key));
        } else if (entry < 0) {
            if (pending.isEmpty()) {
                resource(target);
                for (K key : seeds.keySet()) { budget.compilationCheck(); resource(key); }
                if (separated != null && !separated.prepare(terminalPreview)) { done = true; return; }
                resourceRows = resources.entrySet().iterator();
                groupRows = terminalGroups.values().iterator();
            } else {
                entry = pending.removeFirst(); slot = candidate = output = choiceTerms = 0; validated = false;
                var recipe = entries.get(entry).recipe();
                if (terminalPreview && (recipe.outputs().size() != 1 || recipe.size() == 0 || recipe.inputs().size() > 256 ||
                        producers.getOrDefault(recipe.outputs().get(0).what(), List.of()).size() != 1)) terminalPreview = false;
                if (recipe.size() == 0 || mode == null && recipe.inputs().size() > 256 ||
                        support != null && !support.supportsEntry(entry)) entry = -1;
                else if (mode == GraphMode.ACYCLIC) {
                    if (!reserve(160L + recipe.inputs().size() + 96L * recipe.outputs().size())) return;
                    physicalOutputs = new HashSet<>();
                    filtered = new boolean[recipe.inputs().size()];
                    for (var out : recipe.outputs()) {
                        budget.compilationCheck();
                        if (out.amount() > 0) physicalOutputs.add(out.what());
                    }
                }
            }
        } else if (!validated) {
            var recipe = entries.get(entry).recipe();
            if (slot < recipe.inputs().size()) {
                var input = recipe.inputs().get(slot);
                if (input.multiplier() <= 0) { entry = -1; return; }
                if (candidate < input.candidates().size()) {
                    var value = input.candidates().get(candidate++);
                    if (excluded(value)) {
                        filtered[slot] = true;
                        return;
                    }
                    if (input.candidates().size() > 1) {
                        choiceTerms++;
                        // Bound preprocessing by actual references, irrespective
                        // of their Cartesian product. Keep the request cap.
                        buildAllowance = Math.min(buildLimit, buildAllowance + 5);
                        if (producers.containsKey(value.stack().what())) {
                            terminalPreview = false;
                            producedChoice = true;
                        }
                    }
                    if (value.remaining() != null || value.configuration() || value.reusable() ||
                            value.family() != null || value.stack().amount() <= 0) terminalPreview = false;
                    // Keep the producer in the count proposal. Charge a
                    // nonreturning configuration per run, a reusable one
                    // only in physical replay. Neither approximation can
                    // exclude the original order or waive a startup check.
                    if (value.configuration()) approximateDispatch = true;
                    if (!supplying && support == null && input.candidates().size() > 1 &&
                            producers.containsKey(value.stack().what()) && !external.contains(value.stack().what()) &&
                            stock.getOrDefault(value.stack().what(), 0L) <= 0) {
                        // A supplier list alone cannot distinguish an unseeded loop
                        // from an available alternative. Skip this pass for purely
                        // terminal choices and deterministic upstream slots.
                        support = new CapturedFlowSupport<>(entries, producers, stock, external, budget, mode == GraphMode.FULL);
                        support.advances(advance.keySet());
                        if (projected != null && force) support.watchDirect(target, amount);
                        support.root(target);
                        for (K key : seeds.keySet()) { budget.compilationCheck(); support.root(key); }
                    }
                } else { slot++; candidate = 0; }
            } else {
                int x = variable();
                if (x < 0 || !reserve(256)) return;
                building = new Pattern(entry, x); patterns.add(building);
                slot = candidate = 0; validated = true;
            }
        } else {
            var recipe = entries.get(entry).recipe();
            if (slot < recipe.inputs().size()) buildSlot(recipe);
            else if (output < recipe.outputs().size()) {
                var value = recipe.outputs().get(output++);
                term(value.what(), building.variable, BigInteger.valueOf(value.amount()).negate());
            } else {
                if (mode != GraphMode.ACYCLIC && building.fixed != null) {
                    for (var fixed : building.fixed.entrySet()) {
                        budget.compilationCheck();
                        if (mode == null && firstUses.size() >= 64) break;
                        var key = fixed.getKey();
                        var available = present(key);
                        if (available.compareTo(fixed.getValue()) < 0 &&
                                resources.get(key).get(building.variable).signum() <= 0)
                            firstUses.add(new FirstUse<>(key, building.variable, fixed.getValue(), available));
                    }
                }
                building = null; entry = -1;
            }
        }
    }

    private BigInteger present(K key) {
        return PlanningInventory.exactAmount(stock, key).add(advance.getOrDefault(key, BigInteger.ZERO));
    }

    private BigInteger available(K key) {
        var available = present(key)
                .subtract(BigInteger.valueOf(seeds.getOrDefault(key, 0L)));
        if (!refillCaps.isEmpty()) available = available.subtract(refillCaps.getOrDefault(key, BigInteger.ZERO));
        if (!key.equals(target)) return available;
        // Existing target seeds may fund reserves, never forced production.
        return (force ? available.min(BigInteger.ZERO) : available).subtract(BigInteger.valueOf(amount));
    }

    private boolean excluded(CapturedRecipe.Candidate<K> option) {
        return mode == GraphMode.ACYCLIC && (physicalOutputs.contains(option.stack().what()) ||
                option.stack().what().equals(option.remaining()));
    }

    private void buildSlot(CapturedRecipe<K> recipe) {
        var input = recipe.inputs().get(slot);
        boolean mixed = recipe.mixed(input);
        if (candidate == 0 && building.slots.size() == slot) {
            if (filtered != null && filtered[slot]) {
                // Keep original input positions. A completely filtered row
                // forces x=0 via the same sum equation as every other row.
                if (!reserve(256)) return;
                building.slots.add(new LinkedHashMap<>());
                return;
            }
            // A fixed raw input can compete with every substitution in the
            // order. Include its exact demand even when it has no stock yet.
            if (terminalPreview && input.candidates().size() == 1) {
                var fixed = input.candidates().get(0).stack();
                if (!producers.containsKey(fixed.what()) && !external.contains(fixed.what()) &&
                        fixed.amount() <= Long.MAX_VALUE / input.multiplier()) {
                    if (separated == null) separated = new CapturedSlotMatching<>(resources, this::available, rows, budget);
                    if (separated.add(building.variable, input, this::require) < 0) { done = true; return; }
                    building.slots.add(Map.of(0, building.variable));
                    slot++;
                    return;
                }
            }
            // A wide matrix of equal-size choices can dwarf the recipe-count
            // model. Keep small or non-fungible decisions in the joint model.
            long size = 0;
            if (terminalPreview && CapturedSlotMatching.unitChoices(input, mixed, external, budget)) {
                size = 1;
            } else if (input.candidates().size() > 1) {
                // The first non-unit slot already belongs to hard matching.
                // Skipping it here can create one count variable per key.
                terminalPreview = false;
                if (!supplying && choiceTerms >= 64 && (separated == null || !separated.full()))
                    size = CapturedSlotMatching.hardSize(input, mixed, external, budget, separated);
            }
            if (size > 0) {
                if (separated == null) separated = new CapturedSlotMatching<>(resources, this::available, rows, budget);
                int id = separated.add(building.variable, input, this::require, size, mixed ? input.multiplier() : 1);
                if (id < 0) { done = true; return; }
                if (building.detached == null) building.detached = new LinkedHashMap<>();
                building.detached.put(slot, id);
                building.slots.add(Map.of());
                slot++;
                return;
            }
            if (input.candidates().size() <= 64 && compact(input, mixed)) {
                slot++;
                return;
            }
            if (!reserve(256)) return;
            building.slots.add(new LinkedHashMap<>());
        }
        if (candidate < input.candidates().size()) {
            int at = candidate++;
            var value = input.candidates().get(at);
            if (excluded(value)) return;
            long copies = mixed ? 1 : input.multiplier();
            BigInteger consumed = BigInteger.valueOf(value.stack().amount()).multiply(BigInteger.valueOf(copies));
            if (consumed.signum() <= 0 || consumed.bitLength() > 63) return;
            K key = value.stack().what();
            // This is only proposal admission. Omitted producers/semantics and
            // zero-stock candidates cannot yield negative canonical knowledge.
            if (support != null && !support.supports(key)) return;
            if (!supplying && !external.contains(key) && stock.getOrDefault(key, 0L) <= 0 && !producers.containsKey(key)) return;
            int u = variable();
            if (u < 0 || !reserve(96)) return;
            building.slots.get(slot).put(at, u);
            term(key, u, value.reusable() ? BigInteger.ZERO : consumed);
            if (value.remaining() != null) term(value.remaining(), u, BigInteger.valueOf(copies).negate());
            require(key);
        } else {
            var terms = new LinkedHashMap<Integer, BigInteger>();
            for (int u : building.slots.get(slot).values()) { budget.compilationCheck(); terms.put(u, BigInteger.ONE); }
            terms.put(building.variable, BigInteger.valueOf(mixed ? input.multiplier() : 1).negate());
            addRow(terms, BigInteger.ZERO);
            terms.replaceAll((id, value) -> { budget.compilationCheck(); return value.negate(); });
            addRow(terms, BigInteger.ZERO);
            slot++; candidate = 0;
        }
    }

    /**
     * Eliminate a deterministic choice or aggregate identical terminal slots.
     * Never combine slots with distinct candidate order, cost or return semantics.
     * Larger domains retain the incremental, per-candidate builder.
     */
    private boolean compact(CapturedRecipe.Input<K> input, boolean mixed) {
        int only = -1, viable = 0;
        boolean terminal = true;
        for (int i = 0; i < input.candidates().size(); i++) {
            budget.compilationCheck();
            var option = input.candidates().get(i);
            K key = option.stack().what();
            if (option.family() != null || option.stack().amount() <= 0 ||
                    option.stack().amount() > Long.MAX_VALUE / input.multiplier()) return false;
            if (producers.containsKey(key) || option.remaining() != null || option.configuration()) terminal = false;
            if (support != null && !support.supports(key)) continue;
            if (supplying || external.contains(key) || stock.getOrDefault(key, 0L) > 0 || producers.containsKey(key)) {
                only = i;
                viable++;
            }
        }
        // A stock-only choice may still receive a container from a sibling.
        // Eliminate unavailable alternatives only in this positive view.
        if (viable == 1) {
            if (!reserve(320)) return true;
            var option = input.candidates().get(only);
            K key = option.stack().what();
            var copies = BigInteger.valueOf(input.multiplier());
            var consumed = copies.multiply(BigInteger.valueOf(option.stack().amount()));
            term(key, building.variable, option.reusable() ? BigInteger.ZERO : consumed);
            if (!external.contains(key) && producers.containsKey(key)) {
                if (building.fixed == null) building.fixed = new LinkedHashMap<>();
                building.fixed.merge(key, consumed, BigInteger::add);
            }
            if (option.remaining() != null) term(option.remaining(), building.variable, copies.negate());
            require(key);
            building.slots.add(Map.of(only, building.variable));
            folded++;
            return true;
        }
        if (!terminal || viable == 0) return false;
        if (!reserve(320)) return true;
        var key = new GroupKey<>(input, mixed);
        var group = terminalGroups.get(key);
        if (group == null) {
            if (!reserve(512)) return true;
            group = new Group();
            terminalGroups.put(key, group);
            for (int i = 0; i < input.candidates().size(); i++) {
                budget.compilationCheck();
                var value = input.candidates().get(i).stack();
                if (!supplying && !external.contains(value.what()) && stock.getOrDefault(value.what(), 0L) <= 0) continue;
                int id = variable();
                if (id < 0 || !reserve(192)) return true;
                group.choices.put(i, id);
                term(value.what(), id, BigInteger.valueOf(value.amount()).multiply(
                        BigInteger.valueOf(mixed ? 1 : input.multiplier())));
            }
        }
        // Every occurrence contributes, including repeated slots in one pattern.
        group.balance.merge(building.variable, BigInteger.valueOf(mixed ? input.multiplier() : 1).negate(), BigInteger::add);
        building.groups.put(slot, group);
        building.slots.add(group.choices);
        pooled++;
        return true;
    }

    /**
     * A fixed consumption shared by every firing cannot use its own first
     * output. Wait until every upstream recipe and alternative return has
     * contributed to this row. Grant all other positive terms up front,
     * even ones that might ultimately be unavailable in this order.
     */
    private void addFirstUse(FirstUse<K> use) {
        var terms = resources.get(use.key());
        if (mode == null && terms.size() > 512) return;
        long bytes = 1024L + 256L * terms.size();
        if (!budget.tryReserve(bytes)) return;
        memory += bytes;
        var gains = new LinkedHashMap<Integer, BigInteger>();
        for (var term : terms.entrySet()) {
            budget.compilationCheck();
            if (term.getKey() != use.variable() && term.getValue().signum() < 0)
                gains.put(term.getKey(), term.getValue().negate());
        }
        if (gains.isEmpty()) {
            guards.add(new CountConflict(List.of(new ExactLinearProgram.Constraint(
                    Map.of(use.variable(), BigInteger.ONE.negate()), BigInteger.ONE.negate()))));
            return;
        }
        // CountLcg watches single-variable literals. A local credit bounded
        // by total gain lets multiple producers fund the same first firing.
        // No bound on the number of firings or big-M coefficient is needed.
        if (gains.size() > 1) {
            if (mode == null && variables >= 4096) return;
            int credit = variable();
            if (credit < 0) return;
            var bound = new LinkedHashMap<Integer, BigInteger>();
            gains.forEach((id, value) -> bound.put(id, value.negate()));
            bound.put(credit, BigInteger.ONE);
            addRow(bound, BigInteger.ZERO);
            gains.clear();
            gains.put(credit, BigInteger.ONE);
        }
        guards.add(CountExecution.firingGuard(use.variable(), terms.get(use.variable()).negate(),
                use.input(), use.stock(), gains).conflict());
    }

    private boolean distribute(Group group, BigInteger need, Map<Integer, BigInteger> values) {
        if (group.cursor == null) group.cursor = group.choices.entrySet().iterator();
        while (need.signum() > 0) {
            budget.compilationCheck();
            if (group.left.signum() == 0) {
                if (!group.cursor.hasNext()) return false;
                var next = group.cursor.next();
                group.position = next.getKey();
                group.left = counts[next.getValue()];
            }
            BigInteger take = group.left.min(need);
            if (take.signum() > 0) values.put(group.position, take);
            need = need.subtract(take);
            group.left = group.left.subtract(take);
        }
        return true;
    }

    private int variable() {
        if (mode == null && variables >= 4096 || !reserve(128)) { done = true; return -1; }
        return variables++;
    }

    private void require(K key) {
        budget.compilationCheck();
        if (requested.contains(key) || done || !reserve(112)) return;
        requested.add(key);
        for (int provider : producers.getOrDefault(key, List.of())) {
            budget.compilationCheck();
            if (seen.contains(provider) || support != null && !support.supportsEntry(provider)) continue;
            if (!reserve(96)) { done = true; return; }
            seen.add(provider); pending.addLast(provider);
        }
    }

    private Map<Integer, BigInteger> resource(K key) {
        var terms = resources.get(key);
        if (terms == null) {
            if (!reserve(160)) return null;
            terms = new LinkedHashMap<>(); resources.put(key, terms);
        }
        return terms;
    }

    private void term(K key, int id, BigInteger amount) {
        budget.compilationCheck();
        var terms = resource(key);
        if (terms == null || !reserve(112)) return;
        terms.merge(id, amount, BigInteger::add);
    }

    private void addRow(Map<Integer, BigInteger> terms, BigInteger upper) {
        if (reserve(128L + 112L * terms.size())) {
            rows.add(new ExactLinearProgram.Constraint(terms, upper));
            rowTerms += terms.size();
        }
    }

    private void prepareRestore() {
        if (supplying) {
            retryPreviousBill = false;
            gaps.clear();
            for (var supply : supplies.entrySet()) {
                budget.compilationCheck();
                // A relaxation may leave unused credit. Only a raw key with
                // no producer is admitted, so its aggregate debit is exact.
                var key = supply.getKey();
                BigInteger gap = available(key).negate();
                for (var term : resources.get(key).entrySet()) {
                    budget.compilationCheck();
                    if (!term.getKey().equals(supply.getValue()))
                        gap = gap.add(term.getValue().multiply(counts[term.getKey()]));
                }
                if (gap.signum() > 0) gaps.put(key, gap);
            }
        }
        if (separated != null) { separated.begin(counts); matching = true; }
    }

    private void retainCeiling() {
        if (frontierTried || mode != GraphMode.FULL || separated != null ||
                !advance.isEmpty() || !producedChoice || !seeds.isEmpty() || StockLanes.width(resources.size()) == 0)
            return;
        if (earlierCredit.isEmpty()) {
            long bytes = 192L + 128L * supplies.size();
            if (!budget.tryReserve(bytes)) return;
            memory += bytes;
            earlierCredit = new LinkedHashMap<>();
        } else earlierCredit.clear();
        for (var e : supplies.entrySet()) {
            budget.compilationCheck();
            BigInteger value = provisional[e.getValue()];
            if (value.signum() > 0) earlierCredit.put(e.getKey(), value);
        }
    }

    private void minimizeCredits() {
        // Cap each key by its own first feasible credit. Minimize the
        // resulting finite columns from below without pricing unlike keys.
        provisional = counts;
        counts = null;
    }

    /**
     * For a pooled inequality p*x - a*c <= b with p, x, a nonnegative
     * and integer credits 0 <= c <= incumbent, dropping p*x leaves slack
     * b + a*incumbent. If every active credit contributes more than this
     * slack per unit, no componentwise reduction is possible. This only
     * skips a redundant capped search. Binding, startup, order and the
     * actual inventory gap still have to be checked from the witness.
     */
    private final class CreditFloor {
        static final long BYTES = 384;
        private int cursor = variables - supplies.size(), row = poolRows, active, covered;
        private Iterator<Map.Entry<Integer, BigInteger>> terms;
        private BigInteger slack, least;
        private boolean tight;

        boolean step() {
            for (int i = 0; i < 64; i++) {
                budget.check();
                if (cursor < variables) {
                    // Supply variables occupy the whole suffix (see lowFirstRange).
                    if (counts[cursor++].signum() > 0) active++;
                } else if (active == 0) {
                    tight = true;
                    return true;
                } else if (terms == null) {
                    if (row == rows.size()) return true;
                    var cut = rows.get(row++);
                    if (cut.upper().signum() >= 0) continue;
                    slack = cut.upper();
                    least = null;
                    covered = 0;
                    terms = cut.terms().entrySet().iterator();
                } else if (terms.hasNext()) {
                    var entry = terms.next();
                    if (entry.getValue().signum() >= 0) continue;
                    int column = entry.getKey();
                    if (column < variables - supplies.size()) {
                        terms = null; // Other production could cover the deficit.
                    } else if (counts[column].signum() > 0) {
                        covered++;
                        var weight = entry.getValue().negate();
                        slack = slack.add(weight.multiply(counts[column]));
                        least = least == null ? weight : least.min(weight);
                    }
                } else {
                    if (covered == active && slack.signum() >= 0 && slack.compareTo(least) < 0) {
                        tight = true;
                        return true;
                    }
                    terms = null;
                }
            }
            return false;
        }
    }

    private void restore() {
        budget.compilationCheck();
        if (recovery != null) {
            if (!recovery.step()) return;
            var ordinals = recovery.results();
            if (!recovery.complete() || !reserve(128L * ordinals.size())) { done = true; return; }
            variantBytes += 128L * ordinals.size();
            var batches = recovery.batches();
            for (var ordinal : ordinals) {
                budget.compilationCheck(); results.add(new Variant(patterns.get(restoring).entry, ordinal, batches.get(ordinal)));
            }
            recovery.close(); recovery = null; domain.close(); domain = null; restoring++;
        } else if (restoring < patterns.size()) {
            var pattern = patterns.get(restoring);
            BigInteger firings = counts[pattern.variable];
            if (firings.signum() == 0) { restoring++; return; }
            long scratch = 256L * pattern.slots.size();
            for (var slot : pattern.slots) { budget.compilationCheck(); scratch += 128L * slot.size(); }
            if (!reserve(scratch)) return;
            try {
                var allocation = new ArrayList<Map<Integer, BigInteger>>();
                for (var slot : pattern.slots) {
                    budget.compilationCheck(); var values = new LinkedHashMap<Integer, BigInteger>();
                    int at = allocation.size();
                    var recipe = entries.get(pattern.entry).recipe();
                    var input = recipe.inputs().get(at);
                    var need = firings.multiply(BigInteger.valueOf(recipe.mixed(input) ? input.multiplier() : 1));
                    if (pattern.detached != null && pattern.detached.containsKey(at)) {
                        if (!separated.take(pattern.detached.get(at), input, need, values)) {
                            results.clear(); done = true; return;
                        }
                        allocation.add(values);
                        continue;
                    }
                    var group = pattern.groups.get(at);
                    if (group != null) {
                        if (!distribute(group, need, values)) { results.clear(); done = true; return; }
                        allocation.add(values);
                        continue;
                    }
                    if (slot.size() == 1 && slot.containsValue(pattern.variable)) {
                        allocation.add(Map.of(slot.keySet().iterator().next(), need));
                        continue;
                    }
                    for (var choice : slot.entrySet()) {
                        budget.compilationCheck();
                        if (counts[choice.getValue()].signum() > 0) values.put(choice.getKey(), counts[choice.getValue()]);
                    }
                    allocation.add(values);
                }
                var recipe = entries.get(pattern.entry).recipe();
                domain = recipe.domain(budget).encoder();
                recovery = new CapturedAllocationRecovery<>(recipe, domain, firings, allocation, budget);
                if (mode == GraphMode.FULL && firings.compareTo(BigInteger.ONE) > 0) {
                    pairChoices += recovery.prioritize(stock, external, advance.isEmpty() ? gaps : advance, pairing - pairChoices, producers,
                            pairChoices == 0 && !supplying);
                    sourcePairing |= recovery.hasSourcePairing();
                    if (arrivals != null) {
                        recovery.prioritizeArrivals(arrivals);
                        recovery.firstBatch(pattern.slots, firstCopies);
                    }
                }
            } finally { budget.release(scratch); memory -= scratch; }
        } else {
            if (arrivals != null) {
                budget.release(arrivalBytes); memory -= arrivalBytes; arrivalBytes = 0;
                arrivals = null;
                firstCopies = null;
            }
            done = true;
        }
    }

    boolean bindingHints() { return bindingHints; }

    List<Variant> results() {
        if (supplied != null) return supplied.results();
        if (frontier != null) return frontier.path();
        // A failed decomposition must not publish a prefix of a pooled solution.
        if (!done || restoring != patterns.size()) return List.of();
        return List.copyOf(results);
    }

    private boolean reserve(long bytes) {
        if (done || !budget.tryReserve(bytes)) { done = true; return false; }
        memory += bytes; return true;
    }

    @Override public void close() {
        closeFrontier();
        floor = null;
        if (pools != null) pools.close();
        pools = null;
        reversible = List.of();
        units = Map.of();
        if (supplied != null) supplied.close();
        supplied = null;
        arrivals = null;
        firstCopies = null;
        if (search != null) search.close(); search = null;
        countExitPending = false;
        if (recovery != null) recovery.close(); recovery = null;
        if (domain != null) domain.close(); domain = null;
        budget.release(memory); memory = 0; done = true;
        projected = null;
        requested.clear(); seen.clear(); pending.clear(); patterns.clear(); rows.clear(); resources.clear();
        if (separated != null) separated.close();
        separated = null;
        if (support != null) support.close();
        support = null;
        terminalGroups.clear();
        groupRows = null; firstUses.clear(); guards.clear();
        supplies.clear(); gaps.clear(); earlierCredit = Map.of(); alternatives.clear();
        provisional = counts = null; building = null; resourceRows = null; results.clear();
        physicalOutputs = Set.of(); filtered = null;
    }

    private final class Pattern {
        final int entry, variable;
        Map<K, BigInteger> fixed;
        Map<Integer, Integer> detached;
        final Map<Integer, Group> groups = new LinkedHashMap<>();
        final List<Map<Integer, Integer>> slots = new ArrayList<>();
        Pattern(int entry, int variable) { this.entry = entry; this.variable = variable; }
    }
}
