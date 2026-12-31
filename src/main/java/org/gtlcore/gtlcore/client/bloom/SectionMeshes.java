package org.gtlcore.gtlcore.client.bloom;

import org.gtlcore.gtlcore.GTLCore;

import com.gregtechceu.gtceu.api.block.ActiveBlock;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.joml.Matrix4f;

import java.util.Arrays;
import java.util.BitSet;

/** Render-thread owned. No worker shares a BufferBuilder or accesses a live block entity. */
public final class SectionMeshes {

    private static final byte[] EMPTY = new byte[0];
    private static volatile boolean tracking;

    public static boolean tracking() {
        return tracking;
    }

    private final Long2ObjectOpenHashMap<Entry> entries = new Long2ObjectOpenHashMap<>();
    private final RegionMeshes regions = new RegionMeshes();
    private final TerrainQueue<Entry> pending = new TerrainQueue<>();
    private final ObjectOpenHashSet<Entry> compiling = new ObjectOpenHashSet<>();
    private final ObjectLinkedOpenHashSet<Entry> drawable = new ObjectLinkedOpenHashSet<>();
    private final ObjectLinkedOpenHashSet<Entry> uploads = new ObjectLinkedOpenHashSet<>();
    private Frustum frameFrustum, selectedFrustum;
    private boolean selected;
    private long captureSerial, acceptedBuilds, reusedQuads, staleBuilds;
    private final TerrainModels models = new TerrainModels();
    private final BitSet stale = new BitSet();
    private long scannedBlocks;
    private ClientLevel level;
    private TerrainCapture.Backend terrain;
    private long completedBuilds;
    private int lastDraws;
    private double lastBuildMs;
    private long lastUploadNanos;

    public void setLevel(ClientLevel newLevel) {
        if (newLevel == level) return;
        clear();
        level = newLevel;
        tracking = level != null;
        if (tracking) discoverLoaded();
    }

    public void rebuildAll() {
        ClientLevel previous = level;
        clear();
        level = previous;
        tracking = level != null;
        if (tracking) discoverLoaded();
    }

    private void discoverLoaded() {
        Minecraft mc = Minecraft.getInstance();
        int radius = mc.options.getEffectiveRenderDistance() + 2;
        BlockPos camera = mc.gameRenderer.getMainCamera().getBlockPosition();
        int cx = camera.getX() >> 4, cz = camera.getZ() >> 4;
        // Restore nearby chunks first after enabling local bloom or reloading resources.
        for (int ring = 0; ring <= radius; ring++) {
            for (int x = cx - ring; x <= cx + ring; x++) {
                discover(x, cz - ring);
                if (ring > 0) discover(x, cz + ring);
            }
            for (int z = cz - ring + 1; z < cz + ring; z++) {
                discover(cx - ring, z);
                discover(cx + ring, z);
            }
        }
    }

    private void discover(int x, int z) {
        LevelChunk chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        if (chunk != null) loadChunk(chunk);
    }

    public void loadChunk(LevelChunk chunk) {
        if (level == null || chunk.getLevel() != level) return;
        for (int y = level.getMinSection(); y < level.getMaxSection(); y++) {
            if (!chunk.getSection(y - level.getMinSection()).hasOnlyAir()) {
                dirty(chunk.getPos().x, y, chunk.getPos().z);
            }
        }
    }

    public void unloadChunk(int x, int z) {
        if (level == null) return;
        for (int y = level.getMinSection(); y < level.getMaxSection(); y++) {
            Entry entry = entries.remove(SectionPos.asLong(x, y, z));
            if (entry != null) {
                entry.valid = false;
                pending.remove(entry);
                compiling.remove(entry);
                uploads.remove(entry);
                removeMesh(entry);
                entry.work = null;
            }
        }
    }

    public void dirty(int x, int y, int z) {
        Entry entry = entry(x, y, z);
        if (entry == null) return;
        invalidateCapture(entry);
        entry.capture = null;
        entry.capturedSection = null;
        if (entry.work != null && entry.work.capture != null) entry.work = null;
        entry.invalidateAll();
        queueAgain(entry);
    }

    /** The changed block is serviced before the neighbour/model refresh caused by that change. */
    public void dirtyBlock(int x, int y, int z) {
        dirtyArea(x - 1, y - 1, z - 1, x + 1, y + 1, z + 1);
        Entry entry = entry(x >> 4, y >> 4, z >> 4);
        if (entry == null) return;
        entry.directDirty.set(((y & 15) << 8) | ((z & 15) << 4) | (x & 15));
        queueAgain(entry);
    }

    /** Inclusive block bounds, already expanded by the caller for neighbour-dependent models. */
    public void dirtyArea(int x0, int y0, int z0, int x1, int y1, int z1) {
        if (level == null) return;
        for (int sx = x0 >> 4; sx <= x1 >> 4; sx++) for (int sy = y0 >> 4; sy <= y1 >> 4; sy++)
            for (int sz = z0 >> 4; sz <= z1 >> 4; sz++) {
                Entry e = entry(sx, sy, sz);
                if (e == null) continue;
                invalidateCapture(e);
                if (!e.built && e.work == null && e.capture == null) e.invalidateAll();
                else {
                    int ax = Math.max(0, x0 - sx * 16), bx = Math.min(15, x1 - sx * 16);
                    for (int y = Math.max(0, y0 - sy * 16); y <= Math.min(15, y1 - sy * 16); y++)
                        for (int z = Math.max(0, z0 - sz * 16); z <= Math.min(15, z1 - sz * 16); z++) {
                            int from = (y << 8) + (z << 4) + ax, to = (y << 8) + (z << 4) + bx + 1;
                            e.dirty.set(from, to);
                            e.urgentDirty.set(from, to);
                            if (e.work != null && e.work.capture != null) e.work.capture.local.set(from, to);
                        }
                }
                queueAgain(e);
            }
    }

    private Entry entry(int x, int y, int z) {
        if (level == null || y < level.getMinSection() || y >= level.getMaxSection()) return null;
        long key = SectionPos.asLong(x, y, z);
        Entry existing = entries.get(key);
        if (existing != null) return existing;
        // Terrain/light invalidation includes empty neighbouring sections. They cannot
        // contribute emission and must not fill the initial-build queue in a large base.
        var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        if (chunk == null || chunk.getSection(y - level.getMinSection()).hasOnlyAir()) return null;
        Entry created = new Entry(x, y, z);
        entries.put(key, created);
        return created;
    }

    public void bindTerrain(ClientLevel world, TerrainCapture.Backend backend) {
        if (world == level && terrain != backend) {
            if (terrain != null) detachTerrain(terrain);
            terrain = backend;
        }
    }

    public void detachTerrain(TerrainCapture.Backend backend) {
        if (backend != terrain) return;
        terrain = null;
        for (Entry entry : entries.values()) {
            if (entry.waiting || entry.task != null) {
                invalidateCapture(entry);
                resume(entry);
            }
        }
    }

    public void terrainReady(int x, int y, int z) {
        Entry entry = entries.get(SectionPos.asLong(x, y, z));
        if (entry != null && entry.waiting) resume(entry);
    }

    private void resume(Entry entry) {
        entry.waiting = false;
        if (entry.work != null || entry.capture != null || entry.full || !entry.dirty.isEmpty()) queueAgain(entry);
    }

    /** Called on the render thread when Embeddium snapshots a section. */
    public TerrainCapture beginCapture(int x, int y, int z, TerrainCapture.InFlight task) {
        if (!tracking || !RenderSystem.isOnRenderThread() || level == null) return null;
        long key = SectionPos.asLong(x, y, z);
        Entry entry = entries.get(key);
        if (entry == null) return null;
        var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        if (chunk == null) return null;
        var section = chunk.getSection(y - level.getMinSection());
        if (!(section instanceof SectionRevision revision)) return null;
        entry.waiting = false;
        entry.ticket = ++captureSerial;
        entry.task = task;
        entry.compilingSection = section;
        compiling.add(entry);
        pending.remove(entry);
        return new TerrainCapture(key, entry.ticket, revision.gtlcore$bloomRevision());
    }

    public void acceptCapture(TerrainCapture capture) {
        if (!tracking || !RenderSystem.isOnRenderThread() || level == null) return;
        Entry entry = entries.get(capture.section);
        if (entry == null || entry.ticket != capture.serial) {
            staleBuilds++;
            if (entry != null && entry.waiting) resume(entry);
            return;
        }
        var section = entry.compilingSection;
        invalidateCapture(entry);
        var chunk = level.getChunkSource().getChunk(entry.x, entry.z, ChunkStatus.FULL, false);
        if (chunk == null || chunk.getSection(entry.y - level.getMinSection()) != section || !(section instanceof SectionRevision revision) ||
                revision.gtlcore$bloomRevision() != capture.revision) {
            staleBuilds++;
            dirty(entry.x, entry.y, entry.z);
            return;
        }
        acceptedBuilds++;
        entry.accepted = true;
        // The accepted build covers this whole section, including any partially processed
        // local job. Cancel its pending publication, but retain old pieces for the delta.
        uploads.remove(entry);
        entry.work = null;
        entry.dirty.clear();
        entry.full = false;
        entry.capture = capture;
        entry.capturedSection = section;
        if (capture.positions.isEmpty() && !entry.hasPieces()) {
            entry.capture = null;
            entry.capturedSection = null;
            entry.urgentDirty.clear();
            entry.directDirty.clear();
            entry.built = true;
            completedBuilds++;
            if (entry.geometry != null) uploads.add(entry);
        } else queueAgain(entry);
    }

    private void invalidateCapture(Entry entry) {
        if (entry.task == null) return;
        compiling.remove(entry);
        entry.task = null;
        entry.compilingSection = null;
        entry.ticket = 0;
    }

    private void resumeCancelled() {
        var iterator = compiling.iterator();
        while (iterator.hasNext()) {
            Entry entry = iterator.next();
            if (entry.task.gtlcore$compiling()) continue;
            iterator.remove();
            entry.task = null;
            entry.compilingSection = null;
            entry.ticket = 0;
            resume(entry);
        }
    }

    public void buildSome(Vec3 camera, Frustum frustum) {
        frameFrustum = frustum;
        selectedFrustum = null;
        if (level == null || pending.isEmpty() && uploads.isEmpty() && compiling.isEmpty()) {
            lastBuildMs = 0;
            return;
        }
        long start = System.nanoTime();
        long deadline = start + (long) (BloomConfig.buildBudgetMs() * 1_000_000);
        if (!compiling.isEmpty()) resumeCancelled();
        if (!pending.isEmpty()) pending.reveal(this::visible);
        // Reserve part of the same frame budget for publication. Coalesce all of a section's
        // changes before packing/uploading it, instead of doing that after every 64 blocks.
        long reserve = Math.min((deadline - start) / 3, Math.max(100_000L, lastUploadNanos));
        long buildDeadline = deadline - reserve;
        while (System.nanoTime() < buildDeadline) {
            Entry e = pending.poll();
            if (e == null) break;
            if (!e.valid) continue;
            // Unbuilt terrain cannot contribute to the world pass. Let Embeddium do the
            // work once, then wake on setInfo even when the task predated local mode.
            if (terrain != null && !terrain.gtlcore$built(e.x, e.y, e.z)) {
                e.waiting = true;
                continue;
            }
            if (!pending.isEmpty() && !visible(e) && pending.hasVisible()) {
                pending.offer(e, false);
                continue;
            }
            LevelChunk chunk = level.getChunkSource().getChunk(e.x, e.z, ChunkStatus.FULL, false);
            if (chunk == null) {
                removeMesh(e);
                e.work = null;
                continue;
            }
            try {
                if (e.work != null && (e.work.chunk != chunk || e.work.section != chunk.getSection(e.y - level.getMinSection()))) {
                    // The same coordinates can acquire new storage while a sliced job is suspended.
                    e.work = null;
                    e.full = true;
                }
                if (e.work == null) e.work = new Job(e, chunk);
                Job job = e.work;
                job.absorbUrgent();
                // Bound the scheduling quantum as well as CPU time. Local changes join the
                // current pass at priority; whole-section invalidations retain a later pass.
                for (int steps = 0; steps < 64 && !job.todo.isEmpty() && System.nanoTime() < buildDeadline; steps++)
                    job.step();
                boolean finished = job.todo.isEmpty();
                if (e.geometry != null && e.geometry.changed()) {
                    // First-time terrain can publish too: a completed visible light must not
                    // wait for thousands of unrelated positions in the rest of its section.
                    uploads.add(e);
                }
                if (finished) {
                    e.built = true;
                    e.work = null;
                    completedBuilds++;
                }
                if (e.work != null || !e.dirty.isEmpty()) queueAgain(e);
            } catch (RuntimeException failure) {
                GTLCore.LOGGER.error("Cannot update bloom section {}, {}, {}; next update will retry", e.x, e.y, e.z, failure);
                models.discard();
                removeMesh(e);
                e.work = null;
                e.built = false;
            }
        }
        long uploadStart = System.nanoTime();
        int uploaded = 0;
        while (!uploads.isEmpty() && (uploaded == 0 || System.nanoTime() < deadline)) {
            Entry ready = uploads.removeFirst();
            if (ready.valid) {
                upload(ready);
                uploaded++;
            }
        }
        lastUploadNanos = uploaded == 0 ? 0 : (System.nanoTime() - uploadStart) / uploaded;
        lastBuildMs = (System.nanoTime() - start) / 1_000_000.0;
    }

    private boolean visible(Entry entry) {
        return frameFrustum == null || frameFrustum.isVisible(entry.bounds);
    }

    private void queueAgain(Entry entry) {
        if (entry.valid && !entry.waiting && entry.task == null) {
            if (entry.bucket == entry.priority()) return;
            pending.offer(entry, visible(entry));
        }
    }

    private void upload(Entry e) {
        if (!e.hasPieces()) {
            removeMesh(e);
            return;
        }
        e.geometry.publish(regions, e.x, e.y, e.z);
        drawable.add(e);
        selectedFrustum = null;
    }

    public boolean draw(GlProgram shader, Matrix4f view, Frustum frustum, Vec3 camera) {
        lastDraws = 0;
        if (selectedFrustum != frustum) hasVisibleMeshes(frustum);
        // A frustum may be reused across frames. A selection is valid for this draw
        // only, even if a dormant section changed state without entering the build queue.
        selectedFrustum = null;
        if (!selected) return false;
        shader.matrix("ModelView", view);
        lastDraws = regions.draw(shader, camera);
        return lastDraws > 0;
    }

    public boolean hasMeshes() {
        return !drawable.isEmpty();
    }

    /** Resolve once before depth capture, and reuse this selection in the post pass. */
    public boolean hasVisibleMeshes(Frustum frustum) {
        selectedFrustum = frustum;
        selected = false;
        lastDraws = 0;
        if (drawable.isEmpty()) return false;
        regions.beginFrame();
        for (Entry e : drawable) {
            if (!frustum.isVisible(e.bounds) || terrain != null && !terrain.gtlcore$built(e.x, e.y, e.z)) continue;
            LevelChunk chunk = level.getChunkSource().getChunk(e.x, e.z, ChunkStatus.FULL, false);
            if (chunk == null) continue;
            var section = chunk.getSection(e.y - level.getMinSection());
            if (e.geometry.select(section, stale)) selected = true;
            // A mod can bypass ordinary invalidation. Repair unknown states only once
            // and never enqueue a duplicate if the position is already being rebuilt.
            for (int i = stale.nextSetBit(0); i >= 0; i = stale.nextSetBit(i + 1)) {
                if (e.full || e.dirty.get(i) || e.work != null && e.work.todo.get(i)) continue;
                int x = e.x * 16 + (i & 15), y = e.y * 16 + (i >> 8), z = e.z * 16 + ((i >> 4) & 15);
                dirtyArea(x - 1, y - 1, z - 1, x + 1, y + 1, z + 1);
            }
            stale.clear();
        }
        return selected;
    }

    public int pendingCount() {
        return pending.size() + uploads.size() + compiling.size();
    }

    public long scannedBlocks() {
        return scannedBlocks;
    }

    public long tessellatedBlocks() {
        return models.tessellatedBlocks();
    }

    public long uploadedBytes() {
        return regions.uploadedBytes();
    }

    public long meshAllocations() {
        return regions.allocations();
    }

    public long meshPatches() {
        return regions.patches();
    }

    public String status() {
        long bytes = regions.bytes();
        int meshes = drawable.size();
        int ready = 0, accepted = 0, missing = 0, waiting = 0;
        for (Entry e : entries.values()) {
            if (e.waiting) waiting++;
            if (terrain == null || !terrain.gtlcore$built(e.x, e.y, e.z)) continue;
            ready++;
            if (e.accepted) accepted++;
            if (!e.built && e.bucket < 0 && e.task == null) missing++;
        }
        return String.format(java.util.Locale.ROOT,
                "sections=%d, draws=%d, pending=%d, builds=%d, mesh=%.1f MiB, build/upload CPU=%.2f ms, blocks=%d/%d, GPU allocations/patches=%d/%d, uploaded=%.1f MiB, terrain builds/quads/stale=%d/%d/%d, ready/captured/missing/waiting=%d/%d/%d/%d",
                meshes, lastDraws, pendingCount(), completedBuilds, bytes / 1048576.0, lastBuildMs, tessellatedBlocks(), scannedBlocks,
                meshAllocations(), meshPatches(), uploadedBytes() / 1048576.0, acceptedBuilds, reusedQuads, staleBuilds,
                ready, accepted, missing, waiting);
    }

    public void clear() {
        tracking = false;
        terrain = null;
        models.clear();
        stale.clear();
        for (Entry e : entries.values()) {
            e.valid = false;
            removeMesh(e);
            e.work = null;
        }
        entries.clear();
        pending.clear();
        uploads.clear();
        level = null;
        frameFrustum = selectedFrustum = null;
        selected = false;
        compiling.clear();
        drawable.clear();
        lastDraws = 0;
        acceptedBuilds = reusedQuads = staleBuilds = 0;
        completedBuilds = 0;
        scannedBlocks = 0;
        regions.resetStatistics();
        lastUploadNanos = 0;
        lastBuildMs = 0;
    }

    private void removeMesh(Entry e) {
        if (e.geometry == null) return;
        drawable.remove(e);
        selectedFrustum = null;
        e.geometry.close();
        e.geometry = null;
    }

    private static final class Entry extends TerrainQueue.Node {

        final int x, y, z;
        final AABB bounds;
        final BitSet dirty = new BitSet();
        final BitSet urgentDirty = new BitSet();
        final BitSet directDirty = new BitSet();
        SectionGeometry geometry;
        Job work;
        boolean full, built, accepted, waiting, valid = true;
        long ticket;
        TerrainCapture.InFlight task;
        LevelChunkSection compilingSection, capturedSection;
        TerrainCapture capture;

        boolean hasPieces() {
            return geometry != null && !geometry.isEmpty();
        }

        void invalidateAll() {
            // Waiting for the terrain compiler needs only one flag, not 4096 dirty bits.
            // An existing job can coalesce a new notification as each block is read.
            if (work == null) full = true;
            else dirty.set(0, 4096);
        }

        @Override
        int priority() {
            if (!directDirty.isEmpty() || work != null && !work.direct.isEmpty()) return 0;
            if (!urgentDirty.isEmpty() || work != null && !work.urgent.isEmpty()) return 1;
            // Give visible, partially lit sections a chance to finish before scanning more
            // unrelated terrain. The queue still services the oldest work under contention.
            return capture != null || work != null && (work.capture != null || !built && hasPieces()) ? 2 : 3;
        }

        Entry(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
            // Covers and pipe geometry may extend slightly outside the block.
            bounds = new AABB(x * 16.0 - 1, y * 16.0 - 1, z * 16.0 - 1, x * 16.0 + 17, y * 16.0 + 17, z * 16.0 + 17);
        }
    }

    private final class Job {

        final Entry entry;
        final LevelChunk chunk;
        final LevelChunkSection section;
        final BitSet todo;
        final TerrainCapture capture;
        final BitSet urgent = new BitSet();
        final BitSet direct = new BitSet();
        int scanCursor, selection;
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        Job(Entry entry, LevelChunk chunk) {
            this.entry = entry;
            this.chunk = chunk;
            section = chunk.getSection(entry.y - level.getMinSection());
            // Acceptance and consumption may occur in different frames. Recheck
            // identity, and reject unannounced changes to this snapshot. Notified
            // edits are already included below as local (non-captured) positions.
            if (entry.capture != null && (entry.capturedSection != section || entry.dirty.isEmpty() &&
                    section instanceof SectionRevision revision && revision.gtlcore$bloomRevision() != entry.capture.revision)) {
                entry.capture = null;
                entry.full = true;
                staleBuilds++;
            }
            entry.capturedSection = null;
            if (entry.full) {
                todo = new BitSet(4096);
                todo.set(0, 4096);
                entry.full = false;
            } else todo = (BitSet) entry.dirty.clone();
            capture = entry.capture;
            entry.capture = null;
            if (capture != null) {
                // Only changed positions, previous lights to remove, current visible lights,
                // dormant variants and exceptional model paths require a visit.
                capture.local.or(todo);
                todo.or(capture.positions);
                if (entry.geometry != null) entry.geometry.includeExisting(todo);
            }
            urgent.or(entry.urgentDirty);
            direct.or(entry.directDirty);
            if (capture != null) {
                urgent.and(todo);
                direct.and(todo);
            }
            entry.dirty.clear();
            entry.urgentDirty.clear();
            entry.directDirty.clear();
            // A palette lookup can skip a whole section. Sparse invalidations already
            // identify exactly which positions need testing, often just a few neighbours.
            if (section.hasOnlyAir() || capture == null && (!entry.hasPieces() || todo.nextClearBit(0) >= 4096) &&
                    !section.maybeHas(models::isPotentialCandidate)) {
                if (entry.geometry != null) entry.geometry.clearPieces();
                todo.clear();
                urgent.clear();
                direct.clear();
            }
        }

        void absorbUrgent() {
            // A local state/model-data update must not wait behind the remainder of a
            // pre-existing full section scan. Keep a separate priority set; the normal
            // cursor still advances at least every fourth selection under continuous churn.
            urgent.or(entry.urgentDirty);
            todo.or(entry.urgentDirty);
            direct.or(entry.directDirty);
            todo.or(entry.directDirty);
            entry.urgentDirty.clear();
            entry.directDirty.clear();
        }

        void step() {
            for (int skipped = 0; skipped < 64; skipped++) {
                boolean priority = (++selection & 3) != 0;
                int index = priority ? direct.nextSetBit(0) : -1;
                if (index < 0 && priority) index = urgent.nextSetBit(0);
                if (index < 0) {
                    index = todo.nextSetBit(scanCursor);
                    if (index < 0) index = todo.nextSetBit(0);
                    if (index >= 0) scanCursor = index + 1;
                }
                if (index < 0) return;
                todo.clear(index);
                urgent.clear(index);
                direct.clear(index);
                // Notifications coalesced before this position is read need no second pass.
                entry.dirty.clear(index);
                entry.urgentDirty.clear(index);
                entry.directDirty.clear(index);
                scannedBlocks++;
                int x = index & 15, z = (index >> 4) & 15, y = index >> 8;
                BlockState state = section.getBlockState(x, y, z);
                BlockState current = state;
                boolean compiled = capture != null && !capture.local.get(index);
                var block = compiled ? capture.block(index) : null;
                if (block != null && block.state() != state) compiled = false;
                if (compiled && !(state.getBlock() instanceof ActiveBlock)) {
                    byte[] bytes = block == null ? EMPTY : block.vertices();
                    reusedQuads += bytes.length / 128;
                    install(index, state, null, bytes.length, bytes);
                    continue;
                }
                BlockState alternate = models.alternateState(state);
                if (alternate != null && !state.getValue(ActiveBlock.ACTIVE)) {
                    BlockState swap = state;
                    state = alternate;
                    alternate = swap;
                }
                if (block == null && !models.isCandidate(state) && (alternate == null || !models.isCandidate(alternate))) {
                    if (entry.geometry != null) entry.geometry.remove(index);
                    continue;
                }
                pos.set(entry.x * 16 + x, entry.y * 16 + y, entry.z * 16 + z);
                byte[] captured = block == null ? EMPTY : block.vertices();
                if (compiled) reusedQuads += captured.length / 128;
                byte[] primary = compiled && current == state ? captured : models.vertices(level, chunk, state, pos, x, y, z);
                byte[] secondary = alternate == null ? EMPTY : compiled && current == alternate ? captured : models.vertices(level, chunk, alternate, pos, x, y, z);
                byte[] combined = primary;
                if (secondary.length > 0) {
                    combined = Arrays.copyOf(primary, primary.length + secondary.length);
                    System.arraycopy(secondary, 0, combined, primary.length, secondary.length);
                }
                install(index, state, alternate, primary.length, combined);
                return;
            }
        }

        private void install(int index, BlockState state, BlockState alternate, int primaryBytes, byte[] bytes) {
            if (bytes.length == 0) {
                if (entry.geometry != null) entry.geometry.remove(index);
                return;
            }
            if (entry.geometry == null) entry.geometry = new SectionGeometry();
            entry.geometry.install(index, state, alternate, primaryBytes, bytes);
        }
    }
}
