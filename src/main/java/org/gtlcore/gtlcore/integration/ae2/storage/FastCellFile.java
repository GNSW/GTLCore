package org.gtlcore.gtlcore.integration.ae2.storage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.UUID;
import java.util.zip.CRC32C;
import java.util.zip.CheckedOutputStream;

/**
 * One journal per UUID. Keys are defined once, then addressed by a local ID.
 * Values are absolute so replaying a write cannot add the same items twice.
 * Only the writer touches this file after the initial load.
 */
final class FastCellFile {

    record Change(long id, CompoundTag key, BigInteger amount) {}

    private static final int MAGIC = 0x47464332; // GFC2
    private static final int LEGACY = 0x47464331; // GFC1
    private static final int CLEARED = 0x47464330; // GFC0
    private static final int BLOCK_BYTES = 1 << 20;
    private final Path path;
    private long validBytes;
    private long records;
    private boolean legacy;
    private boolean existing;
    private FastCellCheckpoint.Entry staged;
    private final CRC32C stagedChecksum = new CRC32C();

    FastCellFile(Path path) {
        this.path = path;
    }

    Path path() {
        return path;
    }

    Long2ObjectOpenHashMap<Change> readComplete() throws IOException {
        var entries = read();
        if (Files.size(path) != validBytes) throw new IOException("Incomplete fast cell journal " + path);
        return entries;
    }

    Long2ObjectOpenHashMap<Change> read() throws IOException {
        var live = new Long2ObjectOpenHashMap<Change>();
        try (FileChannel file = FileChannel.open(path, StandardOpenOption.READ);
                var in = new DataInputStream(new BufferedInputStream(Channels.newInputStream(file)))) {
            int magic = in.readInt();
            existing = true;
            long size = file.size();
            if (magic == CLEARED && size == Integer.BYTES) {
                validBytes = size;
                records = 0;
                return live;
            }
            legacy = magic == LEGACY;
            if (!legacy && magic != MAGIC) throw new IOException("Unknown fast cell format");
            // An atomically replaced snapshot must be present in full, even when it
            // spans multiple blocks. Only a subsequent append may have a torn tail.
            int initialRecords = legacy ? 1 : in.readInt();
            if (initialRecords <= 0 || !legacy && in.readInt() != ~initialRecords) throw new IOException("Invalid fast cell header");
            long offset = legacy ? Integer.BYTES : 3L * Integer.BYTES;
            int header = legacy ? 8 : 12;
            long count = 0;
            CRC32C crc = new CRC32C();
            // Only an incomplete final block can be discarded. Never overwrite bad checksums.
            while (size - offset >= header) {
                int length = in.readInt();
                int expected = in.readInt();
                if (length <= 0 || !legacy && in.readInt() != ~length) throw new IOException("Invalid fast cell block length");
                if (length > size - offset - header) break;
                byte[] bytes = in.readNBytes(length);
                crc.reset();
                crc.update(bytes);
                if (bytes.length != length || (int) crc.getValue() != expected) throw new IOException("Fast cell checksum mismatch");
                var block = new DataInputStream(new ByteArrayInputStream(bytes));
                while (block.available() != 0) {
                    long id = block.readLong();
                    CompoundTag key = id < 0 ? NbtIo.read(block) : null;
                    int n = block.readInt();
                    if (n <= 0 || n > block.available()) throw new IOException("Invalid fast cell amount");
                    apply(live, new Change(Math.abs(id), key, new BigInteger(1, block.readNBytes(n))));
                    count++;
                }
                offset += header + (long) length;
            }
            if (count < initialRecords) throw new IOException("Incomplete initial fast cell snapshot");
            validBytes = offset;
            records = count;
        }
        return live;
    }

    private static void apply(Long2ObjectOpenHashMap<Change> live, Change change) throws IOException {
        if (change.id <= 0) throw new IOException("Invalid fast cell key ID");
        if (change.amount.signum() == 0) {
            live.remove(change.id);
        } else if (change.key != null) {
            live.put(change.id, change);
        } else {
            Change previous = live.get(change.id);
            if (previous == null) throw new IOException("Missing fast cell key definition");
            live.put(change.id, new Change(change.id, previous.key, change.amount));
        }
    }

    // Keep new data private until the world save. Only the delta is staged for a hot
    // disk, so changing a single amount never requires a copy of the whole file.
    void stage(UUID id, Collection<Change> changes, int liveCount, boolean snapshot) throws IOException {
        Path temp = FastCellCheckpoint.stage(path);
        if (!existing && !Files.notExists(path)) throw new IOException("Unexamined fast cell file " + path);
        if (liveCount == 0) {
            staged = new FastCellCheckpoint.Entry(id, FastCellCheckpoint.RETIRE, 0, 0);
            return;
        }
        if (snapshot || validBytes <= Integer.BYTES || staged == null && compact(liveCount)) {
            if (!snapshot && validBytes > Integer.BYTES) {
                var live = read();
                for (var change : changes) apply(live, change);
                if (liveCount >= 0 && live.size() != liveCount) throw new IOException("Fast cell compaction count mismatch");
                changes = live.values();
            }
            Files.createDirectories(path.getParent());
            stagedChecksum.reset();
            try (var file = FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                var out = new DataOutputStream(new CheckedOutputStream(Channels.newOutputStream(file), stagedChecksum));
                out.writeInt(changes.isEmpty() ? CLEARED : MAGIC);
                if (!changes.isEmpty()) {
                    out.writeInt(changes.size());
                    out.writeInt(~changes.size());
                }
                writeBlocks(out, changes);
                file.force(true);
                validBytes = file.position();
            }
            records = changes.size();
            legacy = false;
            staged = new FastCellCheckpoint.Entry(id, FastCellCheckpoint.REPLACE, validBytes, (int) stagedChecksum.getValue());
            return;
        }
        long offset = staged == null ? validBytes : staged.offset();
        long written = staged == null ? 0 : staged.length();
        try (var output = FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            if (output.size() < written) throw new IOException("Truncated staged fast cell file");
            output.truncate(written).position(written);
            if (staged == null) stagedChecksum.reset();
            writeBlocks(new CheckedOutputStream(Channels.newOutputStream(output), stagedChecksum), changes);
            output.force(true);
            validBytes += output.position() - written;
            records += changes.size();
            staged = new FastCellCheckpoint.Entry(id, offset, output.position(), (int) stagedChecksum.getValue());
        }
    }

    FastCellCheckpoint.Entry staged() {
        return staged;
    }

    void committed() {
        existing = true;
        staged = null;
    }

    private boolean compact(int liveCount) {
        return legacy || liveCount > 0 && validBytes > BLOCK_BYTES && records > 2L * liveCount;
    }

    private static void writeBlocks(OutputStream stream, Collection<Change> changes) throws IOException {
        var out = new DataOutputStream(new BufferedOutputStream(stream));
        var bytes = new ByteArrayOutputStream();
        var block = new DataOutputStream(bytes);
        var crc = new CRC32C();
        var it = changes.iterator();
        while (it.hasNext()) {
            bytes.reset();
            do {
                Change change = it.next();
                block.writeLong(change.key == null ? change.id : -change.id);
                if (change.key != null) NbtIo.write(change.key, block);
                byte[] amount = change.amount.toByteArray();
                block.writeInt(amount.length);
                block.write(amount);
            } while (bytes.size() < BLOCK_BYTES && it.hasNext());
            byte[] payload = bytes.toByteArray();
            crc.reset();
            crc.update(payload);
            out.writeInt(payload.length);
            out.writeInt((int) crc.getValue());
            out.writeInt(~payload.length);
            out.write(payload);
        }
        out.flush();
    }
}
