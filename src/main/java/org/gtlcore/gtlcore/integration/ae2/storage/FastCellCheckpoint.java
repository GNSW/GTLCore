package org.gtlcore.gtlcore.integration.ae2.storage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32C;

import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;

/** Single-writer redo log. A player-bound batch is promoted only after vanilla replaces the file. */
final class FastCellCheckpoint {

    private static final int MAGIC = 0x47464343;
    private static final int PLAYER_MAGIC = 0x47464350;
    private static final int PLAYER_BYTES = 40;
    private static final int ENTRY_BYTES = 36;
    private static final int RETIRED_BYTES = 20;
    static final long REPLACE = -1, RETIRE = -2;

    record Entry(UUID id, long offset, long length, int checksum) {}

    private final Path directory;
    private final Path commit;
    private final Path playerPending;
    private final Path players;
    private final Path retired;
    private boolean verified;

    // If fsync fails after unlinking the manifest, retry only that last barrier.
    // Missing manifests without such an in-memory receipt still fail closed.
    private record Completion(boolean applied, List<UUID> drains, List<Entry> entries) {}

    private Completion finishing;
    private final byte[] buffer = new byte[64 * 1024];
    private final Set<UUID> cleared = java.util.concurrent.ConcurrentHashMap.newKeySet();

    FastCellCheckpoint(Path directory) {
        this.directory = directory;
        commit = directory.resolve("commit");
        playerPending = directory.resolve("player.pending");
        players = directory.resolve("../../../playerdata").toAbsolutePath().normalize();
        retired = directory.resolve("retired");
    }

    static Path stage(Path file) {
        return file.resolveSibling(file.getFileName() + ".stage");
    }

    boolean retired(UUID id) {
        return cleared.contains(id);
    }

    boolean hasPendingPlayer() {
        return !Files.notExists(playerPending);
    }

    Path playerPath(UUID id) {
        return players.resolve(id + ".dat");
    }

    void open(boolean readOnly) throws IOException {
        if (readOnly) {
            if (!Files.notExists(commit) || hasPendingPlayer()) throw new IOException("Recover the interrupted fast cell save before exporting");
        } else if (!Files.notExists(commit) || hasPendingPlayer()) {
            recover();
            cleared.clear();
        }
        try (var in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(retired)))) {
            long size = Files.size(retired);
            if (size % RETIRED_BYTES != 0) throw new IOException("Truncated retired fast cell index");
            for (long i = 0; i < size; i += RETIRED_BYTES) {
                UUID id = new UUID(in.readLong(), in.readLong());
                if (in.readInt() != checksum(id) || !cleared.add(id)) throw new IOException("Invalid retired fast cell index");
            }
        } catch (NoSuchFileException missing) {
            // First use or a world containing only the older GFC0 markers.
        }
    }

    private static int checksum(UUID id) {
        var crc = new CRC32C();
        crc.update(ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array());
        return (int) crc.getValue();
    }

    void prepare(Collection<Entry> entries) throws IOException {
        prepare(entries, null, null);
    }

    private record PlayerFile(long size, int crc) {

        void write(DataOutputStream out) throws IOException {
            out.writeLong(size);
            out.writeInt(crc);
        }
    }

    private PlayerFile fingerprint(Path path) throws IOException {
        return Files.notExists(path) ? new PlayerFile(-1L, 0) : new PlayerFile(Files.size(path), checksum(path));
    }

    // Vanilla renames the old file to .dat_old before it moves the new file
    // into place. A crash between those moves must not create a fresh player.
    private PlayerFile currentPlayer(UUID id, PlayerFile before) throws IOException {
        Path player = playerPath(id);
        var actual = fingerprint(player);
        if (actual.size != -1 || before.size == -1) return actual;
        Path backup = players.resolve(id + ".dat_old");
        if (!before.equals(fingerprint(backup))) return actual;
        Path temp = Files.createTempFile(players, id + "-", ".restore");
        try {
            Files.copy(backup, temp, REPLACE_EXISTING);
            if (!before.equals(fingerprint(temp))) throw new IOException("Changed player backup for " + id);
            try (var file = FileChannel.open(temp, WRITE)) {
                file.force(true);
            }
            Files.move(temp, player, ATOMIC_MOVE);
            forceDirectory(players);
            return before;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    void prepare(Collection<Entry> entries, Path player, Path replacement) throws IOException {
        Files.createDirectories(directory);
        if (finishing != null || !Files.notExists(commit) || hasPendingPlayer()) throw new IOException("Unfinished fast cell commit");
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(player == null ? MAGIC : PLAYER_MAGIC);
        if (player != null) {
            String name = player.getFileName().toString();
            UUID id = UUID.fromString(name.substring(0, name.length() - 4));
            if (!playerPath(id).equals(player.toAbsolutePath().normalize()))
                throw new IOException("Unexpected player data path " + player);
            try (var file = FileChannel.open(replacement, WRITE)) {
                file.force(true);
            }
            out.writeLong(id.getMostSignificantBits());
            out.writeLong(id.getLeastSignificantBits());
            fingerprint(player).write(out);
            fingerprint(replacement).write(out);
        }
        out.writeLong(Files.notExists(retired) ? 0 : Files.size(retired));
        for (Entry entry : entries) {
            verify(entry, false);
            out.writeLong(entry.id.getMostSignificantBits());
            out.writeLong(entry.id.getLeastSignificantBits());
            out.writeLong(entry.offset);
            out.writeLong(entry.length);
            out.writeInt(entry.checksum);
        }
        var crc = new CRC32C();
        crc.update(bytes.toByteArray());
        out.writeInt((int) crc.getValue());
        Path temp = directory.resolve("commit.tmp");
        try (var file = FileChannel.open(temp, WRITE, CREATE, TRUNCATE_EXISTING)) {
            writeFully(file, ByteBuffer.wrap(bytes.toByteArray()));
            file.force(true);
        }
        Files.move(temp, player == null ? commit : playerPending, ATOMIC_MOVE);
        verified = true;
    }

    // Replay uses fixed offsets, including the retirement list. A crash during replay
    // cannot append a second copy or turn a partial prefix into a new starting point.
    boolean recover() throws IOException {
        if (finishing != null) return finish();
        boolean replay = !verified;
        verified = false;
        boolean waiting = hasPendingPlayer();
        if (waiting && !Files.notExists(commit)) throw new IOException("Conflicting fast cell commits");
        byte[] bytes = Files.readAllBytes(waiting ? playerPending : commit);
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        int magic = in.readInt();
        int header = magic == PLAYER_MAGIC ? 16 + PLAYER_BYTES : 16;
        if (bytes.length < header + ENTRY_BYTES || (bytes.length - header) % ENTRY_BYTES != 0 ||
                magic != PLAYER_MAGIC && (waiting || magic != MAGIC))
            throw new IOException("Invalid fast cell commit header");
        var crc = new CRC32C();
        crc.update(bytes, 0, bytes.length - 4);
        if (ByteBuffer.wrap(bytes).getInt(bytes.length - 4) != (int) crc.getValue()) throw new IOException("Damaged fast cell commit");
        if (magic == PLAYER_MAGIC) {
            UUID id = new UUID(in.readLong(), in.readLong());
            var before = new PlayerFile(in.readLong(), in.readInt());
            var after = new PlayerFile(in.readLong(), in.readInt());
            if (waiting) {
                var actual = currentPlayer(id, before);
                if (!actual.equals(after)) {
                    if (!actual.equals(before)) throw new IOException("Ambiguous player save for fast cells " + id);
                    // Vanilla never replaced the player file. The old journals are still intact.
                    Files.delete(playerPending);
                    finishing = new Completion(false, List.of(), List.of());
                    return finish();
                }
                forceDirectory(players);
                Files.move(playerPending, commit, ATOMIC_MOVE);
            }
        }
        forceDirectory();
        long start = in.readLong();
        var entries = new ArrayList<Entry>();
        var ids = new HashSet<UUID>();
        var drains = new ArrayList<UUID>();
        while (in.available() > 4) {
            var id = new UUID(in.readLong(), in.readLong());
            long offset = in.readLong(), length = in.readLong();
            if (!ids.add(id) || (offset != REPLACE && offset != RETIRE && offset < 12) ||
                    (offset == RETIRE ? length != 0 : length <= 0))
                throw new IOException("Invalid fast cell commit entry");
            if (offset == RETIRE) drains.add(id);
            entries.add(new Entry(id, offset, length, in.readInt()));
        }
        if (start < 0 || start % RETIRED_BYTES != 0)
            throw new IOException("Damaged fast cell commit");
        // Validate the entire batch before changing any target. In particular, a missing
        // stage with an equally long old snapshot does not prove the rename succeeded.
        if (replay) for (Entry entry : entries) verify(entry, true);
        if (!drains.isEmpty()) {
            try (var file = FileChannel.open(retired, CREATE, WRITE)) {
                if (file.size() < start || file.size() > start + RETIRED_BYTES * (long) drains.size())
                    throw new IOException("Inconsistent retired fast cell index");
                file.position(start);
                var record = ByteBuffer.allocate(RETIRED_BYTES);
                for (UUID id : drains) {
                    record.clear().putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).putInt(checksum(id));
                    writeFully(file, record.flip());
                }
                file.force(true);
            }
        }
        for (Entry entry : entries) publish(entry);
        forceDirectory();
        Files.delete(commit);
        finishing = new Completion(true, drains, entries);
        return finish();
    }

    private boolean finish() throws IOException {
        forceDirectory();
        cleared.addAll(finishing.drains);
        for (Entry entry : finishing.entries) {
            if (entry.offset != REPLACE) {
                try {
                    Files.deleteIfExists(stage(directory.resolve(entry.id + ".gfc")));
                } catch (IOException ignored) {
                    // Unpublished stage files are never read and will be truncated on next use.
                }
            }
        }
        boolean applied = finishing.applied;
        finishing = null;
        return applied;
    }

    void forceDirectory() throws IOException {
        forceDirectory(directory);
    }

    private static void forceDirectory(Path directory) throws IOException {
        // Java cannot open directory handles for fsync on Windows.
        if (java.io.File.separatorChar == '\\') return;
        try (var dir = FileChannel.open(directory, READ)) {
            dir.force(true);
        }
    }

    private void verify(Entry entry, boolean replay) throws IOException {
        if (entry.offset == RETIRE) return;
        Path target = directory.resolve(entry.id + ".gfc");
        Path source = stage(target);
        if (replay && entry.offset == REPLACE && Files.notExists(source)) source = target;
        if (Files.size(source) != entry.length || entry.offset >= 0 && Files.size(target) < entry.offset)
            throw new IOException("Invalid fast cell stage length " + entry.id);
        if (entry.checksum != checksum(source)) throw new IOException("Fast cell stage checksum mismatch " + entry.id);
    }

    private int checksum(Path path) throws IOException {
        var crc = new CRC32C();
        try (var in = Files.newInputStream(path)) {
            for (int count; (count = in.read(buffer)) != -1;) crc.update(buffer, 0, count);
        }
        return (int) crc.getValue();
    }

    private void publish(Entry entry) throws IOException {
        Path target = directory.resolve(entry.id + ".gfc");
        Path source = stage(target);
        if (entry.offset == RETIRE) {
            Files.deleteIfExists(target);
        } else if (entry.offset == REPLACE) {
            if (!Files.notExists(source)) Files.move(source, target, ATOMIC_MOVE, REPLACE_EXISTING);
        } else {
            try (var input = FileChannel.open(source, READ); var output = FileChannel.open(target, WRITE)) {
                if (input.size() != entry.length || output.size() < entry.offset)
                    throw new IOException("Incomplete fast cell delta " + entry.id);
                output.truncate(entry.offset).position(entry.offset);
                for (long at = 0; at < entry.length;) {
                    long written = input.transferTo(at, entry.length - at, output);
                    if (written <= 0) throw new IOException("Cannot append fast cell delta " + entry.id);
                    at += written;
                }
                output.force(true);
            }
        }
    }

    private static void writeFully(FileChannel file, ByteBuffer bytes) throws IOException {
        while (bytes.hasRemaining()) file.write(bytes);
    }
}
