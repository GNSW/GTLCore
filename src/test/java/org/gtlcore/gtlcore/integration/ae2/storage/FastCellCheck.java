package org.gtlcore.gtlcore.integration.ae2.storage;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import appeng.api.stacks.*;

import java.io.*;
import java.math.BigInteger;
import java.nio.file.*;
import java.util.*;

/** Standalone journal and arithmetic regression with deterministic random operations. */
public final class FastCellCheck {

    static final BigInteger ONE = BigInteger.ONE;
    static final BigInteger MAX = BigInteger.valueOf(Long.MAX_VALUE);
    static final BigInteger LIMIT = ONE.shiftLeft(127);
    static final ResourceLocation ID = new ResourceLocation("test", "key");
    static final AEKeyType TYPE = new AEKeyType(ID, Key.class, null) {

        public AEKey readFromPacket(FriendlyByteBuf in) {
            throw new UnsupportedOperationException();
        }

        public AEKey loadKeyFromTag(CompoundTag tag) {
            return key(tag);
        }
    };
    static int writes;

    static class Key extends AEKey {

        final int id;

        Key(int id) {
            this.id = id;
        }

        public AEKeyType getType() {
            return TYPE;
        }

        public AEKey dropSecondary() {
            return this;
        }

        public CompoundTag toTag() {
            writes++;
            var t = new CompoundTag();
            t.putInt("test", id);
            return t;
        }

        public Object getPrimaryKey() {
            return this;
        }

        public ResourceLocation getId() {
            return ID;
        }

        public void writeToPacket(FriendlyByteBuf out) {}

        protected Component computeDisplayName() {
            return null;
        }

        public void addDrops(long n, List<ItemStack> l, Level w, BlockPos p) {}

        public boolean equals(Object o) {
            return o instanceof Key k && id == k.id;
        }

        public int hashCode() {
            return id;
        }
    }

    static Key key(CompoundTag tag) {
        return new Key(tag.getInt("test"));
    }

    static void save(FastCellFile file, FastCellContents c) throws Exception {
        boolean snap = c.needsSnapshot();
        var batch = c.drain(Integer.MAX_VALUE);
        write(file, batch, c.size(), snap);
    }

    static void write(FastCellFile file, Collection<FastCellFile.Change> changes, int count, boolean snapshot) throws Exception {
        var path = file.path();
        var name = path.getFileName().toString();
        file.stage(UUID.fromString(name.substring(0, name.length() - 4)), changes, count, snapshot);
        var batch = new FastCellCheckpoint(path.getParent());
        batch.prepare(List.of(file.staged()));
        batch.recover();
        file.committed();
    }

    static FastCellContents load(Path path) throws Exception {
        var d = new FastCellContents();
        d.load(new FastCellFile(path).read().values(), FastCellCheck::key);
        return d;
    }

    static void eq(Object a, Object b) {
        if (!Objects.equals(a, b)) throw new AssertionError("expected " + a + ", got " + b);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("gtl-fast-cell-fixture");
        var p = root.resolve(UUID.randomUUID() + ".gfc");
        var f = new FastCellFile(p);
        var a = new Key(1);
        var b = new Key(2);
        var c = new FastCellContents();
        var old = new InfinityCellDataStorage(true);
        old.stackKeys.add(a.toTagGeneric());
        old.stackKeys.add(b.toTagGeneric());
        old.stackKeys.add(a.toTagGeneric());
        old.amounts.add(new LongArrayTag(new long[] { Long.MAX_VALUE, -1 }));
        old.amounts.add(new LongArrayTag(new long[] { 0, 1 }));
        old.amounts.add(new LongArrayTag(new long[] { 0, 2 }));
        old.totalAmount = 123;
        c.migrate(InfinityCellDataStorage.fromNbt(old.toNbt()), FastCellCheck::key);
        eq(LIMIT.add(ONE), c.exact(a));
        eq(ONE, c.exact(b));
        eq(2, c.size());
        save(f, c);
        c = load(p);
        eq(LIMIT.add(ONE), c.exact(a));
        eq(1L, c.extract(b, Long.MAX_VALUE, false));
        eq(ONE, c.exact(b));
        c.extract(a, 2, true);
        eq(LIMIT.subtract(ONE), c.exact(a));
        c.insert(a, 1);
        eq(LIMIT, c.exact(a));
        c.extract(b, Long.MAX_VALUE, true);
        eq(1, c.size());
        var copy = new FastCellContents();
        copy.copyFrom(c);
        copy.insert(a, 4);
        eq(LIMIT, c.exact(a));
        save(f, c);
        var saved = load(p);
        eq(LIMIT, saved.exact(a));
        eq(1, saved.size());
        System.out.println("PASS legacy, canonical key merge, signed 128-bit rollover, demotion, simulation, deletion, independent copy");
        var large = root.resolve(UUID.randomUUID() + ".gfc");
        var lf = new FastCellFile(large);
        var data = new FastCellContents();
        // Just over one block, enough to require a second snapshot block and compaction.
        final int n = 22000, repeats = 4096;
        for (int i = 0; i < n; i++) data.insert(new Key(i), Long.MAX_VALUE);
        save(lf, data);
        long initial = Files.size(large);
        writes = 0;
        long start = System.nanoTime();
        for (int i = 0; i < repeats; i++) data.insert(a, Long.MAX_VALUE);
        long ms = (System.nanoTime() - start) / 1000000;
        var one = data.drain(Integer.MAX_VALUE);
        eq(1, one.size());
        eq(0, writes);
        eq(null, one.get(0).key());
        write(lf, one, data.size(), false);
        var expected = MAX.multiply(BigInteger.valueOf(1L + repeats));
        eq(expected, load(large).exact(a));
        System.out.println("PASS " + n + " types, " + repeats + " x Long.MAX_VALUE in " + ms + "ms (memory counter), changed records=1, key serializations=0, journal growth=" + (Files.size(large) - initial) + " bytes");
        for (int j = 0; j < n; j++) data.insert(new Key(j), 1);
        save(lf, data);
        long before = Files.size(large);
        for (int j = 0; j < n; j++) data.insert(new Key(j), 1);
        data.insert(a, 3);
        save(lf, data);
        if (Files.size(large) >= before) throw new AssertionError("compaction did not shrink");
        eq(expected.add(BigInteger.valueOf(5)), load(large).exact(a));
        System.out.println("PASS compaction bytes=" + before + " -> " + Files.size(large));
        try (var r = new RandomAccessFile(large.toFile(), "rw")) {
            r.setLength(r.length() - 1);
        }
        try {
            load(large);
            throw new AssertionError("accepted a truncated multi-block snapshot");
        } catch (IOException expectedError) {
            eq("Incomplete initial fast cell snapshot", expectedError.getMessage());
        }
        long valid = Files.size(p);
        Files.write(p, new byte[] { 0, 0, 0, 40, 0, 0, 0, 0, 1, 2 }, StandardOpenOption.APPEND);
        var recovery = new FastCellFile(p);
        eq(LIMIT, recovery.read().get(1L).amount());
        c.insert(a, 23);
        save(recovery, c);
        eq(LIMIT.add(BigInteger.valueOf(23)), load(p).exact(a));
        try (var r = new RandomAccessFile(p.toFile(), "rw")) {
            r.seek(valid + 4);
            r.writeInt(123);
        }
        try {
            load(p);
            throw new AssertionError("checksum not checked");
        } catch (IOException expectedError) {
            eq("Fast cell checksum mismatch", expectedError.getMessage());
        }
        System.out.println("PASS torn append recovery and checksum refusal");
        var small = new FastCellContents();
        small.insert(a, Long.MAX_VALUE);
        small.insert(b, 1);
        small.extract(a, Long.MAX_VALUE, true);
        eq(1d, small.total());
        KeyCounter out = new KeyCounter();
        small.append(out);
        eq(1L, out.get(b));
        small.insert(b, Long.MAX_VALUE);
        out = new KeyCounter();
        small.append(out);
        eq(Long.MAX_VALUE, out.get(b));
        eq(MAX.add(ONE), small.exact(b));
        small.extract(b, Long.MAX_VALUE, true);
        small.extract(b, 1, true);
        out = new KeyCounter();
        small.append(out);
        eq(0L, out.get(b));
        System.out.println("PASS stored total precision and AE2 counter refresh");
        Path q = root.resolve(UUID.randomUUID() + ".gfc");
        var rf = new FastCellFile(q);
        var current = new FastCellContents();
        var random = new Random(1337);
        Map<Integer, BigInteger> reference = new HashMap<>();
        for (int round = 0; round < 12; round++) {
            for (int i = 0; i < 500; i++) {
                int id = random.nextInt(1000);
                var k = new Key(id);
                long delta = random.nextBoolean() ? Long.MAX_VALUE : random.nextLong(1, Long.MAX_VALUE);
                var original = reference.getOrDefault(id, BigInteger.ZERO);
                if (random.nextBoolean()) {
                    current.insert(k, delta);
                    reference.put(id, original.add(BigInteger.valueOf(delta)));
                } else {
                    var want = original.min(BigInteger.valueOf(delta));
                    eq(want.longValueExact(), current.extract(k, delta, true));
                    var left = original.subtract(want);
                    if (left.signum() == 0) reference.remove(id);
                    else reference.put(id, left);
                }
            }
            var part = current.drain(81);
            if (part.size() > 81) throw new AssertionError("limit");
            if (!part.isEmpty()) write(rf, part, current.changed() ? -1 : current.size(), false);
            if (round % 4 == 3) {
                var unvisited = new HashMap<>(reference);
                current.transferEntries().forEachRemaining(e -> {
                    var expectedAmount = unvisited.remove(((Key) e.getKey()).id);
                    eq(expectedAmount.min(MAX).longValueExact(), e.getLongValue());
                });
                eq(true, unvisited.isEmpty());
                save(rf, current);
                current = load(q);
                eq(reference.size(), current.size());
                for (var entry : reference.entrySet()) eq(entry.getValue(), current.exact(new Key(entry.getKey())));
            }
        }
        System.out.println("PASS 6000 randomized insert/extract operations, partial batches, 3 reloads");
        checkpoint(Files.createDirectories(root.resolve("data/gtlcore/fast_infinity_cells")), a);
        for (var file : List.of(p, large, q, root)) Files.delete(file);
    }

    private static void checkpoint(Path dir, Key key) throws Exception {
        UUID source = UUID.randomUUID(), destination = UUID.randomUUID(), cleared = UUID.randomUUID();
        var from = dir.resolve(source + ".gfc");
        var to = dir.resolve(destination + ".gfc");
        var old = dir.resolve(cleared + ".gfc");
        var initial = new FastCellContents();
        initial.insert(key, 90);
        var first = new FastCellFile(from);
        save(first, initial);
        Files.copy(from, old);
        var drain = new FastCellFile(old);
        drain.read();
        long original = Files.size(from);
        var batch = new FastCellCheckpoint(dir);
        var second = new FastCellFile(to);
        first.stage(source, List.of(new FastCellFile.Change(1, null, BigInteger.valueOf(30))), 1, false);
        second.stage(destination, List.of(new FastCellFile.Change(1, key.toTagGeneric(), BigInteger.valueOf(150))), 1, false);
        drain.stage(cleared, List.of(), 0, false);
        // Before publication no part of the transfer or retirement may be visible.
        var players = Files.createDirectory(dir.getParent().getParent().getParent().resolve("playerdata"));
        var player = Files.write(players.resolve(UUID.randomUUID() + ".dat"), new byte[] { 0, 1 });
        var temp = Files.write(players.resolve("replacement.dat"), new byte[] { 0, 2 });
        batch.prepare(List.of(first.staged(), second.staged(), drain.staged()), player, temp);
        var backup = Files.move(player, players.resolve(player.getFileName() + "_old"));
        new FastCellCheckpoint(dir).open(false);
        eq(-1L, Files.mismatch(backup, player));
        Files.delete(backup);
        batch.prepare(List.of(first.staged(), second.staged(), drain.staged()), player, temp);
        new FastCellCheckpoint(dir).open(false);
        eq(BigInteger.valueOf(90), load(from).exact(key));
        eq(BigInteger.valueOf(90), load(old).exact(key));
        eq(false, Files.exists(to));
        batch.prepare(List.of(first.staged(), second.staged(), drain.staged()));
        // Stop after publishing a snapshot, a torn append and part of the retired index.
        Files.move(FastCellCheckpoint.stage(to), to);
        Files.write(from, new byte[] { 1, 2, 3 }, StandardOpenOption.APPEND);
        Files.write(dir.resolve("retired"), new byte[7]);
        var manifest = Files.readAllBytes(dir.resolve("commit"));
        var bad = manifest.clone();
        bad[12] ^= 1;
        Files.write(dir.resolve("commit"), bad);
        try {
            new FastCellCheckpoint(dir).open(false);
            throw new AssertionError("damaged commit accepted");
        } catch (IOException expected) {
            eq(original + 3, Files.size(from));
        }
        Files.write(dir.resolve("commit"), manifest);
        var delta = FastCellCheckpoint.stage(from);
        var intact = Files.readAllBytes(delta);
        var corrupt = intact.clone();
        corrupt[corrupt.length - 1] ^= 1;
        Files.write(delta, corrupt);
        try {
            new FastCellCheckpoint(dir).open(false);
            throw new AssertionError("damaged delta accepted");
        } catch (IOException expected) {
            eq(true, expected.getMessage().contains("stage checksum mismatch"));
            eq(7L, Files.size(dir.resolve("retired")));
        }
        Files.write(delta, intact);
        var recovered = new FastCellCheckpoint(dir);
        recovered.open(false);
        eq(true, recovered.retired(cleared));
        eq(false, Files.exists(old));
        eq(BigInteger.valueOf(30), load(from).exact(key));
        eq(BigInteger.valueOf(150), load(to).exact(key));
        eq(original + first.staged().length(), Files.size(from));
        new FastCellCheckpoint(dir).open(false);
        eq(20L, Files.size(dir.resolve("retired")));
        var resumed = new FastCellFile(from);
        resumed.readComplete();
        resumed.stage(source, List.of(new FastCellFile.Change(1, null, BigInteger.TEN)), 1, false);
        recovered.prepare(List.of(resumed.staged()), player, temp);
        Files.write(player, new byte[] { 0, 3 });
        try {
            new FastCellCheckpoint(dir).open(false);
            throw new AssertionError("unrecognized player save accepted");
        } catch (IOException expected) {
            eq(true, expected.getMessage().contains("Ambiguous player save"));
            eq(BigInteger.valueOf(30), load(from).exact(key));
        }
        Files.move(temp, player, StandardCopyOption.REPLACE_EXISTING);
        new FastCellCheckpoint(dir).open(false);
        eq(BigInteger.TEN, load(from).exact(key));
        for (var file : List.of(player, players, from, to, dir.resolve("retired"), dir, dir.getParent(), dir.getParent().getParent())) Files.delete(file);
        System.out.println("PASS interrupted multi-cell checkpoint, torn append, retirement, damaged stage, old/new/ambiguous player saves");
    }
}
