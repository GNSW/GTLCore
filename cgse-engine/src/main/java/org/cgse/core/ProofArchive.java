// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.io.*;
import java.nio.file.*;

/** Publish only after the complete bounded archive has been flushed and closed. */
final class ProofArchive {
    static final long MAX_FILE = 64L << 20;

    private ProofArchive() {}

    @FunctionalInterface
    interface Encoder {
        void encode(DataOutputStream output) throws IOException;
    }

    static void write(Path path, Encoder encoder) throws IOException {
        Path target = Files.isSymbolicLink(path) ? path.toRealPath() : path.toAbsolutePath();
        Path directory = target.getParent();
        if (directory == null) throw new IOException("Expected a certificate file");
        Path pending = Files.createTempFile(directory, ".cgse-proof-", ".part");
        try {
            try (var output = new DataOutputStream(new BufferedOutputStream(new Bounded(Files.newOutputStream(pending))))) {
                encoder.encode(output);
            }
            try {
                Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                // First publication can still succeed without replacing an existing archive.
                Files.move(pending, target);
            }
        } catch (IOException | RuntimeException | Error failure) {
            try { Files.deleteIfExists(pending); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private static final class Bounded extends FilterOutputStream {
        private long remaining = MAX_FILE;

        Bounded(OutputStream stream) { super(stream); }

        @Override public void write(int value) throws IOException {
            if (--remaining < 0) throw new IOException("Certificate archive too large");
            out.write(value);
        }

        @Override public void write(byte[] values, int offset, int length) throws IOException {
            if (length > remaining) throw new IOException("Certificate archive too large");
            remaining -= length;
            out.write(values, offset, length);
        }
    }
}
