package org.gtlcore.gtlcore.integration.ae2.graph;

import org.gtlcore.gtlcore.config.ConfigHolder;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftingPlan;
import org.cgse.core.CraftingCostModel;
import org.cgse.core.ExactAmounts;
import org.cgse.core.GraphPlan;
import org.cgse.core.PlanningInventory;
import org.cgse.core.RequestPlanningWork;

import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class AeGraphPlan implements ICraftingPlan {

    private final GraphPlan<AEKey> graph;
    private final Map<String, IPatternDetails> bindings;
    private final Map<AEKey, BigInteger> emitted;
    private final Map<AEKey, BigInteger> providerEmissions;
    private final long bytes;
    private final BigInteger exactBytes;
    private final CraftingCostModel.Mode costMode;
    private final boolean fallback;
    private final boolean useJit;
    private final RequestPlanningWork.ReuseCandidate<AEKey> reuseCandidate;
    private final UUID id = UUID.randomUUID();
    private final Map<String, BigInteger> selectedCounts;
    private final Map<IPatternDetails, Long> selectedPatterns;
    private volatile GraphRingView display;
    private CompletableFuture<GraphRingView> displayWork;

    public AeGraphPlan(GraphPlan<AEKey> graph, Map<String, IPatternDetails> bindings, Set<AEKey> emitable,
                       Map<AEKey, Long> stock) {
        this(graph, bindings, emitable, stock, false);
    }

    public AeGraphPlan(GraphPlan<AEKey> graph, Map<String, IPatternDetails> bindings, Set<AEKey> emitable,
                       Map<AEKey, Long> stock, boolean fallback) {
        this(graph, bindings, emitable, stock, fallback, null);
    }

    public AeGraphPlan(GraphPlan<AEKey> graph, Map<String, IPatternDetails> bindings, Set<AEKey> emitable,
                       Map<AEKey, Long> stock, boolean fallback,
                       RequestPlanningWork.ReuseCandidate<AEKey> reuseCandidate) {
        this(graph, bindings, emitable, stock, fallback, reuseCandidate, stock.entrySet().stream()
                .filter(entry -> entry.getValue() == Long.MAX_VALUE &&
                        PlanningInventory.exactAmount(stock, entry.getKey()).equals(ExactAmounts.LONG_MAX))
                .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet()));
    }

    public AeGraphPlan(GraphPlan<AEKey> graph, Map<String, IPatternDetails> bindings, Set<AEKey> emitable,
                       Map<AEKey, Long> stock, boolean fallback,
                       RequestPlanningWork.ReuseCandidate<AEKey> reuseCandidate, Set<AEKey> impreciseStock) {
        this(graph, bindings, emitable, stock, fallback, reuseCandidate, impreciseStock, false);
    }

    AeGraphPlan(GraphPlan<AEKey> graph, Map<String, IPatternDetails> bindings, Set<AEKey> emitable,
                Map<AEKey, Long> stock, boolean fallback, RequestPlanningWork.ReuseCandidate<AEKey> reuseCandidate,
                Set<AEKey> impreciseStock, boolean useJit) {
        this(graph, bindings, emitable, stock, fallback, reuseCandidate, impreciseStock, useJit, emitable);
    }

    AeGraphPlan(GraphPlan<AEKey> graph, Map<String, IPatternDetails> bindings, Set<AEKey> emitable,
                Map<AEKey, Long> stock, boolean fallback, RequestPlanningWork.ReuseCandidate<AEKey> reuseCandidate,
                Set<AEKey> impreciseStock, boolean useJit, Set<AEKey> providerEmitted) {
        this.useJit = useJit;
        // Unknown saturated storages supply a lower bound only. Exact readers,
        // including a physical inventory of exactly MAX, can establish a deficit.
        for (var entry : graph.missingExact().entrySet()) {
            AEKey key = entry.getKey();
            if (impreciseStock.contains(key) && !emitable.contains(key)) {
                throw new GraphPlanningFailure(GraphPlan.Result.INCOMPLETE_MODEL, GraphPlanningFailure.INVENTORY_PRECISION_LIMIT);
            }
        }
        this.graph = graph;
        this.fallback = fallback;
        this.reuseCandidate = reuseCandidate;
        selectedCounts = graph.patternTimesExact();
        // The catalog also holds unused alternatives and their native NBT.
        // Both the summary and intake read only the selected execution word.
        Map<String, IPatternDetails> handles = new LinkedHashMap<>();
        Map<IPatternDetails, BigInteger> selected = new LinkedHashMap<>();
        selectedCounts.forEach((recipe, count) -> {
            String binding = graph.recipes().get(recipe).binding();
            var pattern = java.util.Objects.requireNonNull(bindings.get(binding), "Missing pattern binding");
            handles.put(binding, pattern);
            selected.merge(pattern, count, BigInteger::add);
        });
        this.bindings = Collections.unmodifiableMap(handles);
        // Pattern definitions can have clustered hash codes (large families of
        // NBT recipes). Map.copyOf's linear probing magnifies those collisions.
        // This map is owned exclusively by the immutable plan; retain its hash
        // table instead of rebuilding a second open-addressed one.
        selectedPatterns = ExactAmounts.longView(selected);
        Map<AEKey, BigInteger> emissions = new LinkedHashMap<>();
        graph.initialExact().forEach((key, amount) -> {
            BigInteger deficit = amount.subtract(PlanningInventory.exactAmount(stock, key));
            if (emitable.contains(key) && deficit.signum() > 0) emissions.put(key, deficit);
        });
        this.emitted = Map.copyOf(emissions);
        // Generated physical stock can look unlimited to planning. Only an
        // AE emitter can cover a deficit by future insertion at submission.
        emissions.keySet().retainAll(providerEmitted);
        providerEmissions = emissions.size() == emitted.size() ? emitted : Map.copyOf(emissions);
        costMode = ConfigHolder.INSTANCE == null ? CraftingCostModel.Mode.LEGACY : ConfigHolder.INSTANCE.ae.ae2GraphByteCostMode;
        this.exactBytes = CraftingCostModel.bytes(graph, costMode, key -> key.getType().getAmountPerByte());
        this.bytes = ExactAmounts.capped(exactBytes);
    }

    public GraphPlan<AEKey> graph() {
        return graph;
    }

    boolean useJit() {
        return useJit;
    }

    public boolean fallback() {
        return fallback;
    }

    public UUID id() {
        return id;
    }

    public synchronized GraphRingView display() {
        if (display == null) display = new GraphRingView(id, graph, ExactAmounts.longView(selectedCounts));
        return display;
    }

    public synchronized CompletableFuture<GraphRingView> displayAsync() {
        if (display != null) return CompletableFuture.completedFuture(display);
        if (displayWork == null) displayWork = CraftingEngineRouter.describe(new GraphRingView.Builder(id, graph, ExactAmounts.longView(selectedCounts)))
                .thenApply(view -> {
                    display = view;
                    return view;
                });
        return displayWork;
    }

    public Map<String, IPatternDetails> bindings() {
        return bindings;
    }

    public Map<AEKey, Long> emitted() {
        return ExactAmounts.longView(emitted);
    }

    Map<AEKey, BigInteger> providerEmissions() {
        return providerEmissions;
    }

    public Map<AEKey, BigInteger> emittedExact() {
        return emitted;
    }

    /**
     * UI-only snapshot for integrations that cast ICraftingPlan to AE's concrete
     * record (notably AE2 Crafting Tree). Never submit this view to a CPU: the
     * original AeGraphPlan retains the verified steps, seeds and execution owner.
     */
    public CraftingPlan summaryView() {
        return new CraftingPlan(finalOutput(), bytes(), simulation(), multiplePaths(),
                usedItems(), emittedItems(), missingItems(), patternTimes());
    }

    @Override
    public GenericStack finalOutput() {
        return new GenericStack(graph.target(), graph.amount());
    }

    @Override
    public long bytes() {
        return bytes;
    }

    public BigInteger exactBytes() {
        return exactBytes;
    }

    public CraftingCostModel.Mode costMode() {
        return costMode;
    }

    public RequestPlanningWork.ReuseCandidate<AEKey> reuseCandidate() {
        return reuseCandidate;
    }

    /** The long UI view must not discount an exact cost larger than Long.MAX_VALUE. */
    public boolean fitsStorage(long available, boolean unbounded) {
        return bytes <= available && (unbounded || exactBytes.compareTo(BigInteger.valueOf(available)) <= 0);
    }

    @Override
    public boolean simulation() {
        return !graph.feasible();
    }

    @Override
    public boolean multiplePaths() {
        return true;
    }

    @Override
    public KeyCounter emittedItems() {
        return counter(emitted());
    }

    @Override
    public KeyCounter missingItems() {
        return counter(graph.missing());
    }

    @Override
    public KeyCounter usedItems() {
        Map<AEKey, BigInteger> used = new LinkedHashMap<>(graph.initialExact());
        emitted.forEach((key, count) -> used.compute(key, (ignored, amount) -> amount.subtract(count)));
        // AE's summary adds missingItems separately. initial is the complete
        // required inventory, so including its missing portion here double-counts it.
        graph.missingExact().forEach((key, count) -> used.compute(key, (ignored, amount) -> amount.subtract(count)));
        return counter(ExactAmounts.longView(used));
    }

    @Override
    public Map<IPatternDetails, Long> patternTimes() {
        return selectedPatterns;
    }

    public static KeyCounter counter(Map<AEKey, Long> amounts) {
        KeyCounter result = new KeyCounter();
        amounts.forEach((key, amount) -> { if (amount > 0) result.add(key, amount); });
        return result;
    }
}
