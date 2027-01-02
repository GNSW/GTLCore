package org.gtlcore.gtlcore.client.bloom;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;

/**
 * Geometry only exists for sections with emission. Changes accumulate on the CPU
 * while visibility continues to use the last published pieces and slot offsets.
 */
final class SectionGeometry implements AutoCloseable {

    // Both state variants share a slot. Either variant can have zero vertices.
    private record Piece(int index, BlockState state, BlockState alternate, int primaryBytes, byte[] vertices) {}

    private static final Comparator<Piece> BY_INDEX = Comparator.comparingInt(Piece::index);
    private final Int2ObjectOpenHashMap<Piece> pieces = new Int2ObjectOpenHashMap<>(0);
    private final BitSet occupied = new BitSet();
    private final BitSet modified = new BitSet();
    private boolean reindex;
    private RegionMeshes.Slice mesh;
    private VertexSlots slots;
    private int capacity;
    private Piece[] uploaded;
    private int size;
    private int[] counts;
    private long[] offsets;
    private int ranges;
    private LevelChunkSection drawnSection;
    private long drawnRevision;

    boolean isEmpty() {
        return pieces.isEmpty();
    }

    boolean changed() {
        return reindex || !modified.isEmpty();
    }

    void includeExisting(BitSet todo) {
        todo.or(occupied);
    }

    void clearPieces() {
        if (pieces.isEmpty()) return;
        pieces.clear();
        occupied.clear();
        modified.clear();
        reindex = true;
    }

    void remove(int index) {
        if (pieces.remove(index) == null) return;
        occupied.clear(index);
        modified.clear(index);
        reindex = true;
    }

    void install(int index, BlockState state, BlockState alternate, int primaryBytes, byte[] vertices) {
        Piece previous = pieces.get(index);
        if (previous == null) {
            occupied.set(index);
            reindex = true;
        } else if (previous.state == state && previous.alternate == alternate && previous.primaryBytes == primaryBytes &&
                Arrays.equals(previous.vertices, vertices))
            return;
        pieces.put(index, new Piece(index, state, alternate, primaryBytes, vertices));
        modified.set(index);
    }

    void publish(RegionMeshes regions, int x, int y, int z) {
        if (mesh != null) {
            for (int i = modified.nextSetBit(0); i >= 0; i = modified.nextSetBit(i + 1)) {
                slots.reserve(i, pieces.get(i).vertices.length);
            }
        }
        // Keep spatial order without sorting a hash map on every insertion or removal.
        if (reindex) {
            int count = pieces.size();
            if (uploaded == null || count > uploaded.length) {
                int length = Math.min(4096, Math.max(count, size + (size >> 1)));
                uploaded = new Piece[length];
                counts = new int[length];
                offsets = new long[length];
            } else if (count < size) {
                Arrays.fill(uploaded, count, size, null);
            }
            size = count;
            int slot = 0;
            for (int i = occupied.nextSetBit(0); i >= 0; i = occupied.nextSetBit(i + 1)) {
                uploaded[slot++] = pieces.get(i);
            }
        } else {
            for (int i = modified.nextSetBit(0); i >= 0; i = modified.nextSetBit(i + 1)) {
                Piece piece = pieces.get(i);
                uploaded[Arrays.binarySearch(uploaded, 0, size, piece, BY_INDEX)] = piece;
            }
        }
        if (mesh == null || slots.used() > capacity) repack(regions, x, y, z);
        else if (!modified.isEmpty()) patch();
        drawnSection = null;
        modified.clear();
        reindex = false;
    }

    private void repack(RegionMeshes regions, int x, int y, int z) {
        // Compact dead slots first. Try to extend into an adjacent gap before moving.
        slots = new VertexSlots();
        for (int i = 0; i < size; i++) slots.reserve(uploaded[i].index, uploaded[i].vertices.length);
        capacity = Math.max(1024, capacity);
        while (capacity < slots.used()) capacity = Math.multiplyExact(capacity, 2);
        ByteBuffer vertices = MemoryUtil.memAlloc(slots.used());
        try {
            for (int i = 0; i < size; i++) vertices.put(uploaded[i].vertices);
            vertices.flip();
            if (mesh != null && mesh.grow(capacity)) {
                mesh.updateVertices(0, vertices);
            } else {
                var next = regions.upload(x, y, z, capacity, vertices);
                if (mesh != null) mesh.close();
                mesh = next;
            }
        } finally {
            MemoryUtil.memFree(vertices);
        }
    }

    private void patch() {
        int n = modified.cardinality();
        if (n == 1) {
            // Single-block updates need no list, comparator or run detection.
            Piece piece = pieces.get(modified.nextSetBit(0));
            ByteBuffer vertices = MemoryUtil.memAlloc(piece.vertices.length);
            try {
                mesh.updateVertices(slots.offset(piece.index), vertices.put(piece.vertices).flip());
            } finally {
                MemoryUtil.memFree(vertices);
            }
            return;
        }
        var changed = new ArrayList<Piece>(n);
        for (int i = modified.nextSetBit(0); i >= 0; i = modified.nextSetBit(i + 1)) {
            changed.add(pieces.get(i));
        }
        changed.sort(Comparator.comparingInt(piece -> slots.offset(piece.index)));
        int largest = 0, run = 0, end = -1;
        for (Piece piece : changed) {
            int offset = slots.offset(piece.index);
            run = (offset == end ? run : 0) + piece.vertices.length;
            end = offset + piece.vertices.length;
            largest = Math.max(largest, run);
        }
        ByteBuffer vertices = MemoryUtil.memAlloc(largest);
        try {
            int first = slots.offset(changed.get(0).index);
            for (Piece piece : changed) {
                int offset = slots.offset(piece.index);
                if (offset != first + vertices.position()) {
                    mesh.updateVertices(first, vertices.flip());
                    vertices.clear();
                    first = offset;
                }
                vertices.put(piece.vertices);
            }
            mesh.updateVertices(first, vertices.flip());
        } finally {
            MemoryUtil.memFree(vertices);
        }
    }

    boolean select(LevelChunkSection section, BitSet stale) {
        boolean changed = drawnSection != section || !(section instanceof SectionRevision revision) ||
                drawnRevision != revision.gtlcore$bloomRevision();
        if (changed) updateRanges(section, stale);
        if (ranges == 0) return false;
        mesh.select(counts, offsets, ranges, changed);
        return true;
    }

    /** Rebuild selection only on a state/storage change; geometry stays resident on the GPU. */
    private void updateRanges(LevelChunkSection section, BitSet stale) {
        ranges = 0;
        int first = 0, count = 0, end = 0;
        for (int j = 0; j < size; j++) {
            Piece piece = uploaded[j];
            int i = piece.index;
            BlockState current = section.getBlockState(i & 15, i >> 8, (i >> 4) & 15);
            boolean primary = current == piece.state;
            boolean known = primary || current == piece.alternate;
            int bytes = primary ? piece.primaryBytes : known ? piece.vertices.length - piece.primaryBytes : 0;
            int length = bytes / 128 * 6;
            int offset = (slots.offset(i) + (primary ? 0 : piece.primaryBytes)) / 128 * 6;
            if (!known || length == 0) {
                // The displayed mesh may lag even if a mod bypassed renderer invalidation.
                // Suppress just this old block now; do not wait for a rebuild or blank the
                // entire section. Unchanged neighbours keep their bloom and one draw batch.
                if (count > 0) {
                    counts[ranges] = count;
                    offsets[ranges++] = (long) first * 4;
                    count = 0;
                }
                // A newer pending CPU piece already takes care of the repair.
                if (!known && pieces.get(i) == piece) stale.set(i);
            } else {
                if (count > 0 && offset != end) {
                    counts[ranges] = count;
                    offsets[ranges++] = (long) first * 4;
                    count = 0;
                }
                if (count == 0) first = offset;
                count += length;
                end = offset + length;
            }
        }
        if (count > 0) {
            counts[ranges] = count;
            offsets[ranges++] = (long) first * 4;
        }
        drawnSection = section;
        if (section instanceof SectionRevision revision) drawnRevision = revision.gtlcore$bloomRevision();
    }

    @Override
    public void close() {
        if (mesh != null) mesh.close();
    }
}
