// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.io.*;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Versioned, bounded data codec; no Java object deserialization or live key lookup. */
final class CapturedProofCodec {

    private static final int LEGACY_MAGIC = 0x43474431; // CGD1 has implicit LEGACY input modes
    private static final int MODE_MAGIC = 0x43474432; // CGD2 adds explicit input modes
    private static final int STOCK_MAGIC = 0x43474433; // CGD3 retains exact physical stock
    private static final int PRICE_MAGIC = 0x43474434; // CGD4 adds scope, conditional execution and bounds
    private static final int ACTIVATION_MAGIC = 0x43474435; // CGD5 adds first-use inequalities
    private static final int FIXED_MAGIC = 0x43474436; // CGD6 preserves physical slot coordinates
    private static final int MAX_INTEGER_BYTES = 65_536;
    private static final int POOLED_MAGIC = 0x43474438; // CGD8 per-derivation row layout
    private static final int PROJECTED_MAGIC = 0x43474437; // CGD7 sparse count implications
    private static final int ENVELOPE_MAGIC = 0x43474439; // CGD9 inductive demand covers
    private int resources;
    private TextInput strings;
    private final CapturedProof.Guard guard = new CapturedProof.Guard(20_000_000, 128L << 20);

    static void write(Path path, CapturedProof.Certificate proof) throws IOException {
        try {
            ProofArchive.write(path, output -> new CapturedProofCodec().encode(output, proof));
        } catch (CapturedProof.Limit | IllegalArgumentException | ArithmeticException | NullPointerException failure) {
            throw new IOException("Invalid or oversized captured proof", failure);
        }
    }

    static CapturedProof.Certificate read(Path path) throws IOException {
        if (Files.size(path) > ProofArchive.MAX_FILE) throw new IOException("Captured proof exceeds file limit");
        try (var input = new DataInputStream(new BufferedInputStream(new BoundedInput(Files.newInputStream(path))))) {
            var proof = new CapturedProofCodec().decode(input);
            if (input.read() != -1) throw new IOException("Trailing captured proof bytes");
            return proof;
        } catch (CapturedProof.Limit | IllegalArgumentException | ArithmeticException failure) {
            throw new IOException("Invalid or oversized captured proof", failure);
        }
    }

    private void encode(DataOutputStream out, CapturedProof.Certificate proof) throws IOException {
        var extra = proof.evidence();
        boolean fixed = !proof.snapshot().patterns().isEmpty() && proof.snapshot().patterns().get(0).fixedSlots() != null;
        boolean enclosed = extra != null && !extra.envelopes().isEmpty();
        boolean projected = enclosed || extra != null && !extra.projections().isEmpty();
        boolean pooled = enclosed || projected && extra.projections().stream().anyMatch(CapturedProof.Projection::pooled);
        boolean startup = projected || fixed || extra != null && extra.valuations().stream().anyMatch(p -> !p.activation().isEmpty());
        if (fixed && extra == null) throw new IOException("Missing fixed model scope");
        out.writeInt(enclosed ? ENVELOPE_MAGIC : pooled ? POOLED_MAGIC : projected ? PROJECTED_MAGIC :
                fixed ? FIXED_MAGIC : extra == null ? STOCK_MAGIC : startup ? ACTIVATION_MAGIC : PRICE_MAGIC);
        if (projected) out.writeBoolean(fixed);
        resources = resourceCount(proof.snapshot().resources());
        out.writeInt(resources); out.writeBoolean(proof.snapshot().complete());
        count(out, proof.snapshot().patterns().size(), 256);
        var ids = new HashSet<String>();
        for (var pattern : proof.snapshot().patterns()) {
            text(out, pattern.id()); text(out, pattern.binding());
            if (!ids.add(pattern.id())) throw new IOException("Duplicate pattern");
            out.writeBoolean(pattern.external()); out.writeBoolean(pattern.complete());
            if (fixed != (pattern.fixedSlots() != null) || fixed && pattern.fixedSlots().size() != pattern.inputs().size())
                throw new IOException("Invalid fixed binding layout");
            count(out, pattern.inputs().size(), 128);
            int position = 0;
            List<CapturedRecipe.Candidate<Integer>> previous = List.of();
            for (var input : pattern.inputs()) {
                if (fixed) out.writeInt(pattern.fixedSlots().get(position++));
                out.writeLong(positive(input.multiplier())); out.writeByte(input.mode().ordinal());
                var terms = input.candidates();
                count(out, terms.size(), 0);
                // Charge the decoded representation. Physical occurrences
                // are always written and checked, even for shared domains.
                if (!terms.equals(previous)) guard.keep(192L * terms.size());
                previous = terms;
                for (var candidate : input.candidates()) {
                    out.writeInt(key(candidate.stack().what())); out.writeLong(positive(candidate.stack().amount()));
                    // The sentinel is reserved for absence. A negative user key must never round-trip as null.
                    out.writeInt(candidate.remaining() == null ? -1 : key(candidate.remaining()));
                    flags(candidate.configuration(), candidate.reusable());
                    out.writeBoolean(candidate.configuration()); out.writeBoolean(candidate.reusable());
                }
            }
            count(out, pattern.outputs().size(), 64);
            for (var output : pattern.outputs()) {
                out.writeInt(key(output.what())); out.writeLong(nonnegative(output.amount()));
            }
        }
        var request = proof.request();
        out.writeInt(key(request.target())); out.writeLong(positive(request.amount()));
        count(out, request.stock().size(), 96);
        for (var id : new TreeSet<>(request.stock().keySet())) {
            out.writeInt(key(id)); integer(out, positive(PlanningInventory.exactAmount(request.stock(), id)));
        }
        amounts(out, request.requiredSeeds());
        count(out, request.external().size(), 64);
        for (int id : new TreeSet<>(request.external())) out.writeInt(key(id));
        out.writeBoolean(request.preserve()); out.writeBoolean(request.forceCraft());
        out.writeLong(nonnegative(proof.coverage().revision())); out.writeBoolean(proof.coverage().complete());
        count(out, proof.coverage().domains().size(), 256);
        for (var domain : proof.coverage().domains()) {
            text(out, domain.id());
            if (!ids.remove(domain.id())) throw new IOException("Unknown or duplicate domain");
            range(domain.expanded(), domain.total());
            integer(out, domain.expanded()); integer(out, domain.total()); out.writeBoolean(domain.captureComplete());
            count(out, domain.additional().size(), 64);
            var seen = new HashSet<BigInteger>();
            for (var ordinal : domain.additional()) {
                integer(out, ordinal);
                additional(domain.expanded(), domain.total(), seen, ordinal);
            }
        }
        var witness = proof.witness();
        if (extra != null) {
            if (witness != null && extra.conditional() != null || extra.bill().isEmpty() != (extra.conditional() == null))
                throw new IOException("Ambiguous witness funding");
            out.writeBoolean(extra.mode() == GraphMode.FULL);
            claims(out, extra.claims());
            exact(out, extra.bill());
            count(out, extra.valuations().size(), 128);
            for (var price : extra.valuations()) {
                exact(out, price.prices());
                integer(out, price.gross());
                if (startup) exact(out, price.activation());
            }
            if (projected) {
                count(out, extra.projections().size(), 128);
                for (var cut : extra.projections()) {
                    if (pooled) out.writeBoolean(cut.pooled());
                    out.writeByte(cut.claim().ordinal());
                    out.writeInt(cut.key() == null ? -1 : key(cut.key()));
                    count(out, cut.rows().size(), 32);
                    for (int id : cut.rows()) out.writeInt(id);
                }
            }
            if (enclosed) {
                count(out, extra.envelopes().size(), 128);
                for (var envelope : extra.envelopes()) {
                    claims(out, envelope.claims());
                    count(out, envelope.basis().size(), 192);
                    for (var d : envelope.basis()) {
                        out.writeInt(d.stage());
                        exact(out, d.amounts());
                        integer(out, d.gross());
                    }
                }
            }
            if (extra.conditional() != null) witness = extra.conditional();
        }
        out.writeBoolean(witness != null);
        if (witness == null) return;
        count(out, witness.recipes().size(), 512);
        for (var entry : witness.recipes().entrySet()) {
            text(out, entry.getKey()); var recipe = entry.getValue(); text(out, recipe.id()); text(out, recipe.binding());
            if (!entry.getKey().equals(recipe.id())) throw new IOException("Concrete recipe id mismatch");
            count(out, recipe.slots().size(), 192);
            for (var slot : recipe.slots()) {
                out.writeInt(key(slot.key())); out.writeLong(slot.amount()); out.writeInt(slot.inputSlot());
                out.writeBoolean(slot.configuration()); out.writeBoolean(slot.reusable());
            }
            amounts(out, recipe.outputs());
        }
        count(out, witness.program().size(), 192);
        int index = 0;
        for (var op : witness.program()) {
            out.writeByte(op.kind().ordinal()); out.writeBoolean(op.recipe() != null);
            if (op.recipe() != null) text(out, op.recipe());
            count(out, op.children().size(), 32);
            instruction(op.kind(), op.recipe(), op.children().size(), op.times(), witness.recipes());
            for (int child : op.children()) out.writeInt(reference(child, index));
            out.writeLong(op.times());
            index++;
        }
        if (index == 0) throw new IOException("Empty witness program");
        exact(out, witness.initial());
        amounts(out, witness.seeds());
    }

    private CapturedProof.Certificate decode(DataInputStream in) throws IOException {
        int format = in.readInt();
        boolean enclosed = format == ENVELOPE_MAGIC;
        boolean projected = enclosed || format == PROJECTED_MAGIC || format == POOLED_MAGIC;
        boolean fixed = projected ? flag(in) : format == FIXED_MAGIC;
        boolean scoped = projected || fixed || format == ACTIVATION_MAGIC || format == PRICE_MAGIC;
        if (!scoped && format != STOCK_MAGIC && format != MODE_MAGIC && format != LEGACY_MAGIC)
            throw new IOException("Unknown captured proof format");
        resources = resourceCount(in.readInt()); boolean complete = flag(in);
        var patterns = new ArrayList<CapturedProof.Pattern>();
        var ids = new HashSet<String>();
        for (int n = count(in, 256); n > 0; n--) {
            String id = text(in), binding = text(in); boolean external = flag(in), captured = flag(in);
            if (!ids.add(id)) throw new IOException("Duplicate pattern");
            var inputs = new ArrayList<CapturedRecipe.Input<Integer>>();
            List<Integer> slots = fixed ? new ArrayList<>() : null;
            for (int m = count(in, 128); m > 0; m--) {
                if (fixed) slots.add(in.readInt());
                long multiplier = positive(in.readLong());
                int mode = format == LEGACY_MAGIC ? CapturedRecipe.InputMode.LEGACY.ordinal() : in.readUnsignedByte();
                if (mode >= CapturedRecipe.InputMode.values().length) throw new IOException("Unknown captured input mode");
                int size = count(in, 0);
                var row = new CapturedProof.InputRow(inputs, size, guard);
                for (int k = 0; k < size; k++) {
                    int resource = key(in.readInt()); long amount = positive(in.readLong()); int remaining = in.readInt();
                    boolean configuration = flag(in), reusable = flag(in);
                    flags(configuration, reusable);
                    row.add(resource, amount, remaining == -1 ? null : key(remaining), configuration, reusable);
                }
                inputs.add(row.finish(multiplier, CapturedRecipe.InputMode.values()[mode]));
            }
            var outputs = new ArrayList<CapturedRecipe.Amount<Integer>>();
            for (int m = count(in, 64); m > 0; m--)
                outputs.add(new CapturedRecipe.Amount<>(key(in.readInt()), nonnegative(in.readLong())));
            patterns.add(new CapturedProof.Pattern(id, binding, inputs, outputs, external, captured, slots));
        }
        int target = key(in.readInt()); long amount = positive(in.readLong());
        var stock = scoped || format == STOCK_MAGIC ? PlanningInventory.exactSnapshot(exact(in)) : amounts(in);
        var seeds = amounts(in); Set<Integer> external = new LinkedHashSet<>();
        for (int n = count(in, 64); n > 0; n--)
            if (!external.add(key(in.readInt()))) throw new IOException("Duplicate external resource");
        var request = new CapturedProof.Request(target, amount, stock, external, seeds, flag(in), flag(in));
        long revision = nonnegative(in.readLong()); boolean covered = flag(in); var domains = new ArrayList<CapturedCatalog.DomainCoverage>();
        for (int n = count(in, 256); n > 0; n--) {
            String id = text(in); BigInteger prefix = integer(in), total = integer(in); boolean captured = flag(in);
            if (!ids.remove(id)) throw new IOException("Unknown or duplicate domain");
            range(prefix, total);
            var extra = new ArrayList<BigInteger>();
            var seen = new HashSet<BigInteger>();
            for (int m = count(in, 64); m > 0; m--) {
                BigInteger value = integer(in);
                additional(prefix, total, seen, value);
                extra.add(value);
            }
            domains.add(new CapturedCatalog.DomainCoverage(id, prefix, total, extra, captured));
        }
        var claims = EnumSet.noneOf(CapturedProof.Claim.class);
        GraphMode mode = null;
        Map<Integer, BigInteger> bill = Map.of();
        var valuations = new ArrayList<CapturedProof.Valuation>();
        var projections = new ArrayList<CapturedProof.Projection<Integer>>();
        var envelopes = new ArrayList<CapturedProof.Envelope>();
        if (scoped) {
            mode = flag(in) ? GraphMode.FULL : GraphMode.ACYCLIC;
            claims = claims(in);
            bill = exact(in);
            for (int n = count(in, 128); n > 0; n--)
                valuations.add(new CapturedProof.Valuation(exact(in), integer(in), projected || fixed || format == ACTIVATION_MAGIC ? exact(in) : Map.of()));
            if (projected) for (int n = count(in, 128); n > 0; n--) {
                boolean pooled = (enclosed || format == POOLED_MAGIC) && flag(in);
                int tag = in.readUnsignedByte();
                if (tag >= CapturedProof.Claim.values().length) throw new IOException("Unknown projected claim");
                int k = in.readInt();
                var rows = new ArrayList<Integer>();
                for (int m = count(in, 32); m > 0; m--) rows.add(in.readInt());
                projections.add(new CapturedProof.Projection<>(CapturedProof.Claim.values()[tag], k == -1 ? null : key(k), rows, pooled));
            }
            if (enclosed) for (int n = count(in, 128); n > 0; n--) {
                var obligations = claims(in);
                var basis = new ArrayList<CapturedProof.Demand>();
                for (int m = count(in, 192); m > 0; m--)
                    basis.add(new CapturedProof.Demand(in.readInt(), exact(in), integer(in)));
                envelopes.add(new CapturedProof.Envelope(obligations, basis));
            }
        }
        CapturedProof.Witness witness = null;
        if (flag(in)) {
            Map<String, GraphRecipe<Integer>> recipes = new LinkedHashMap<>();
            for (int n = count(in, 512); n > 0; n--) {
                String name = text(in), id = text(in), binding = text(in); var slots = new ArrayList<GraphRecipe.Slot<Integer>>();
                if (!name.equals(id)) throw new IOException("Concrete recipe id mismatch");
                for (int m = count(in, 192); m > 0; m--)
                    slots.add(new GraphRecipe.Slot<>(key(in.readInt()), in.readLong(), in.readInt(), flag(in), flag(in)));
                if (recipes.put(name, new GraphRecipe<>(id, binding, slots, amounts(in))) != null) throw new IOException("Duplicate concrete recipe");
            }
            var program = new ArrayList<CapturedProof.Instruction>();
            for (int n = count(in, 192); n > 0; n--) {
                int kind = in.readUnsignedByte();
                if (kind >= CapturedProof.Kind.values().length) throw new IOException("Unknown witness opcode");
                String id = flag(in) ? text(in) : null; var children = new ArrayList<Integer>();
                for (int m = count(in, 32); m > 0; m--) children.add(reference(in.readInt(), program.size()));
                long times = in.readLong();
                var opcode = CapturedProof.Kind.values()[kind];
                instruction(opcode, id, children.size(), times, recipes);
                program.add(new CapturedProof.Instruction(opcode, id, children, times));
            }
            if (program.isEmpty()) throw new IOException("Empty witness program");
            witness = new CapturedProof.Witness(recipes, program, exact(in), amounts(in));
        }
        if (!bill.isEmpty() && witness == null) throw new IOException("Unbacked bill");
        var extra = scoped ? new CapturedProof.Evidence(mode, bill.isEmpty() ? null : witness,
                bill, claims, valuations, projections, envelopes) : null;
        return new CapturedProof.Certificate(new CapturedProof.Snapshot(resources, patterns, complete), request,
                new CapturedCatalog.Coverage(revision, domains, covered), bill.isEmpty() ? witness : null, extra);
    }

    private static void claims(DataOutputStream out, Set<CapturedProof.Claim> claims) throws IOException {
        int bits = 0;
        for (var claim : claims) bits |= 1 << claim.ordinal();
        out.writeInt(bits);
    }

    private static EnumSet<CapturedProof.Claim> claims(DataInputStream in) throws IOException {
        var result = EnumSet.noneOf(CapturedProof.Claim.class);
        int bits = in.readInt();
        for (var claim : CapturedProof.Claim.values()) {
            int bit = 1 << claim.ordinal();
            if ((bits & bit) != 0) { result.add(claim); bits &= ~bit; }
        }
        if (bits != 0) throw new IOException("Unknown obligation");
        return result;
    }

    private Map<Integer, BigInteger> exact(DataInputStream in) throws IOException {
        var values = new LinkedHashMap<Integer, BigInteger>();
        for (int n = count(in, 96); n > 0; n--)
            if (values.put(key(in.readInt()), positive(integer(in))) != null) throw new IOException("Duplicate amount");
        return values;
    }

    private void exact(DataOutputStream out, Map<Integer, BigInteger> values) throws IOException {
        count(out, values.size(), 96);
        for (var e : new TreeMap<>(values).entrySet()) {
            out.writeInt(key(e.getKey())); integer(out, positive(e.getValue()));
        }
    }

    private void amounts(DataOutputStream out, Map<Integer, Long> values) throws IOException {
        if (PlanningInventory.hasWideAmounts(values)) throw new IOException("Long-only amount out of range");
        count(out, values.size(), 96);
        for (var e : new TreeMap<>(values).entrySet()) {
            out.writeInt(key(e.getKey())); out.writeLong(positive(e.getValue()));
        }
    }

    private Map<Integer, Long> amounts(DataInputStream in) throws IOException {
        Map<Integer, Long> result = new LinkedHashMap<>();
        // Check the wire entry before a stock or recipe constructor can remove a zero.
        for (int n = count(in, 96); n > 0; n--)
            if (result.put(key(in.readInt()), positive(in.readLong())) != null) throw new IOException("Duplicate amount resource");
        return result;
    }

    private int count(DataInputStream in, long bytes) throws IOException {
        int count = in.readInt(); if (count < 0 || count > 1_000_000) throw new IOException("Invalid captured proof length");
        guard.work(); guard.keep(bytes * count); return count;
    }

    private void count(DataOutputStream out, int count, long bytes) throws IOException {
        if (count < 0 || count > 1_000_000) throw new IOException("Invalid captured proof length");
        guard.work(); guard.keep(bytes * count); out.writeInt(count);
    }

    private static int resourceCount(int count) throws IOException {
        // No dense storage is allocated from this bound.
        if (count <= 0) throw new IOException("Invalid resource count");
        return count;
    }

    private int key(int value) throws IOException {
        guard.work();
        if (value < 0 || value >= resources) throw new IOException("Resource outside captured snapshot");
        return value;
    }

    private static long positive(long value) throws IOException {
        if (value <= 0) throw new IOException("Non-positive captured amount");
        return value;
    }

    private static BigInteger positive(BigInteger value) throws IOException {
        if (value.signum() <= 0) throw new IOException("Non-positive exact amount");
        return value;
    }

    private static long nonnegative(long value) throws IOException {
        if (value < 0) throw new IOException("Negative captured value");
        return value;
    }

    private static boolean flag(DataInputStream in) throws IOException {
        int value = in.readUnsignedByte();
        if (value > 1) throw new IOException("Invalid captured boolean");
        return value == 1;
    }

    private static void flags(boolean configuration, boolean reusable) throws IOException {
        if (reusable && !configuration) throw new IOException("Reusable slot must be configuration");
    }

    private static void range(BigInteger prefix, BigInteger total) throws IOException {
        if (prefix.signum() < 0 || prefix.compareTo(total) > 0) throw new IOException("Invalid captured domain range");
    }

    private static void additional(BigInteger prefix, BigInteger total, Set<BigInteger> seen, BigInteger value) throws IOException {
        if (value.compareTo(prefix) < 0 || value.compareTo(total) >= 0 || !seen.add(value))
            throw new IOException("Invalid additional ordinal");
    }

    private int reference(int child, int index) throws IOException {
        guard.work();
        if (child < 0 || child >= index) throw new IOException("Invalid witness reference");
        return child;
    }

    private static void instruction(CapturedProof.Kind kind, String recipe, int children, long times,
                                    Map<String, GraphRecipe<Integer>> recipes) throws IOException {
        boolean valid = times >= 0 && switch (kind) {
            case BATCH -> recipe != null && recipes.containsKey(recipe) && children == 0;
            case REPEAT -> recipe == null && children == 1;
            case SEQUENCE -> recipe == null && times == 1;
        };
        if (!valid) throw new IOException("Invalid witness instruction");
    }

    private String text(DataInputStream in) throws IOException {
        guard.work();
        if (strings == null) strings = new TextInput();
        String value = strings.next(in);
        guard.text(value);
        return value;
    }

    private void text(DataOutputStream out, String value) throws IOException {
        guard.work(); guard.text(value); out.writeUTF(value);
    }

    // Retain Java modified UTF, including C0 80 for NUL and independently encoded UTF-16 surrogates.
    // readUTF checks continuation bytes and truncation, but accepts raw zero and overlong encodings.
    private static final class TextInput extends ByteArrayInputStream {
        private final DataInputStream decoder = new DataInputStream(this);

        TextInput() { super(new byte[2 + 65_535]); }

        String next(DataInputStream source) throws IOException {
            int length = source.readUnsignedShort();
            buf[0] = (byte) (length >>> 8); buf[1] = (byte) length;
            source.readFully(buf, 2, length);
            pos = 0; count = 2 + length;
            for (int i = 2; i < count; i++) {
                int b = buf[i] & 255;
                if (b == 0 || b == 0xc1 || b == 0xc0 && (i + 1 == count || (buf[i + 1] & 255) != 0x80)
                        || b == 0xe0 && (i + 1 == count || (buf[i + 1] & 255) < 0xa0))
                    throw new UTFDataFormatException("Non-canonical modified UTF");
            }
            return decoder.readUTF();
        }
    }

    private void integerSize(int size) throws IOException {
        if (size <= 0 || size > MAX_INTEGER_BYTES) throw new IOException("Invalid captured proof integer length");
        guard.keep(80L + 4L * size);
    }

    private BigInteger integer(DataInputStream in) throws IOException {
        guard.work(); int size = in.readInt(); integerSize(size);
        byte[] bytes = new byte[size]; in.readFully(bytes);
        if (size > 1 && (bytes[0] == 0 && bytes[1] >= 0 || bytes[0] == -1 && bytes[1] < 0))
            throw new IOException("Redundant sign byte in captured proof integer");
        return new BigInteger(bytes);
    }

    private void integer(DataOutputStream out, BigInteger value) throws IOException {
        guard.work(); integerSize(1 + value.bitLength() / 8);
        byte[] bytes = value.toByteArray(); out.writeInt(bytes.length); out.write(bytes);
    }

    // A size check before opening cannot account for a growing or replaced source.
    private static final class BoundedInput extends FilterInputStream {
        private long remaining = ProofArchive.MAX_FILE;

        BoundedInput(InputStream in) { super(in); }

        @Override public int read() throws IOException {
            int value = super.read();
            if (value >= 0 && --remaining < 0) throw new IOException("Captured proof exceeds file limit");
            return value;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, (int) Math.min(length, remaining + 1));
            if (n > 0 && (remaining -= n) < 0) throw new IOException("Captured proof exceeds file limit");
            return n;
        }
    }
}
