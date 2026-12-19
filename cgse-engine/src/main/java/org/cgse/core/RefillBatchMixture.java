// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optional minimum-input cover for ordinary sources of one material. */
final class RefillBatchMixture<K> extends RefillCover<K> {
    private enum Phase { SCAN, EDGES, SEARCH, TRACE, BUILD, SUMMARY }
    private record Label(BigInteger state, BigInteger cost, BigInteger net, Label previous, int source) {}
    private record Edge(BigInteger cost, BigInteger output, int source) {}
    private static final Comparator<Label> ORDER = Comparator.comparing(Label::cost)
            .thenComparing(Label::net).thenComparing(Label::state);
    private final RefillProducerOrder<K>.Node node;
    private final List<RefillProducerOrder<K>.Source> sources;
    private final Map<String, GraphRecipe<K>> bound;
    private final PlanningBudget budget;
    private final int size;
    private final K raw;
    private final long started, allowance, available;
    private final Set<String> ids = new HashSet<>();
    private final List<GraphRecipe<K>> used = new ArrayList<>();
    private final List<PlanStep> steps = new ArrayList<>();
    private final Map<String, GraphRecipe<K>> recipes = new LinkedHashMap<>();
    private final List<BigInteger> input = new ArrayList<>(), output = new ArrayList<>();
    private final Map<Integer, BigInteger> counts = new HashMap<>();
    private BigInteger need, single, cutoff, target, modulus, firstCount, gcd = BigInteger.ZERO;
    private int anchor, at;
    private boolean direct, done;
    private Map<BigInteger, Label> best;
    private TreeSet<Label> queue;
    private Label current;
    private List<Edge> edges;
    private Phase phase = Phase.SCAN;
    private long memory, graphBytes;
    private PlanStep word;
    private SummaryComputation<K> computation;

    static <K> RefillBatchMixture<K> create(RefillProducerOrder<K>.Node node, Map<String, GraphRecipe<K>> bound,
                                            BigInteger need, PlanningBudget budget) {
        return create(node, node.sources, bound, need, budget);
    }

    static <K> RefillBatchMixture<K> create(RefillProducerOrder<K>.Node node, List<RefillProducerOrder<K>.Source> sources,
                                            Map<String, GraphRecipe<K>> bound, BigInteger need, PlanningBudget budget) {
        // Leave room for ordinary proposals, even if the graph cannot finish.
        int size = sources.size();
        if (size < 3 || budget.remainingWork() < 512 || budget.remainingWork() / 8 < 3L * size ||
                need.compareTo(BigInteger.ONE) <= 0 ||
                !RefillBatchCounts.ordinary(sources.get(0).recipe, node.key)) return null;
        return new RefillBatchMixture<>(node, sources, bound, need, budget);
    }

    private RefillBatchMixture(RefillProducerOrder<K>.Node node, List<RefillProducerOrder<K>.Source> sources,
                               Map<String, GraphRecipe<K>> bound,
                               BigInteger need, PlanningBudget budget) {
        this.node = node; this.bound = bound; this.need = need; this.budget = budget;
        this.sources = sources; size = sources.size();
        raw = sources.get(0).recipe.inputs().keySet().iterator().next();
        started = budget.nodes(); allowance = budget.remainingWork() / 8; available = budget.availableBytes() / 4;
    }

    private boolean scan(int i) {
        var recipe = sources.get(i).recipe;
        var existing = bound.get(recipe.id());
        if (!RefillBatchCounts.ordinary(recipe, node.key) || !recipe.inputs().containsKey(raw) ||
                !ids.add(recipe.id()) || existing != null && !existing.equals(recipe)) return false;
        var c = BigInteger.valueOf(recipe.inputs().get(raw));
        var a = BigInteger.valueOf(recipe.outputs().get(node.key));
        input.add(c); output.add(a);
        gcd = gcd.gcd(a);
        BigInteger cost = c.multiply(CheckedAmounts.ceilDiv(need, a));
        if (single == null || cost.compareTo(single) < 0) single = cost;
        int ratio = c.multiply(output.get(anchor)).compareTo(input.get(anchor).multiply(a));
        if (ratio < 0 || ratio == 0 && a.compareTo(output.get(anchor)) < 0) anchor = i;
        return true;
    }

    /**
     * With cheapest rate p/m, a batch (input c, output a) adds reduced
     * cost m*c-p*a >= 0. Discarding one surplus output adds p. Paths to
     * need mod m lower-bound all covers, since anchor batches add zero.
     * Among equal distances prefer smaller net output. If net <= need,
     * adding (need-net)/m anchors attains the bound. Otherwise the best
     * residue would require negative anchors and we try finite demand states.
     */
    private void start(boolean finite) {
        direct = finite;
        cutoff = direct ? single : single.multiply(modulus).subtract(need.multiply(input.get(anchor)));
        target = direct ? need : need.mod(modulus);
        edges = new ArrayList<>();
        // Allocate only reached residues. Neither modulus nor demand needs to
        // fit in an array index. A finite retry shares the original allowance.
        best = new TreeMap<>();
        queue = new TreeSet<>(ORDER);
        var root = new Label(BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO, null, -1);
        best.put(root.state, root); queue.add(root);
        phase = Phase.EDGES; at = 0;
    }

    private void addEdge(int i) {
        BigInteger a = output.get(i).divide(gcd);
        BigInteger c = direct ? input.get(i) : modulus.multiply(input.get(i)).subtract(input.get(anchor).multiply(a));
        // The ordinary path already evaluates every single recipe. With
        // nonnegative edge costs, no extension can beat this bound.
        if (c.compareTo(cutoff) < 0 && (direct || a.mod(modulus).signum() != 0)) edges.add(new Edge(c, a, i));
    }

    boolean step() {
        budget.checkpoint();
        if (done) return true;
        if (phase == Phase.SUMMARY) return done = computation.step();
        if (memory == 0 && !reserve(4096L + 1024L * size)) return done = true;
        for (int i = 0; i < 32; i++) {
            if (budget.nodes() - started >= allowance) return done = true;
            budget.check();
            switch (phase) {
                case SCAN -> {
                    if (!scan(at++)) return done = true;
                    if (at < size) break;
                    // All achievable outputs are multiples of gcd, including surplus.
                    need = CheckedAmounts.ceilDiv(need, gcd);
                    modulus = output.get(anchor).divide(gcd);
                    if (single.equals(CheckedAmounts.ceilDiv(need.multiply(input.get(anchor)), modulus))) return done = true;
                    start(need.compareTo(modulus) <= 0);
                }
                case EDGES -> {
                    addEdge(at++);
                    if (at == size) phase = Phase.SEARCH;
                }
                case SEARCH -> { if (!advance()) return done = true; }
                case TRACE -> {
                    if (current.previous == null) { releaseGraph(); phase = Phase.BUILD; at = 0; }
                    else {
                        if (current.source >= 0) counts.merge(current.source, BigInteger.ONE, BigInteger::add);
                        current = current.previous;
                    }
                }
                case BUILD -> {
                    var runs = counts.get(at);
                    if (runs != null) {
                        var recipe = sources.get(at).recipe;
                        if (used.isEmpty()) firstCount = runs;
                        used.add(recipe); recipes.put(recipe.id(), recipe);
                        steps.add(PlanStep.batch(recipe.id(), runs));
                    }
                    if (++at == size) {
                        word = FrozenPlanSteps.owned(steps);
                        computation = new SummaryComputation<>(word, recipes, budget);
                        phase = Phase.SUMMARY; return false;
                    }
                }
                default -> throw new IllegalStateException("Unexpected cover phase " + phase);
            }
        }
        return false;
    }

    private boolean advance() {
        if (current != null && at < edges.size()) {
            var edge = edges.get(at++);
            var next = current.state.add(edge.output);
            return relax(direct ? next.min(target) : next.mod(modulus), edge.cost, edge.output, edge.source);
        }
        current = queue.pollFirst(); at = 0;
        if (current == null) return false;
        if (current.state.equals(target)) {
            if (!direct) {
                if (current.net.compareTo(need) > 0) { releaseGraph(); start(true); return true; }
                var anchors = need.subtract(current.net).divide(modulus);
                if (anchors.signum() > 0) counts.put(anchor, anchors);
            }
            phase = Phase.TRACE;
            return true;
        }
        if (direct) return true;
        // Discards commute with every batch. Move them all to the end and
        // skip full periods, which can only increase reduced cost.
        var surplus = current.state.subtract(target).mod(modulus);
        return relax(target, input.get(anchor).multiply(surplus), surplus.negate(), -1);
    }

    private boolean relax(BigInteger state, BigInteger cost, BigInteger gain, int source) {
        var distance = current.cost.add(cost);
        if (distance.compareTo(cutoff) >= 0) return true;
        var proposal = new Label(state, distance, current.net.add(gain), current, source);
        Label old = best.get(state);
        if (old != null && ORDER.compare(old, proposal) <= 0) return true;
        if (old == null) {
            if (!reserve(512)) return false;
            graphBytes += 512;
        } else queue.remove(old);
        best.put(state, proposal); queue.add(proposal);
        return true;
    }

    private boolean reserve(long bytes) {
        if (bytes > available - memory || !budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }
    private void releaseGraph() {
        queue = null; best = null; edges = null; current = null;
        budget.release(graphBytes); memory -= graphBytes; graphBytes = 0;
    }
    boolean exactSameInput() { return true; }
    List<GraphRecipe<K>> bindings() { return used; }
    BigInteger firstCount() { return firstCount; }
    PlanStep word() { return word; }
    SequenceSummary<K> summary() { return computation == null || !done ? null : computation.result(); }
    @Override public void close() {
        if (computation != null) { computation.close(); computation = null; }
        budget.release(memory); memory = 0;
    }
}
