package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

import java.lang.ref.WeakReference;
import java.util.BitSet;
import java.util.Set;

/**
 * One observation of the sources without a usable delta stream. Preserve the independent
 * sum and opaque lower bound separately: max(indexed + polled, opaque) is not additive.
 * The initial sample is taken during the original service scan, without a second read.
 */
public final class StoragePoll {

    // Positions are local to a single immutable snapshot. Do not retain its networks.
    private final WeakReference<StorageGraphSnapshot> owner;
    final BitSet indexed;
    final KeyCounter known = new KeyCounter();
    KeyCounter opaque;
    boolean observed;
    private StorageReadCheck check;

    public StoragePoll(WeakReference<StorageGraphSnapshot> owner, BitSet indexed) {
        this.owner = owner;
        this.indexed = indexed;
    }

    boolean matches(StorageGraphSnapshot graph) {
        return owner.get() == graph;
    }

    public StoragePoll next(StorageGraphSnapshot graph) {
        var sample = new StoragePoll(owner, indexed);
        sample.check = StorageReadCheck.capture(sample.known, sample,
                () -> new StorageGraphRead(graph).fill(null, sample.known, null, false));
        return sample;
    }

    public boolean observed() {
        return observed;
    }

    public StorageReadCheck check() {
        return check;
    }

    public long known(AEKey key) {
        return known.get(key);
    }

    public long opaque(AEKey key) {
        return opaque == null ? 0 : opaque.get(key);
    }

    public void collectChanges(StoragePoll previous, Set<AEKey> dirty) {
        compare(previous.known, known, dirty);
        compare(previous.opaque, opaque, dirty);
    }

    private static void compare(KeyCounter before, KeyCounter after, Set<AEKey> dirty) {
        if (before != null) {
            for (var entry : before) {
                if (after == null || after.get(entry.getKey()) != entry.getLongValue()) dirty.add(entry.getKey());
            }
        }
        if (after != null) {
            for (var entry : after) {
                if (before == null || before.get(entry.getKey()) == 0) dirty.add(entry.getKey());
            }
        }
    }
}
