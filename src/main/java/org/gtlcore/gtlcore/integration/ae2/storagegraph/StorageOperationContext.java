package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import org.gtlcore.gtlcore.integration.ae2.storage.NetworkExtractionCandidates;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-operation state shared by one routed storage graph operation. The context is scoped to the
 * calling thread with a stack-like reuse rule: a nested operation (a subnetwork calling back into
 * the same graph) reuses the outer context instead of planning again, and the context is always
 * cleared in a finally block.
 */
public final class StorageOperationContext {

    private static final ThreadLocal<StorageOperationContext> CURRENT = new ThreadLocal<>();

    private final long operationId;
    private final long graphEpoch;
    private final Actionable mode;
    private final IActionSource actionSource;
    // Allocate only the ledgers written by this operation.
    private Map<SourceId, Boolean> touched;
    private Map<SourceId, Long> consumed;
    private Map<SourceId, Long> inserted;
    private Map<Long, Map<AEKey, Long>> simulatedCanonicalExtract;
    private Map<Long, Map<AEKey, Long>> simulatedCanonicalInsert;
    private long canonicalExtractVisits;
    private long canonicalInsertVisits;
    private int depth;
    private MEStorage extractionRoot;
    private NetworkExtractionCandidates extractionCandidates;
    private PhysicalItemSlotAccounting.Ledger<AEItemKey> itemSlotLedger;

    public void beginRealExtraction(MEStorage network) {
        extractionRoot = network;
    }

    public NetworkExtractionCandidates extractionCandidates(MEStorage network, MEStorage mount, AEKey key) {
        // A flat array of drives cannot revisit another network. Avoid a second cell lookup on that path.
        if (extractionCandidates == null && network == extractionRoot && NetworkExtractionCandidates.canForward(mount)) {
            extractionCandidates = new NetworkExtractionCandidates(this, key);
        }
        return extractionCandidates;
    }

    public PhysicalItemSlotAccounting.Ledger<AEItemKey> itemSlotLedger() {
        if (itemSlotLedger == null) {
            itemSlotLedger = new PhysicalItemSlotAccounting.Ledger<>();
        }
        return itemSlotLedger;
    }

    private StorageOperationContext(long operationId, long graphEpoch, Actionable mode, IActionSource actionSource) {
        this.operationId = operationId;
        this.graphEpoch = graphEpoch;
        this.mode = mode;
        this.actionSource = actionSource;
    }

    public static StorageOperationContext current() {
        return CURRENT.get();
    }

    public static long isolated(java.util.function.LongSupplier probe) {
        StorageOperationContext previous = CURRENT.get();
        CURRENT.set(null);
        try {
            return probe.getAsLong();
        } finally {
            CURRENT.set(previous);
        }
    }

    public static StorageOperationContext begin(Actionable mode, IActionSource actionSource, long graphEpoch) {
        StorageOperationContext existing = CURRENT.get();
        if (existing != null) {
            existing.depth++;
            return existing;
        }
        StorageOperationContext context = new StorageOperationContext(
                System.nanoTime(), graphEpoch, mode, actionSource);
        context.depth = 1;
        CURRENT.set(context);
        return context;
    }

    public static void end(StorageOperationContext context) {
        if (context == null) {
            return;
        }
        if (--context.depth <= 0 && CURRENT.get() == context) {
            // Release all operation state, keeping only the empty ThreadLocal slot for the next call.
            CURRENT.set(null);
        }
    }

    public long operationId() {
        return operationId;
    }

    public long graphEpoch() {
        return graphEpoch;
    }

    public Actionable mode() {
        return mode;
    }

    public IActionSource actionSource() {
        return actionSource;
    }

    public boolean touch(SourceId id) {
        if (touched == null) touched = new HashMap<>();
        return touched.putIfAbsent(id, Boolean.TRUE) == null;
    }

    public boolean visited(SourceId id) {
        return touched != null && touched.containsKey(id);
    }

    public void addConsumed(SourceId id, long amount) {
        if (consumed == null) consumed = new HashMap<>();
        consumed.merge(id, amount, Long::sum);
    }

    public void addInserted(SourceId id, long amount) {
        if (inserted == null) inserted = new HashMap<>();
        inserted.merge(id, amount, Long::sum);
    }

    public long consumed(SourceId id) {
        return consumed == null ? 0L : consumed.getOrDefault(id, 0L);
    }

    public long inserted(SourceId id) {
        return inserted == null ? 0L : inserted.getOrDefault(id, 0L);
    }

    public long usedCanonicalExtract(long canonical, AEKey key) {
        return used(simulatedCanonicalExtract, canonical, key);
    }

    public void recordUsedCanonicalExtract(long canonical, AEKey key, long amount) {
        simulatedCanonicalExtract = recordSimulated(simulatedCanonicalExtract, canonical, key, amount);
    }

    public long usedCanonicalInsert(long canonical, AEKey key) {
        return used(simulatedCanonicalInsert, canonical, key);
    }

    public void recordUsedCanonicalInsert(long canonical, AEKey key, long amount) {
        simulatedCanonicalInsert = recordSimulated(simulatedCanonicalInsert, canonical, key, amount);
    }

    public long canonicalVisits(boolean insert) {
        return insert ? canonicalInsertVisits : canonicalExtractVisits;
    }

    public void markCanonicalVisit(boolean insert) {
        if (insert) {
            canonicalInsertVisits++;
        } else {
            canonicalExtractVisits++;
        }
    }

    private static long used(Map<Long, Map<AEKey, Long>> used, long source, AEKey key) {
        if (used == null) return 0L;
        Map<AEKey, Long> byKey = used.get(source);
        return byKey == null ? 0L : byKey.getOrDefault(key, 0L);
    }

    private static Map<Long, Map<AEKey, Long>> recordSimulated(Map<Long, Map<AEKey, Long>> simulated,
                                                               long source, AEKey key, long amount) {
        if (amount <= 0L) return simulated;
        if (simulated == null) simulated = new HashMap<>();
        simulated.computeIfAbsent(source, ignored -> new HashMap<>()).merge(key, amount, Long::sum);
        return simulated;
    }

    public long totalConsumed() {
        if (consumed == null) return 0L;
        long total = 0L;
        for (long value : consumed.values()) {
            total = StorageGraphManager.saturatingAdd(total, value);
        }
        return total;
    }

    public long totalInserted() {
        if (inserted == null) return 0L;
        long total = 0L;
        for (long value : inserted.values()) {
            total = StorageGraphManager.saturatingAdd(total, value);
        }
        return total;
    }
}
