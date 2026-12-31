// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.io.*;
import java.math.BigInteger;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongConsumer;

/**
 * Refutes one externally supplied nonnegative integer model. The caller must
 * establish that this model covers the intended request. No statement about
 * physical execution, another recipe domain or objective optimality follows.
 */
public final class CountRootProof {
    private static final int MAGIC = 0x43475231; // CGR1, separate from local CGP journals
    private static final int LOCAL_VERSION = 0x43475045;
    private static final int MAX_DEPTH = 64;

    private CountRootProof() {}

    /** Stable, distinct catalog IDs in coordinate order, including unused columns. */
    public record Coordinates(GraphMode mode, List<Integer> columns) {
        public Coordinates {
            columns = List.copyOf(columns);
        }
    }

    /** All bounds beyond x >= 0 are explicit ordered axioms. Shift signed variables first. */
    public record Target(Coordinates coordinates, List<CountProof.Row> axioms) {
        public Target {
            axioms = List.copyOf(axioms);
        }
    }

    public sealed interface Evidence permits Leaf, Split {}

    /** An extracted journal entry is only a candidate. Its scope string has no authority. */
    public record Leaf(Coordinates coordinates, CountProof.Certificate proof) implements Evidence {}

    /** Child premises append the guard and its exact integer complement, respectively. */
    public record Split(CountProof.Row guard, Evidence left, Evidence right) implements Evidence {}

    public static CountProof.Verdict verify(Target expected, Evidence evidence, long maximumWork) {
        return verify(expected, evidence, maximumWork, ignored -> {});
    }

    static CountProof.Verdict verify(Target expected, Evidence evidence, long maximumWork, LongConsumer charged) {
        if (maximumWork <= 0) return CountProof.Verdict.INCOMPLETE;
        var replay = new Replay(maximumWork);
        try {
            if (expected == null || expected.coordinates == null || expected.coordinates.mode == null)
                return CountProof.Verdict.INVALID;
            var ids = expected.coordinates.columns;
            if (ids.size() > 16384) return CountProof.Verdict.INVALID;
            replay.spend(1L + ids.size() + expected.axioms.size());
            if (ids.stream().anyMatch(id -> id < 0) || new HashSet<>(ids).size() != ids.size())
                return CountProof.Verdict.INVALID;
            return replay.check(expected.coordinates, new ArrayList<>(expected.axioms), evidence, 0);
        } catch (Limit limit) {
            return CountProof.Verdict.INCOMPLETE;
        } finally {
            charged.accept(maximumWork - replay.left);
        }
    }

    private static final class Limit extends RuntimeException {
        Limit() {
            super(null, null, false, false);
        }
    }

    private static final class Replay {
        long left;

        Replay(long left) {
            this.left = left;
        }

        void spend(long units) {
            if (units > left) throw new Limit();
            left -= units;
        }

        CountProof.Verdict check(Coordinates coordinates, ArrayList<CountProof.Row> rows,
                                 Evidence evidence, int depth) {
            if (depth > MAX_DEPTH) throw new Limit();
            spend(1);
            int n = coordinates.columns.size();
            if (evidence instanceof Split split) {
                var guard = split.guard;
                if (guard == null || guard.upper() == null || split.left == null || split.right == null)
                    return CountProof.Verdict.INVALID;
                spend(1L + guard.terms().size());
                var opposite = new TreeMap<Integer, BigInteger>();
                for (var term : guard.terms().entrySet()) {
                    if (term.getKey() < 0 || term.getKey() >= n || term.getValue() == null)
                        return CountProof.Verdict.INVALID;
                    opposite.put(term.getKey(), term.getValue().negate());
                }
                int last = rows.size();
                rows.add(guard);
                try {
                    var first = check(coordinates, rows, split.left, depth + 1);
                    if (first != CountProof.Verdict.VERIFIED) return first;
                    rows.set(last, new CountProof.Row(opposite, guard.upper().negate().subtract(BigInteger.ONE)));
                    return check(coordinates, rows, split.right, depth + 1);
                } finally {
                    rows.remove(last);
                }
            }
            if (!(evidence instanceof Leaf leaf) || leaf.proof == null) return CountProof.Verdict.INVALID;
            var proof = leaf.proof;
            if (!proof.closed() || proof.variables() != n || proof.axioms().size() != rows.size())
                return CountProof.Verdict.INVALID;
            spend(1L + n + rows.size());
            if (!coordinates.equals(leaf.coordinates)) return CountProof.Verdict.INVALID;
            for (int i = 0; i < rows.size(); i++) {
                spend(proof.axioms().get(i).terms().size());
                if (!rows.get(i).equals(proof.axioms().get(i))) return CountProof.Verdict.INVALID;
            }
            if (left == 0) throw new Limit();
            return CountProof.verify(proof, left, this::spend);
        }
    }

    /** Stores evidence only. The trusted target is never recovered from this file. */
    public static void write(Path path, Evidence evidence) throws IOException {
        ProofArchive.write(path, out -> {
            out.writeInt(MAGIC);
            write(out, evidence, 0, CountProof.MAX_ARCHIVE_MEMORY);
        });
    }

    private static long write(DataOutputStream out, Evidence evidence, int depth, long room) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("Root proof exceeds depth limit");
        if (evidence instanceof Leaf leaf) {
            long bytes = CountProof.ArchiveSize.add(128L + 32L * leaf.coordinates.columns.size(),
                    CountProof.ArchiveSize.MANUAL.certificate(leaf.proof));
            if (bytes > room) throw new IOException("Root proof exceeds replay memory");
            out.writeByte(switch (leaf.coordinates.mode) { case FULL -> 0; case ACYCLIC -> 1; });
            out.writeInt(CountProof.length(leaf.coordinates.columns.size(), 16384));
            for (int id : leaf.coordinates.columns) out.writeInt(id);
            CountProof.certificate(out, leaf.proof, LOCAL_VERSION);
            return room - bytes;
        } else if (evidence instanceof Split split) {
            long bytes = CountProof.ArchiveSize.add(128, CountProof.ArchiveSize.MANUAL.row(split.guard));
            if (bytes > room) throw new IOException("Root proof exceeds replay memory");
            out.writeByte(2);
            CountProof.rows(out, List.of(split.guard));
            room = write(out, split.left, depth + 1, room - bytes);
            return write(out, split.right, depth + 1, room);
        } else throw new IOException("Missing root evidence");
    }

    public static Evidence read(Path path) throws IOException {
        try (var in = CountProof.Decoder.open(path, ProofArchive.MAX_FILE)) {
            return decode(in);
        }
    }

    static Evidence decode(CountProof.Decoder in) throws IOException {
        try {
            if (in.readInt() != MAGIC) throw new IOException("Expected a count root proof");
            var evidence = read(in, 0);
            if (in.read() != -1) throw new IOException("Trailing root proof bytes");
            return evidence;
        } catch (IllegalArgumentException | ArithmeticException | IndexOutOfBoundsException invalid) {
            throw new IOException("Invalid root evidence", invalid);
        }
    }

    private static Evidence read(CountProof.Decoder in, int depth) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("Root proof exceeds depth limit");
        in.reserve(128);
        int kind = in.readUnsignedByte();
        if (kind == 2) {
            var guard = CountProof.rows(in, 1);
            return new Split(guard.get(0), read(in, depth + 1), read(in, depth + 1));
        }
        if (kind > 1) throw new IOException("Unknown root evidence kind");
        var columns = new ArrayList<Integer>();
        for (int n = CountProof.items(in, 16384, 32); n > 0; n--) columns.add(in.readInt());
        var coordinates = new Coordinates(kind == 0 ? GraphMode.FULL : GraphMode.ACYCLIC, columns);
        return new Leaf(coordinates, CountProof.certificate(in, LOCAL_VERSION));
    }
}
