// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.*;

/**
 * Detached evidence for finite captures. A complete enumeration proves
 * neither impossibility nor optimality. Conversely a closed bound can
 * cover a whole symbolic domain even when only one binding was used.
 * Verification never invokes the compiler, planner, LP or count search.
 */
public final class CapturedProof {

    private CapturedProof() {}

    public record Pattern(String id, String binding, List<CapturedRecipe.Input<Integer>> inputs,
                          List<CapturedRecipe.Amount<Integer>> outputs, boolean external, boolean complete,
                          List<Integer> fixedSlots) {
        public Pattern(String id, String binding, List<CapturedRecipe.Input<Integer>> inputs,
                       List<CapturedRecipe.Amount<Integer>> outputs, boolean external, boolean complete) {
            this(id, binding, inputs, outputs, external, complete, null);
        }

        public Pattern {
            if (fixedSlots != null) fixedSlots = List.copyOf(fixedSlots);
            inputs = List.copyOf(inputs);
            outputs = List.copyOf(outputs);
            for (var input : inputs)
                for (var candidate : input.candidates())
                    if (candidate.family() != null)
                        throw new IllegalArgumentException("Dynamic state families cannot form a finite certificate");
        }
    }

    /** Resource identity is an integer, never a display name or toString(). */
    public record Snapshot(int resources, List<Pattern> patterns, boolean complete) {
        public Snapshot { patterns = List.copyOf(patterns); }
    }

    public record Request(int target, long amount, Map<Integer, Long> stock, Set<Integer> external,
                          Map<Integer, Long> requiredSeeds, boolean preserve, boolean forceCraft) {
        public Request {
            stock = PlanningInventory.snapshot(stock);
            external = Set.copyOf(external);
            requiredSeeds = PlanningInventory.seeds(requiredSeeds);
        }

        @Override
        public final boolean equals(Object other) {
            return this == other || other instanceof Request that
                    && target == that.target && amount == that.amount && preserve == that.preserve && forceCraft == that.forceCraft
                    && external.equals(that.external) && requiredSeeds.equals(that.requiredSeeds)
                    && PlanningInventory.sameAmounts(stock, that.stock);
        }

        @Override
        public final int hashCode() {
            return Objects.hash(target, amount, stock, external, requiredSeeds, preserve, forceCraft);
        }
    }

    public enum Kind { BATCH, SEQUENCE, REPEAT }

    /** Children refer strictly backwards. Repetitions are never expanded. */
    public record Instruction(Kind kind, String recipe, List<Integer> children, long times) {
        public Instruction { children = List.copyOf(children); }
    }

    public record Witness(Map<String, GraphRecipe<Integer>> recipes, List<Instruction> program,
                          Map<Integer, BigInteger> initial, Map<Integer, Long> seeds) {
        public Witness {
            recipes = Collections.unmodifiableMap(new LinkedHashMap<>(recipes));
            program = List.copyOf(program);
            initial = Map.copyOf(initial);
            seeds = PlanningInventory.seeds(seeds);
        }
    }

    /** Refill objectives compare purchases at fixed original target stock. */
    public enum Claim { ORIGINAL_INFEASIBLE, REFILL_TYPES, REFILL_PARETO, SEED_TYPES, SEED_PARETO }

    // A physical word may borrow the target to start production. A bill
    // changing that coordinate is outside the refill objective. The original
    // stock question is independent of any purchases and can still be proved.
    static <K> Map<K, BigInteger> refillBill(Map<K, BigInteger> bill, K target) {
        return bill.containsKey(target) ? Map.of() : bill;
    }

    /** Rebuild independently from the caller's input, not from the archive. */
    public record Target(Snapshot snapshot, Request request, GraphMode mode) {}

    // All collections belong to the immutable request. In particular the
    // receipt must not keep the creating work, a journal or caches alive.
    record Subject<K>(List<CapturedCatalog.Entry<K>> entries, boolean complete, CapturedBounds.Order<K> order,
                      boolean preserve, GraphMode mode, List<GraphRecipe<K>> fixed) {
        Subject(List<CapturedCatalog.Entry<K>> entries, boolean complete, CapturedBounds.Order<K> order,
                boolean preserve, GraphMode mode) {
            this(entries, complete, order, preserve, mode, null);
        }

        static <K> Subject<K> fixed(GraphCompiler<K> compiler, CapturedBounds.Order<K> order,
                                    boolean preserve, GraphMode mode, boolean complete) {
            if (mode == GraphMode.FULL && compiler.mode() != mode)
                throw new IllegalArgumentException("Restricted input cannot cover FULL");
            return new Subject<>(List.of(), complete && mode == GraphMode.FULL, order, preserve, mode,
                    compiler.fixedRecipes());
        }

        Certificate export(CapturedCatalog.Result<K> result, CapturedBounds.Facts<K> facts, long work, long bytes) {
            return capture(this, result, facts, new Guard(work, bytes));
        }
    }

    /**
     * Anchor a fixed catalog without consulting a solver or the offered proof.
     * Pass the original available stock (including checkpoint returns, if any).
     * A truncated binding list cannot be a complete order.
     */
    public static <K> Target fixedTarget(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock,
                                         Set<K> external, Map<K, Long> required, boolean preserve, boolean forceCraft,
                                         GraphMode mode, boolean complete, long maximumWork, long maximumBytes) {
        var order = new CapturedBounds.Order<>(target, amount, stock, external, required, forceCraft);
        var subject = Subject.fixed(compiler, order, preserve, mode, complete);
        var input = subject.export(null, CapturedBounds.Facts.empty(), maximumWork, maximumBytes);
        return new Target(input.snapshot(), input.request(), mode);
    }

    /**
     * Frozen evidence at a publication boundary. Encoding uses the caller's
     * allowance, even after the search has resumed, changed answer or closed.
     * To establish identity, replay against an independently captured target.
     */
    public static final class Receipt<K> {
        private final Subject<K> subject;
        private final CapturedCatalog.Result<K> result;
        private final CapturedBounds.Facts<K> facts;

        Receipt(Subject<K> subject, CapturedCatalog.Result<K> result, CapturedBounds.Facts<K> facts) {
            this.subject = subject;
            // A receipt attests to this witness alone. It can outlive the
            // selected archive and must not pin any displaced siblings.
            this.result = result != null && !result.plan().alternatives().isEmpty() ?
                    new CapturedCatalog.Result<>(result.plan().withAlternatives(List.of()), result.coverage()) : result;
            this.facts = facts;
        }

        public long amount() { return subject.order.amount(); }
        public GraphMode mode() { return subject.mode; }
        public Set<Claim> claims() { return facts.claims(); }
        public Certificate certificate(long maximumWork, long maximumBytes) {
            return subject.export(result, facts, maximumWork, maximumBytes);
        }

        boolean fixed() { return subject.fixed != null; }

        boolean matches(GraphPlan<K> word) {
            return result != null && PlanRetention.sameWitness(result.plan(), word);
        }

        // A later (and potentially very large) schedule is not part of an
        // original-inventory refutation. A single checked separator suffices.
        Receipt<K> inventory() {
            if (!facts.has(Claim.ORIGINAL_INFEASIBLE)) return null;
            return new Receipt<>(subject, null, facts.inventory());
        }

        static <K> Receipt<K> live(Subject<K> subject, GraphPlan<K> word, Receipt<K> shortage) {
            var facts = CapturedBounds.Facts.<K>empty();
            if (!word.feasible() && shortage != null && subject == shortage.subject) {
                facts = shortage.facts.funded(refillBill(word.missingExact(), subject.order.target()));
            }
            // The solver may still be writing the physical binding report.
            // Never inspect its mutable cursor. The exporter can recover the
            // actual ordinals from this word under its own resource guard.
            var coverage = new CapturedCatalog.Coverage(0, List.of(), false);
            return new Receipt<>(subject, new CapturedCatalog.Result<>(word, coverage), facts);
        }
    }

    public record Valuation(Map<Integer, BigInteger> prices, BigInteger gross, Map<Integer, BigInteger> activation) {
        public Valuation(Map<Integer, BigInteger> prices, BigInteger gross) {
            this(prices, gross, Map.of());
        }
        public Valuation {
            prices = Map.copyOf(prices);
            activation = Map.copyOf(activation);
            Objects.requireNonNull(gross);
        }
        CapturedBounds.Price<Integer> price() { return new CapturedBounds.Price<>(prices, gross, activation); }
    }

    /**
     * A sparse integer derivation. The scope selects the stock vector:
     * original (no key), all purchases except one key free (types), or
     * an invoice reduced by one unit of the key (Pareto). The final
     * row must contradict bounds justified by the preceding rows.
     */
    public record Projection<K>(Claim claim, K key, List<Integer> rows, boolean pooled) {
        public Projection(Claim claim, K key, List<Integer> rows) {
            this(claim, key, rows, false);
        }
        public Projection {
            Objects.requireNonNull(claim);
            rows = List.copyOf(rows);
        }
    }

    /** A nonnegative requirement at a boundary (0) or symbolic slot position. */
    public record Demand(int stage, Map<Integer, BigInteger> amounts, BigInteger gross) {
        public Demand {
            amounts = PlanningInventory.orderedCopy(amounts);
            Objects.requireNonNull(gross);
        }
    }

    /** The obligations are a request to verify, never a coverage attestation. */
    public record Envelope(Set<Claim> claims, List<Demand> basis) {
        public Envelope {
            claims = Set.copyOf(claims);
            basis = List.copyOf(basis);
        }
    }

    /** A conditional word is never exposed as an original-stock witness. */
    public record Evidence(GraphMode mode, Witness conditional, Map<Integer, BigInteger> bill,
                           Set<Claim> claims, List<Valuation> valuations, List<Projection<Integer>> projections,
                           List<Envelope> envelopes) {
        public Evidence(GraphMode mode, Witness conditional, Map<Integer, BigInteger> bill,
                        Set<Claim> claims, List<Valuation> valuations, List<Projection<Integer>> projections) {
            this(mode, conditional, bill, claims, valuations, projections, List.of());
        }
        public Evidence(GraphMode mode, Witness conditional, Map<Integer, BigInteger> bill,
                        Set<Claim> claims, List<Valuation> valuations) {
            this(mode, conditional, bill, claims, valuations, List.of());
        }
        public Evidence {
            Objects.requireNonNull(mode);
            bill = PlanningInventory.orderedCopy(bill);
            claims = Set.copyOf(claims);
            valuations = List.copyOf(valuations);
            projections = List.copyOf(projections);
            envelopes = List.copyOf(envelopes);
        }
    }

    public record Certificate(Snapshot snapshot, Request request, CapturedCatalog.Coverage coverage,
                              Witness witness, Evidence evidence) {
        /** CGD1-3 have neither an attested mode nor negative/objective evidence. */
        public Certificate(Snapshot snapshot, Request request, CapturedCatalog.Coverage coverage, Witness witness) {
            this(snapshot, request, coverage, witness, null);
        }
    }

    /** Only claims in checked survived independent replay. The self-contained
     * overload checks the enclosed problem. Only verifyAgainst binds a caller's order. */
    public record Replay(CountProof.Verdict coverage, CountProof.Verdict execution, boolean witnessPresent,
                         CountProof.Verdict conditional, CountProof.Verdict evidence, Set<Claim> checked, boolean anchored) {
        public Replay {
            checked = Set.copyOf(checked);
        }
        public Replay(CountProof.Verdict coverage, CountProof.Verdict execution, boolean witnessPresent) {
            this(coverage, execution, witnessPresent, CountProof.Verdict.INCOMPLETE,
                    CountProof.Verdict.INCOMPLETE, Set.of(), false);
        }
    }

    /** CGD1-3 fixtures only. These carry no objective, scope or funding extension. */
    static <K> Certificate capture(List<CapturedCatalog.Entry<K>> entries, boolean complete, K target, long amount,
                                   Map<K, Long> stock, Set<K> external, Map<K, Long> requiredSeeds,
                                   boolean preserve, boolean forceCraft, CapturedCatalog.Result<K> result,
                                   long maximumWork, long maximumBytes) {
        var archived = capture(entries, complete, target, amount, stock, external, requiredSeeds, preserve, forceCraft,
                GraphMode.FULL, result, CapturedBounds.Facts.empty(), maximumWork, maximumBytes);
        return new Certificate(archived.snapshot(), archived.request(), archived.coverage(), archived.witness());
    }

    /** Bounded export. An export limit never changes the already computed plan. */
    static <K> Certificate capture(List<CapturedCatalog.Entry<K>> entries, boolean complete, K target, long amount,
                                   Map<K, Long> stock, Set<K> external, Map<K, Long> requiredSeeds,
                                   boolean preserve, boolean forceCraft, GraphMode mode, CapturedCatalog.Result<K> result,
                                   CapturedBounds.Facts<K> facts,
                                   long maximumWork, long maximumBytes) {
        var order = new CapturedBounds.Order<>(target, amount, stock, external, requiredSeeds, forceCraft);
        return new Subject<>(entries, complete, order, preserve, mode).export(result, facts, maximumWork, maximumBytes);
    }

    private static <K> Certificate capture(Subject<K> subject, CapturedCatalog.Result<K> result,
                                           CapturedBounds.Facts<K> facts, Guard guard) {
        var order = subject.order;
        Map<K, Integer> keys = new LinkedHashMap<>();
        java.util.function.Function<K, Integer> key = value -> {
            guard.work();
            Integer id = keys.get(value);
            if (id == null) { guard.keep(128); id = keys.size(); keys.put(value, id); }
            return id;
        };
        var patterns = new ArrayList<Pattern>();
        if (subject.fixed != null) for (var recipe : subject.fixed) {
            // One physical debit per slot. Its original slot number can be
            // repeated or -1. No synthetic id or choice ordinal is introduced.
            guard.work(); guard.keep(256); guard.text(recipe.id()); guard.text(recipe.binding());
            var slots = new ArrayList<Integer>();
            var inputs = new ArrayList<CapturedRecipe.Input<Integer>>();
            for (var slot : recipe.slots()) {
                guard.work(); guard.keep(352);
                var debit = new CapturedRecipe.Amount<>(key.apply(slot.key()), slot.amount());
                var candidate = new CapturedRecipe.Candidate<>(debit, null, slot.configuration(), slot.reusable());
                inputs.add(new CapturedRecipe.Input<>(1, List.of(candidate), CapturedRecipe.InputMode.INDIVISIBLE));
                slots.add(slot.inputSlot());
            }
            // add() restores reusable credits exactly once.
            var outputs = new ArrayList<CapturedRecipe.Amount<Integer>>();
            for (var output : recipe.executionOutputs().entrySet()) {
                guard.work(); guard.keep(64);
                outputs.add(new CapturedRecipe.Amount<>(key.apply(output.getKey()), output.getValue()));
            }
            patterns.add(new Pattern(recipe.id(), recipe.binding(), inputs, outputs, true, true, slots));
        }
        for (var entry : subject.entries) {
            guard.work(); guard.keep(256); guard.text(entry.id()); guard.text(entry.binding());
            var inputs = new ArrayList<CapturedRecipe.Input<Integer>>();
            for (var input : entry.recipe().inputs()) {
                guard.work(); guard.keep(128);
                var row = new InputRow(inputs, input.candidates().size(), guard);
                for (var candidate : input.candidates()) {
                    guard.work();
                    row.add(key.apply(candidate.stack().what()), candidate.stack().amount(),
                            candidate.remaining() == null ? null : key.apply(candidate.remaining()),
                            candidate.configuration(), candidate.reusable());
                }
                inputs.add(row.finish(input.multiplier(), input.mode()));
            }
            var outputs = new ArrayList<CapturedRecipe.Amount<Integer>>();
            for (var output : entry.recipe().outputs()) {
                guard.work(); guard.keep(64);
                outputs.add(new CapturedRecipe.Amount<>(key.apply(output.what()), output.amount()));
            }
            patterns.add(new Pattern(entry.id(), entry.binding(), inputs, outputs, entry.recipe().external(), !entry.recipe().captureBounded()));
        }
        Map<Integer, Long> capturedStock = map(order.stock(), key, guard), seeds = map(order.required(), key, guard);
        Set<Integer> capturedExternal = new LinkedHashSet<>();
        for (K value : order.external()) { guard.work(); guard.keep(64); capturedExternal.add(key.apply(value)); }
        var request = new Request(key.apply(order.target()), order.amount(), capturedStock, capturedExternal, seeds,
                subject.preserve, order.force());
        var snapshot = new Snapshot(keys.size(), patterns, subject.complete);
        var coverage = result == null ? new CapturedCatalog.Coverage(0, List.of(), false) : result.coverage();
        if (result == null && facts.claims().isEmpty()) return new Certificate(snapshot, request, coverage, null);
        for (var domain : coverage.domains()) {
            guard.work(); guard.keep(192); guard.text(domain.id()); guard.integer(domain.expanded()); guard.integer(domain.total());
            for (var ordinal : domain.additional()) { guard.work(); guard.integer(ordinal); }
        }
        Witness witness = null;
        if (result != null && PlanRetention.usable(result.plan())) {
            var recipes = new LinkedHashMap<String, GraphRecipe<Integer>>();
            for (var recipe : result.plan().recipes().values()) {
                guard.work(); guard.keep(512); guard.text(recipe.id()); guard.text(recipe.binding());
                var slots = new ArrayList<GraphRecipe.Slot<Integer>>();
                for (var slot : recipe.slots()) {
                    guard.work(); guard.keep(192);
                    slots.add(new GraphRecipe.Slot<>(key.apply(slot.key()), slot.amount(), slot.inputSlot(), slot.configuration(), slot.reusable()));
                }
                recipes.put(recipe.id(), new GraphRecipe<>(recipe.id(), recipe.binding(), slots, map(recipe.outputs(), key, guard)));
            }
            Map<Integer, BigInteger> initial = new LinkedHashMap<>();
            for (var value : result.plan().initialExact().entrySet()) {
                guard.work(); guard.keep(96); guard.integer(value.getValue());
                initial.put(key.apply(value.getKey()), value.getValue());
            }
            witness = new Witness(recipes, program(result.plan().steps(), guard), initial, map(result.plan().seeds(), key, guard));
        }
        var bill = result == null ? Map.<Integer, BigInteger>of() : exact(result.plan().missingExact(), key, guard);
        var valuations = new ArrayList<Valuation>();
        for (var price : facts.prices()) {
            guard.work(); guard.keep(128); guard.integer(price.gross());
            valuations.add(new Valuation(exact(price.keys(), key, guard), price.gross(), exact(price.activation(), key, guard)));
        }
        var counts = new ArrayList<Projection<Integer>>();
        for (var cut : facts.projections()) {
            guard.work(); guard.keep(96);
            counts.add(new Projection<>(cut.claim(), cut.key() == null ? null : key.apply(cut.key()), cut.rows(), cut.pooled()));
        }
        require(keys.size() == snapshot.resources());
        var evidence = new Evidence(subject.mode, bill.isEmpty() ? null : witness, bill, facts.claims(), valuations, counts);
        if (subject.fixed == null && coverage.revision() == 0 && witness != null) {
            var interim = new Certificate(snapshot, request, coverage, witness);
            coverage = new Checker(interim, guard).physicalReceipt(witness);
        }
        return new Certificate(snapshot, request, coverage, bill.isEmpty() ? witness : null, evidence);
    }

    private static <K> Map<Integer, BigInteger> exact(Map<K, BigInteger> values,
                                                      java.util.function.Function<K, Integer> key, Guard guard) {
        Map<Integer, BigInteger> exact = new LinkedHashMap<>();
        for (var e : values.entrySet()) {
            guard.work(); guard.keep(96); guard.integer(e.getValue());
            exact.put(key.apply(e.getKey()), e.getValue());
        }
        return exact;
    }

    private static <K> Map<Integer, Long> map(Map<K, Long> values, java.util.function.Function<K, Integer> key, Guard guard) {
        if (PlanningInventory.hasWideAmounts(values)) {
            Map<Integer, BigInteger> exact = new LinkedHashMap<>();
            for (K resource : values.keySet()) {
                guard.work(); guard.keep(96);
                BigInteger count = PlanningInventory.exactAmount(values, resource);
                guard.integer(count); exact.put(key.apply(resource), count);
            }
            return PlanningInventory.exactSnapshot(exact);
        }
        Map<Integer, Long> result = new LinkedHashMap<>();
        for (var e : values.entrySet()) {
            guard.work();
            // Fixed targets may use the caller's original maps. The planner
            // drops zero balances before assigning resource IDs. Match it
            // inside the export guard, including for unused keys and seeds.
            K resource = Objects.requireNonNull(e.getKey());
            Long count = e.getValue();
            if (CheckedAmounts.nonNegative(count) == 0) continue;
            guard.keep(96);
            result.put(key.apply(resource), count);
        }
        return result;
    }

    /**
     * Adjacent slots often have the same ordered candidate domain. Compare
     * every normalized term but materialize only from the first difference.
     * Each slot keeps its own position, multiplier, mode and physical debit.
     */
    static final class InputRow {
        private final Guard guard;
        private final int size;
        private final List<CapturedRecipe.Candidate<Integer>> previous;
        private List<CapturedRecipe.Candidate<Integer>> written;
        private int index;

        InputRow(List<CapturedRecipe.Input<Integer>> slots, int size, Guard guard) {
            this.guard = guard;
            this.size = size;
            var prior = slots.isEmpty() ? null : slots.get(slots.size() - 1).candidates();
            previous = prior != null && prior.size() == size ? prior : null;
        }

        void add(Integer key, long amount, Integer remaining, boolean configuration, boolean reusable) {
            if (written == null) {
                if (previous != null) {
                    var term = previous.get(index);
                    if (term.stack().what().equals(key) && term.stack().amount() == amount
                            && Objects.equals(term.remaining(), remaining)
                            && term.configuration() == configuration && term.reusable() == reusable) {
                        index++;
                        return;
                    }
                }
                guard.keep(192L * size);
                written = new ArrayList<>(size);
                for (int i = 0; i < index; i++) written.add(previous.get(i));
            }
            written.add(new CapturedRecipe.Candidate<>(new CapturedRecipe.Amount<>(key, amount),
                    remaining, configuration, reusable));
            index++;
        }

        CapturedRecipe.Input<Integer> finish(long multiplier, CapturedRecipe.InputMode mode) {
            require(index == size);
            List<CapturedRecipe.Candidate<Integer>> terms = size == 0 ? List.of() : written != null ? written : previous;
            return new CapturedRecipe.Input<>(multiplier, terms, mode);
        }
    }

    private static List<Instruction> program(PlanStep root, Guard guard) {
        // Never structurally hash a composite: the already shared graph can
        // represent an exponentially long trace. Leaves are cheap to intern.
        var ids = new IdentityHashMap<PlanStep, Integer>();
        var leaves = new HashMap<PlanStep.Batch, Integer>();
        var result = new ArrayList<Instruction>();
        class Frame {
            final PlanStep step;
            final List<PlanStep> children;
            final List<Integer> operands;

            Frame(PlanStep step) {
                this.step = step;
                children = step instanceof PlanStep.Sequence s ? s.children()
                        : step instanceof PlanStep.Repeat r ? List.of(r.body()) : List.of();
                guard.keep(224L + 16L * children.size());
                operands = new ArrayList<>(children.size());
            }
        }
        var pending = new ArrayDeque<Frame>();
        pending.push(new Frame(root));
        while (!pending.isEmpty()) {
            guard.work();
            var frame = pending.peek();
            if (frame.operands.size() < frame.children.size()) {
                var child = frame.children.get(frame.operands.size());
                var id = child instanceof PlanStep.Batch b ? leaves.get(b) : ids.get(child);
                if (id == null) pending.push(new Frame(child));
                else frame.operands.add(id);
                continue;
            }
            pending.pop();
            Integer id = result.size();
            var step = frame.step;
            if (step instanceof PlanStep.Batch batch) {
                guard.text(batch.recipe());
                leaves.put(batch, id);
                result.add(new Instruction(Kind.BATCH, batch.recipe(), List.of(), batch.runs()));
            } else {
                ids.put(step, id);
                result.add(step instanceof PlanStep.Repeat r
                        ? new Instruction(Kind.REPEAT, null, frame.operands, r.times())
                        : new Instruction(Kind.SEQUENCE, null, frame.operands, 1));
            }
            if (!pending.isEmpty()) pending.peek().operands.add(id);
        }
        return result;
    }

    public static Replay verify(Certificate proof, long maximumWork, long maximumBytes) {
        return verifyBounded(null, proof, maximumWork, maximumBytes);
    }

    public static Replay verifyAgainst(Certificate proof, Target expected, long maximumWork, long maximumBytes) {
        return verifyBounded(Objects.requireNonNull(expected), proof, maximumWork, maximumBytes);
    }

    private static Replay verifyBounded(Target expected, Certificate proof, long work, long bytes) {
        if (work <= 0 || bytes <= 0) return new Replay(CountProof.Verdict.INCOMPLETE,
                CountProof.Verdict.INCOMPLETE, proof != null && proof.witness() != null);
        return replay(new Checker(proof, new Guard(work, bytes)), expected);
    }

    // The replayed effects of every price are specific to this invoice.
    record Admission(Certificate proof, boolean accounted, Set<Integer> needed, Set<Integer> tight) {}

    static Admission admit(Target expected, Certificate proof, Guard guard) {
        var checker = new Checker(proof, guard);
        var accepted = checked(expected, checker);
        return new Admission(accepted, checker.seedEligible, Set.copyOf(checker.needed), Set.copyOf(checker.tight));
    }

    /**
     * Only a complete externally supplied FULL model can be strengthened.
     * CGD1-3 can contribute a checked execution but no inherited claims.
     */
    private static Certificate checked(Target expected, Checker checker) {
        var input = checker.proof;
        Objects.requireNonNull(expected);
        require(expected.mode() == GraphMode.FULL && expected.snapshot().complete());
        var checked = replay(checker, expected);
        var invalid = CountProof.Verdict.INVALID;
        require(checked.coverage() != invalid && checked.execution() != invalid &&
                checked.conditional() != invalid && checked.evidence() != invalid);
        var certified = CountProof.Verdict.VERIFIED;
        if (!checked.anchored() || checked.coverage() != certified ||
                input.witness() != null && checked.execution() != certified ||
                input.evidence() != null && checked.evidence() != certified) throw new Limit();
        require(checker.completeModel);
        if (input.evidence() != null) return input;
        return new Certificate(input.snapshot(), input.request(), input.coverage(), input.witness(),
                new Evidence(GraphMode.FULL, null, Map.of(), Set.of(), List.of()));
    }

    /**
     * Transfer checked bounds while keeping the receiver's actual word and
     * invoice. Even when both files match the same order, a cheaper bill,
     * a different startup sequence or an omitted binding is not interchangeable.
     */
    public static Certificate merge(Target expected, Certificate receiver, Certificate contribution,
                                    long maximumWork, long maximumBytes) {
        var guard = new Guard(maximumWork, maximumBytes);
        var current = checked(expected, new Checker(receiver, guard));
        var other = checked(expected, new Checker(contribution, guard));
        var here = current.evidence();
        var there = other.evidence();
        var joined = EnumSet.noneOf(Claim.class);
        joined.addAll(here.claims());
        if (there.claims().contains(Claim.ORIGINAL_INFEASIBLE)) {
            require(current.witness() == null);
            joined.add(Claim.ORIGINAL_INFEASIBLE);
            if (refillBill(here.bill(), current.request().target()).size() == 1) joined.add(Claim.REFILL_TYPES);
        }
        if (here.bill().equals(there.bill())) {
            for (var claim : List.of(Claim.REFILL_TYPES, Claim.REFILL_PARETO))
                if (there.claims().contains(claim)) joined.add(claim);
            if (Objects.equals(current.witness(), other.witness()) &&
                    Objects.equals(here.conditional(), there.conditional())) joined.addAll(there.claims());
        }
        // Identical claims can carry complementary inequalities. Keeping
        // both lets a later continuation prove the support of a new invoice.
        var prices = new LinkedHashSet<Valuation>();
        for (var list : List.of(here.valuations(), there.valuations()))
            for (var price : list) {
                guard.work(); guard.keep(128);
                prices.add(price);
            }
        var merged = List.copyOf(prices);
        var counts = new LinkedHashSet<>(here.projections());
        for (var cut : there.projections()) {
            guard.work(); guard.keep(128);
            if (cut.claim() == Claim.ORIGINAL_INFEASIBLE || here.bill().equals(there.bill())) counts.add(cut);
        }
        var derivations = List.copyOf(counts);
        // Keep a demand cover only for new obligations of the same scope.
        // In particular a cover for a different word's startup cannot
        // follow an original-stock separator into a stock-only archive.
        var bases = new ArrayList<>(here.envelopes());
        var outstanding = EnumSet.noneOf(Claim.class);
        outstanding.addAll(joined);
        outstanding.removeAll(here.claims());
        for (var envelope : there.envelopes()) {
            guard.work();
            var transferred = EnumSet.copyOf(envelope.claims());
            transferred.retainAll(outstanding);
            if (transferred.isEmpty()) continue;
            guard.keep(128);
            bases.add(new Envelope(transferred, envelope.basis()));
            outstanding.removeAll(transferred);
        }
        if (joined.equals(here.claims()) && merged.equals(here.valuations()) &&
                derivations.equals(here.projections()) && bases.size() == here.envelopes().size()) return current;
        var proof = new Certificate(current.snapshot(), current.request(), current.coverage(), current.witness(),
                new Evidence(GraphMode.FULL, here.conditional(), here.bill(), joined, merged, derivations, List.copyOf(bases)));
        return checked(expected, new Checker(proof, guard));
    }

    private static Replay replay(Checker checker, Target expected) {
        var proof = checker.proof;
        var coverage = CountProof.Verdict.INCOMPLETE;
        var execution = CountProof.Verdict.INCOMPLETE;
        var conditional = CountProof.Verdict.INCOMPLETE;
        var evidence = CountProof.Verdict.INCOMPLETE;
        var checked = EnumSet.noneOf(Claim.class);
        boolean funded = proof != null && proof.witness() != null;
        boolean anchored = false;
        boolean paid = false;
        try {
            checker.coverage();
            if (expected != null) {
                // Shape and lengths have already been bounded by the preceding scan.
                require(expected.snapshot().equals(proof.snapshot()) && expected.request().equals(proof.request()));
                require(proof.evidence() == null ? expected.mode() == GraphMode.FULL :
                        expected.mode() == proof.evidence().mode());
                anchored = true;
            }
            coverage = CountProof.Verdict.VERIFIED;
            if (funded) {
                checker.execution(proof.witness(), Map.of());
                execution = CountProof.Verdict.VERIFIED;
            }
            Evidence extra = proof.evidence();
            if (extra != null) {
                if (extra.conditional() != null) {
                    paid = true;
                    require(!funded && !extra.bill().isEmpty());
                    checker.execution(extra.conditional(), extra.bill());
                    conditional = CountProof.Verdict.VERIFIED;
                } else require(extra.bill().isEmpty());
                checker.checkBounds(extra, checked);
                evidence = CountProof.Verdict.VERIFIED;
            }
        } catch (Limit exhausted) {
            // Earlier checked claims are independent of the next obligation.
        } catch (IllegalArgumentException | ArithmeticException | IndexOutOfBoundsException | NullPointerException invalid) {
            if (coverage != CountProof.Verdict.VERIFIED) coverage = CountProof.Verdict.INVALID;
            if (execution != CountProof.Verdict.VERIFIED && (funded || coverage == CountProof.Verdict.INVALID))
                execution = CountProof.Verdict.INVALID;
            if (paid && conditional != CountProof.Verdict.VERIFIED) conditional = CountProof.Verdict.INVALID;
            evidence = CountProof.Verdict.INVALID;
            checked.clear();
        }
        return new Replay(coverage, execution, funded, conditional, evidence, checked, anchored);
    }

    private static final class Checker {
        final Certificate proof;
        final Guard guard;
        final Map<String, Pattern> patterns = new LinkedHashMap<>();
        final Map<String, CapturedCatalog.DomainCoverage> domains = new HashMap<>();
        final Map<Integer, Set<String>> producers = new HashMap<>();

        Checker(Certificate proof, Guard guard) { this.proof = proof; this.guard = guard; }

        void key(int key) { require(key >= 0 && key < proof.snapshot().resources()); }

        void amounts(Map<Integer, Long> values) {
            for (var e : values.entrySet()) {
                guard.work(); key(e.getKey()); require(e.getValue() > 0);
                guard.integer(PlanningInventory.exactAmount(values, e.getKey()));
            }
        }

        void coverage() {
            require(proof.snapshot().resources() > 0 && proof.request().amount() > 0);
            key(proof.request().target()); amounts(proof.request().stock()); amounts(proof.request().requiredSeeds());
            for (int key : proof.request().external()) { guard.work(); key(key); }
            boolean complete = proof.snapshot().complete();
            boolean fixed = !proof.snapshot().patterns().isEmpty() && proof.snapshot().patterns().get(0).fixedSlots() != null;
            if (fixed) require(proof.coverage().domains().isEmpty() && !proof.coverage().complete());
            for (var pattern : proof.snapshot().patterns()) {
                guard.work(); guard.keep(256); guard.text(pattern.id()); guard.text(pattern.binding());
                require(patterns.put(pattern.id(), pattern) == null);
                require((pattern.fixedSlots() != null) == fixed);
                if (fixed) require(pattern.external() && pattern.complete() &&
                        pattern.fixedSlots().size() == pattern.inputs().size());
                int layout = 0;
                boolean enabled = true;
                for (var input : pattern.inputs()) {
                    guard.work(); require(input.multiplier() > 0);
                    if (fixed) require(pattern.fixedSlots().get(layout++) >= -1 && input.multiplier() == 1 &&
                            input.mode() == CapturedRecipe.InputMode.INDIVISIBLE && input.candidates().size() == 1 &&
                            input.candidates().get(0).remaining() == null);
                    for (var candidate : input.candidates()) {
                        guard.work(); key(candidate.stack().what()); require(candidate.stack().amount() > 0);
                        require(!candidate.reusable() || candidate.configuration());
                        if (candidate.remaining() != null) key(candidate.remaining());
                    }
                    enabled &= !input.candidates().isEmpty();
                }
                for (var output : pattern.outputs()) { guard.work(); key(output.what()); require(output.amount() >= 0); }
                complete &= pattern.complete();
                // Startup preservation depends on *every* potential source,
                // including those absent from the physical binding report.
                if (enabled) {
                    for (var output : pattern.outputs()) if (output.amount() > 0) producer(output.what(), pattern.id());
                    for (var input : pattern.inputs()) for (var candidate : input.candidates())
                        if (candidate.remaining() != null) producer(candidate.remaining(), pattern.id());
                }
            }
            // Physical binding coverage is independent of scope for a
            // symbolic proof. Preserve the result of the complete pattern scan.
            completeModel = complete;
            require(proof.coverage().revision() >= 0);
            for (var domain : proof.coverage().domains()) {
                guard.work(); guard.keep(256); guard.integer(domain.total()); guard.integer(domain.expanded());
                require(patterns.containsKey(domain.id()) && domains.put(domain.id(), domain) == null);
                // Only a physical receipt needs an ordinal universe. Pure
                // symbolic cuts never count combinations of omitted domains.
                var pattern = patterns.get(domain.id());
                BigInteger total = size(pattern);
                require(domain.total().equals(total) && domain.expanded().signum() >= 0 &&
                        domain.expanded().compareTo(domain.total()) <= 0 && domain.captureComplete() == patterns.get(domain.id()).complete());
                Set<BigInteger> extra = new HashSet<>();
                for (var ordinal : domain.additional()) {
                    guard.work(); guard.integer(ordinal); guard.keep(64);
                    require(ordinal.compareTo(domain.expanded()) >= 0 && ordinal.compareTo(domain.total()) < 0 && extra.add(ordinal));
                }
                complete &= domain.expanded().equals(domain.total());
            }
            // A complete claim must include providers reached through ALL input
            // alternatives and physical container returns, not just the first window.
            if (proof.coverage().complete()) {
                require(complete && proof.coverage().revision() > 0);
                Set<Integer> visited = new HashSet<>();
                Set<String> reached = new HashSet<>();
                var pending = new ArrayDeque<Integer>();
                pending.add(proof.request().target()); pending.addAll(proof.request().requiredSeeds().keySet());
                while (!pending.isEmpty()) {
                    guard.work(); int key = pending.removeFirst();
                    if (!visited.add(key)) continue;
                    guard.keep(96);
                    for (String id : producers.getOrDefault(key, Set.of())) {
                        guard.work(); require(domains.containsKey(id));
                        if (reached.add(id)) for (var input : patterns.get(id).inputs()) for (var candidate : input.candidates()) {
                            guard.work(); guard.keep(32); pending.add(candidate.stack().what());
                        }
                    }
                }
            }
        }

        private boolean completeModel, seedEligible;
        private final Set<Integer> needed = new HashSet<>(), tight = new HashSet<>();

        // Build the interval model only for a claim that actually carries
        // a derivation. A late invoice check must not pre-empt verification
        // of a cheap, independent original-stock proof.
        // A merged archive may contain both earlier per-slot traces and
        // pooled traces. A row number has meaning only in its own layout.
        private final Map<Boolean, CapturedCountProjection<Integer>> models = new HashMap<>();
        private int replayed;

        private void derivations(Evidence e, Claim claim, CapturedBounds.Order<Integer> order,
                                 List<CapturedBounds.Rule<Integer>> rules, Set<Claim> checked) {
            for (var cut : e.projections()) {
                guard.work();
                if (cut.claim() != claim) continue;
                var projection = models.computeIfAbsent(cut.pooled(), pooled -> {
                    guard.keep(1024);
                    var model = new CapturedCountProjection<>(order, guard::terms, bytes -> {
                        guard.keep(bytes);
                        return true;
                    }, pooled);
                    for (var rule : rules) require(model.add(rule));
                    model.seal();
                    require(model.pooled() == pooled);
                    return model;
                });
                var bill = e.bill();
                Integer key = cut.key();
                if (claim == Claim.ORIGINAL_INFEASIBLE) {
                    require(key == null && projection.new Check(Map.of(), null, null).verifies(cut.rows()));
                    checked.add(claim);
                } else {
                    require(key != null && bill.containsKey(key));
                    if (claim == Claim.REFILL_TYPES) {
                        require(projection.new Check(Map.of(), null, key).verifies(cut.rows()));
                        needed.add(key);
                    } else {
                        require(claim == Claim.REFILL_PARETO &&
                                projection.new Check(bill, key, null).verifies(cut.rows()));
                        tight.add(key);
                    }
                }
                replayed++;
            }
        }
        // Proof replay has no dependency on which domains the solver visited,
        // its budget, scheduling trace, or even the existence of an LP.
        void checkBounds(Evidence e, Set<Claim> checked) {
            if (e.claims().isEmpty()) {
                require(e.valuations().isEmpty() && e.projections().isEmpty() && e.envelopes().isEmpty());
                return;
            }
            require(e.mode() == GraphMode.FULL && proof.snapshot().complete());
            var all = new ArrayList<CapturedBounds.Rule<Integer>>();
            var req = proof.request();
            for (var pattern : proof.snapshot().patterns()) {
                guard.work(); guard.keep(96);
                require(pattern.complete());
                all.add(new CapturedBounds.Rule<>(pattern.inputs(), pattern.outputs(), pattern.external()));
            }
            var order = new CapturedBounds.Order<>(req.target(), req.amount(), req.stock(), req.external(),
                    req.requiredSeeds(), req.forceCraft());
            var bounds = new CapturedBounds<>(all, order, () -> {
                guard.work();
                guard.keep(192);
            }, guard::integer, guard::work);
            var claims = e.claims();
            var bill = refillBill(e.bill(), req.target());
            if (e.conditional() != null && bill.isEmpty()) require(claims.equals(Set.of(Claim.ORIGINAL_INFEASIBLE)));
            if (claims.contains(Claim.ORIGINAL_INFEASIBLE)) require(proof.witness() == null);
            CapturedBounds<Integer>.Units units = null;
            int supportFloor = 0;
            for (var valuation : e.valuations()) {
                guard.work(); guard.keep(128L + 64L * (valuation.prices().size() + (long) valuation.activation().size()));
                require(claims.contains(Claim.ORIGINAL_INFEASIBLE));
                guard.integer(valuation.gross());
                for (var map : List.of(valuation.prices(), valuation.activation())) for (var weight : map.entrySet()) {
                    guard.work(); key(weight.getKey()); guard.integer(weight.getValue());
                }
                var price = valuation.price();
                if (units == null) units = bounds.new Units();
                var gap = units.gap(price);
                var lots = gap.signum() <= 0 ? units.new Lots() : null;
                for (var rule : all) require(bounds.admits(price, rule, lots));
                var cut = lots == null ? new CapturedBounds.LotCut<>(price, gap, Map.of()) : lots.finish(price, gap);
                require(cut.gap().signum() > 0);
                checked.add(Claim.ORIGINAL_INFEASIBLE);
                if (claims.contains(Claim.REFILL_TYPES) && bill.size() > 1 && supportFloor < bill.size())
                    supportFloor = Math.max(supportFloor, units.supportFloor(price));
                var excess = units.excess(cut, bill);
                require(bill.isEmpty() || excess.signum() >= 0);
                for (int key : bill.keySet()) {
                    guard.work(); guard.keep(128);
                    if (bounds.forces(price, key)) needed.add(key);
                    if (units.marginal(cut, key, bill).compareTo(excess) > 0) tight.add(key);
                }
            }
            if (claims.contains(Claim.ORIGINAL_INFEASIBLE)) {
                derivations(e, Claim.ORIGINAL_INFEASIBLE, order, all, checked);
                if (!checked.contains(Claim.ORIGINAL_INFEASIBLE) && bounds.blocked(Map.of(), null, null))
                    checked.add(Claim.ORIGINAL_INFEASIBLE);
            }
            boolean types = false, quantities = false;
            if (claims.contains(Claim.REFILL_TYPES)) {
                require(claims.contains(Claim.ORIGINAL_INFEASIBLE) && !bill.isEmpty());
                derivations(e, Claim.REFILL_TYPES, order, all, checked);
                types = true;
                if (bill.size() > 1 && supportFloor < bill.size()) {
                    if (units == null) units = bounds.new Units();
                    if (units.distinctRawDeficits() < bill.size()) for (int key : bill.keySet()) {
                        guard.work();
                        if (!needed.contains(key) && !bounds.blocked(Map.of(), null, key)) { types = false; break; }
                    }
                }
                if (types && checked.contains(Claim.ORIGINAL_INFEASIBLE)) checked.add(Claim.REFILL_TYPES);
            }
            if (claims.contains(Claim.REFILL_PARETO)) {
                require(claims.contains(Claim.ORIGINAL_INFEASIBLE) && !bill.isEmpty());
                derivations(e, Claim.REFILL_PARETO, order, all, checked);
                quantities = true;
                for (int key : bill.keySet()) {
                    guard.work();
                    if (!tight.contains(key) && !bounds.blocked(bill, key, null)) { quantities = false; break; }
                }
                if (quantities && checked.contains(Claim.ORIGINAL_INFEASIBLE)) checked.add(Claim.REFILL_PARETO);
            }
            Set<Integer> protectedKeys = null;
            if (claims.contains(Claim.SEED_TYPES) || claims.contains(Claim.SEED_PARETO)) {
                Witness word = proof.witness() != null ? proof.witness() : e.conditional();
                require(word != null && seedEligible);
                protectedKeys = bounds.catalysts();
                require(bounds.requiredSeedsCovered(word.seeds()));
                if (claims.contains(Claim.SEED_TYPES) && bounds.smallerSupportBlocked(protectedKeys, word.seeds()))
                    checked.add(Claim.SEED_TYPES);
                if (claims.contains(Claim.SEED_PARETO)) {
                    boolean seeds = true;
                    for (var seed : word.seeds().entrySet()) {
                        guard.work();
                        if (seed.getValue() > req.requiredSeeds().getOrDefault(seed.getKey(), 0L) &&
                                !bounds.needsSeed(protectedKeys, word.seeds(), seed.getKey(), null)) {
                            seeds = false;
                            break;
                        }
                    }
                    if (seeds) checked.add(Claim.SEED_PARETO);
                }
            }
            for (var envelope : e.envelopes()) {
                require(!envelope.claims().isEmpty() && claims.containsAll(envelope.claims()));
                var implied = CapturedEnvelope.verify(proof, envelope.basis(), protectedKeys, guard);
                require(implied.containsAll(envelope.claims()));
                checked.addAll(envelope.claims());
                if (checked.contains(Claim.ORIGINAL_INFEASIBLE)) {
                    if (types) checked.add(Claim.REFILL_TYPES);
                    if (quantities) checked.add(Claim.REFILL_PARETO);
                }
            }
            require(replayed == e.projections().size() && checked.equals(claims));
        }

        void producer(int key, String id) {
            guard.work(); guard.keep(128);
            producers.computeIfAbsent(key, unused -> new HashSet<>()).add(id);
        }

        BigInteger size(Pattern pattern) {
            BigInteger total = BigInteger.ONE;
            for (var input : pattern.inputs()) {
                guard.work();
                total = total.multiply(choices(pattern, input));
                guard.integer(total);
            }
            return total;
        }

        // One sparse row per used pattern, irrespective of the number of
        // possible slot combinations. Replay still decodes every used ordinal.
        CapturedCatalog.Coverage physicalReceipt(Witness word) {
            Map<String, List<BigInteger>> used = new HashMap<>();
            for (String id : word.recipes().keySet()) {
                guard.work(); guard.text(id); guard.keep(256);
                int split = id.lastIndexOf('#');
                require(split >= 0);
                BigInteger ordinal = new BigInteger(id.substring(split + 1));
                guard.integer(ordinal);
                used.computeIfAbsent(id.substring(0, split), k -> new ArrayList<>()).add(ordinal);
            }
            var rows = new ArrayList<CapturedCatalog.DomainCoverage>();
            for (var pattern : proof.snapshot().patterns()) {
                guard.work();
                var ordinals = used.remove(pattern.id());
                if (ordinals == null) continue;
                guard.keep(256L + 32L * ordinals.size());
                rows.add(new CapturedCatalog.DomainCoverage(pattern.id(), BigInteger.ZERO,
                        size(pattern), ordinals, pattern.complete()));
            }
            require(used.isEmpty());
            return new CapturedCatalog.Coverage(0, rows, false);
        }

        BigInteger choices(Pattern pattern, CapturedRecipe.Input<Integer> input) {
            return mixed(pattern, input) ?
                    compositions(input.candidates().size(), input.multiplier()) : BigInteger.valueOf(input.candidates().size());
        }

        boolean mixed(Pattern pattern, CapturedRecipe.Input<Integer> input) {
            return switch (input.mode()) {
                case LEGACY -> !pattern.external() && input.multiplier() <= 9;
                case INDIVISIBLE -> false;
                case MIXED -> true;
            };
        }

        BigInteger compositions(int choices, long copies) {
            if (copies == 0) return BigInteger.ONE;
            if (choices == 0) return BigInteger.ZERO;
            BigInteger count = BigInteger.ONE;
            long terms = Math.min(choices - 1L, copies);
            BigInteger top = BigInteger.valueOf(copies).add(BigInteger.valueOf(choices - 1L));
            for (int i = 1; i <= terms; i++) {
                guard.work();
                // Replay uses a cumulative allocation cap. Admit both numerator
                // and quotient before long-domain arithmetic allocates either.
                long bits = count.bitLength() + (long) top.bitLength() + 1;
                guard.keep(256L + 2L * ((bits + 32) / 8));
                count = count.multiply(top.subtract(BigInteger.valueOf(i - 1L))).divide(BigInteger.valueOf(i));
            }
            guard.integer(count); return count;
        }

        /** Number of full vectors whose current coordinate is at least minimum. */
        BigInteger vectorPrefix(int tail, long left, long minimum, boolean selected) {
            guard.work();
            BigInteger count = compositions(tail + 1, left - minimum);
            if (!selected) count = count.subtract(BigInteger.valueOf(minimum == 0 ? tail + 1L : 1));
            return count;
        }

        GraphRecipe<Integer> restore(String id) {
            guard.work(); guard.text(id);
            var direct = patterns.get(id);
            if (direct != null && direct.fixedSlots() != null) {
                var slots = new ArrayList<GraphRecipe.Slot<Integer>>();
                Map<Integer, Long> outputs = new LinkedHashMap<>();
                for (var amount : direct.outputs()) {
                    guard.work(); guard.keep(96);
                    outputs.merge(amount.what(), amount.amount(), Math::addExact);
                }
                for (int i = 0; i < direct.inputs().size(); i++)
                    add(slots, outputs, direct.fixedSlots().get(i), direct.inputs().get(i).candidates().get(0), 1);
                return new GraphRecipe<>(id, direct.binding(), slots, outputs);
            }
            int split = id.lastIndexOf('#'); require(split >= 0);
            String source = id.substring(0, split);
            Pattern pattern = patterns.get(source); require(pattern != null);
            BigInteger ordinal = new BigInteger(id.substring(split + 1)); guard.integer(ordinal);
            var domain = domains.get(source); require(domain != null);
            require(id.equals(source + "#" + ordinal) && ordinal.signum() >= 0 && ordinal.compareTo(domain.total()) < 0);
            boolean included = ordinal.compareTo(domain.expanded()) < 0;
            if (!included) for (var extra : domain.additional()) { guard.work(); included |= ordinal.equals(extra); }
            require(included);
            guard.keep(64L * pattern.inputs().size() + 512);
            BigInteger[] ranks = new BigInteger[pattern.inputs().size()];
            for (int slot = ranks.length - 1; slot >= 0; slot--) {
                guard.work(); var qr = ordinal.divideAndRemainder(choices(pattern, pattern.inputs().get(slot)));
                ranks[slot] = qr[1]; ordinal = qr[0];
            }
            var inputs = new ArrayList<GraphRecipe.Slot<Integer>>();
            Map<Integer, Long> outputs = new LinkedHashMap<>();
            for (var output : pattern.outputs()) { guard.work(); guard.keep(96); outputs.merge(output.what(), output.amount(), Math::addExact); }
            for (int slot = 0; slot < ranks.length; slot++) {
                var input = pattern.inputs().get(slot); int n = input.candidates().size();
                BigInteger rank = ranks[slot];
                if (rank.compareTo(BigInteger.valueOf(n)) < 0) add(inputs, outputs, slot, input.candidates().get(rank.intValueExact()), input.multiplier());
                else {
                    require(mixed(pattern, input));
                    // Independently unrank full weak-composition vectors, removing
                    // the singletons that occupy the first n canonical positions.
                    rank = rank.subtract(BigInteger.valueOf(n));
                    long left = input.multiplier(); boolean selected = false;
                    for (int at = 0; at < n; at++) {
                        int tail = n - at - 1;
                        long low = 0, high = left;
                        require(vectorPrefix(tail, left, 0, selected).compareTo(rank) > 0);
                        while (low < high) {
                            guard.work();
                            long middle = low + (high - low) / 2 + (high - low) % 2;
                            if (vectorPrefix(tail, left, middle, selected).compareTo(rank) > 0) low = middle;
                            else high = middle - 1;
                        }
                        if (low < left) rank = rank.subtract(vectorPrefix(tail, left, low + 1, selected));
                        if (low > 0) { add(inputs, outputs, slot, input.candidates().get(at), low); selected = true; }
                        left -= low;
                    }
                    require(left == 0 && rank.signum() == 0);
                }
            }
            return new GraphRecipe<>(id, pattern.binding(), inputs, outputs);
        }

        void add(List<GraphRecipe.Slot<Integer>> slots, Map<Integer, Long> outputs, int slot,
                 CapturedRecipe.Candidate<Integer> candidate, long copies) {
            guard.work(); guard.keep(384);
            long amount = Math.multiplyExact(candidate.stack().amount(), copies);
            slots.add(new GraphRecipe.Slot<>(candidate.stack().what(), amount, slot, candidate.configuration(), candidate.reusable()));
            if (candidate.reusable()) outputs.merge(candidate.stack().what(), amount, Math::addExact);
            if (candidate.remaining() != null) outputs.merge(candidate.remaining(), copies, Math::addExact);
        }

        // A mode label is not an acyclicity certificate. Topologically
        // eliminate material and firing vertices of the admitted word.
        // Count incidence edges, not a product of inputs and coproducts.
        private void checkAcyclic(Collection<GraphRecipe<Integer>> recipes) {
            var pending = new HashMap<Integer, Integer>();
            var consumers = new HashMap<Integer, List<Integer>>();
            var ready = new ArrayDeque<Integer>();
            guard.keep(96L + 24L * recipes.size());
            var actions = new ArrayList<>(recipes);
            int[] missing = new int[actions.size()];
            for (int i = 0; i < actions.size(); i++) {
                guard.work();
                var r = actions.get(i);
                for (int key : r.inputs().keySet()) {
                    guard.work(); guard.keep(192);
                    consumers.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
                }
                for (int key : r.executionOutputs().keySet()) {
                    guard.work(); guard.keep(112);
                    pending.merge(key, 1, Math::addExact);
                }
            }
            for (var e : consumers.entrySet()) {
                guard.work();
                if (pending.containsKey(e.getKey())) for (int i : e.getValue()) {
                    guard.work(); missing[i]++;
                }
            }
            for (int i = 0; i < missing.length; i++) if (missing[i] == 0) ready.addLast(i);
            int visited = 0;
            while (!ready.isEmpty()) {
                guard.work();
                visited++;
                for (int key : actions.get(ready.removeFirst()).executionOutputs().keySet()) {
                    guard.work();
                    if (pending.merge(key, -1, Math::addExact) != 0) continue;
                    for (int i : consumers.getOrDefault(key, List.of())) {
                        guard.work();
                        if (--missing[i] == 0) ready.addLast(i);
                    }
                }
            }
            require(visited == actions.size());
        }

        private Map<Integer, BigInteger> finalGoals = Map.of();

        void execution(Witness witness, Map<Integer, BigInteger> bill) {
            amounts(witness.seeds());
            int loans = 0;
            for (var e : witness.initial().entrySet()) {
                guard.work(); key(e.getKey()); guard.integer(e.getValue()); require(e.getValue().signum() > 0);
                if (proof.request().external().contains(e.getKey())) continue;
                var missing = e.getValue().subtract(PlanningInventory.exactAmount(proof.request().stock(), e.getKey()));
                if (missing.signum() > 0) {
                    require(missing.equals(bill.get(e.getKey())));
                    loans++;
                }
            }
            require(loans == bill.size());
            Map<String, Summary> recipes = new HashMap<>();
            for (var e : witness.recipes().entrySet()) {
                guard.work(); GraphRecipe<Integer> restored = restore(e.getKey());
                require(restored.equals(e.getValue()));
                var summary = new Summary();
                for (var slot : restored.slots()) {
                    guard.work(); BigInteger amount = BigInteger.valueOf(slot.amount());
                    summary.add(slot.key(), amount, amount.negate(), BigInteger.ZERO);
                }
                for (var output : restored.outputs().entrySet()) {
                    guard.work(); summary.output(output.getKey(), BigInteger.valueOf(output.getValue()));
                }
                for (var slot : restored.slots()) if (slot.reusable()) {
                    guard.work(); summary.produced.merge(slot.key(), BigInteger.valueOf(slot.amount()).negate(), BigInteger::add);
                }
                summary.owners = 1; // The recipe template must stay immutable for every occurrence.
                recipes.put(e.getKey(), summary);
            }
            if (proof.evidence() != null && proof.evidence().mode() == GraphMode.ACYCLIC)
                checkAcyclic(witness.recipes().values());
            Summary total = fold(witness.program(), recipes);
            // Admission and seed optimization use the same checked prefix.
            // A consumed resource may also be produced. Only non-decreasing
            // loans have to be covered by declared circulating inventory.
            seedEligible = proof.request().preserve() && !bill.containsKey(proof.request().target());
            for (var e : total.need.entrySet()) {
                guard.work();
                int key = e.getKey();
                require(witness.initial().getOrDefault(key, BigInteger.ZERO).compareTo(e.getValue()) >= 0);
                if (seedEligible && !proof.request().external().contains(key) && total.delta.get(key).signum() >= 0 &&
                        e.getValue().compareTo(BigInteger.valueOf(witness.seeds().getOrDefault(key, 0L))) > 0)
                    seedEligible = false;
            }
            Map<Integer, BigInteger> goals = new HashMap<>();
            for (var e : witness.seeds().entrySet()) { guard.work(); guard.keep(96); goals.put(e.getKey(), BigInteger.valueOf(e.getValue())); }
            for (var e : proof.request().requiredSeeds().entrySet()) { guard.work(); guard.keep(96); goals.merge(e.getKey(), BigInteger.valueOf(e.getValue()), BigInteger::max); }
            goals.merge(proof.request().target(), BigInteger.valueOf(proof.request().amount()), BigInteger::add);
            for (var e : goals.entrySet()) {
                guard.work(); require(witness.initial().getOrDefault(e.getKey(), BigInteger.ZERO)
                        .add(total.delta.getOrDefault(e.getKey(), BigInteger.ZERO)).compareTo(e.getValue()) >= 0);
            }
            int target = proof.request().target();
            if (bill.containsKey(target)) {
                // Accept only the target required by a prefix or final goal.
                // A paid target cannot replace the production check below.
                var required = goals.get(target).subtract(total.delta.getOrDefault(target, BigInteger.ZERO))
                        .max(total.need.getOrDefault(target, BigInteger.ZERO));
                require(required.equals(witness.initial().get(target)));
            }
            if (proof.request().forceCraft()) {
                BigInteger net = total.delta.getOrDefault(proof.request().target(), BigInteger.ZERO);
                BigInteger amount = BigInteger.valueOf(proof.request().amount());
                require(net.signum() > 0 && total.produced.getOrDefault(proof.request().target(), BigInteger.ZERO).compareTo(amount) >= 0);
                // The stronger no-redundant-turnover certificate used by the
                // planner for seed-consuming orders is a separate proof obligation.
                // Do not silently approve such a case just from gross production.
                if (net.compareTo(amount) < 0) {
                    checkEmittedGain(witness, net, amount);
                }
            }
            // A claimed invoice is not a seed declaration. Reconstruct
            // restart inventory from the replayed prefix and final goals.
            if (proof.request().preserve() && (proof.evidence() == null || proof.evidence().mode() == GraphMode.FULL)) {
                finalGoals = goals;
                try { checkStartup(total); }
                finally { finalGoals = Map.of(); }
            }
        }

        // Stock or an emitter can start a cycle (2 A -> 3 A). Gross output
        // alone could include gratuitous turnover. Under an integer output
        // cap of amount-1, each larger firing is absent. Check the strict
        // upper bound on gain per output for all other positive gains.
        void checkEmittedGain(Witness word, BigInteger net, BigInteger amount) {
            int key = proof.request().target();
            var cap = amount.subtract(BigInteger.ONE);
            for (var recipe : word.recipes().values()) {
                guard.work();
                // A shorter word may batch configuration charges. Bound its
                // gain from above by ignoring per-push debits altogether.
                long debit = recipe.inputs().getOrDefault(key, 0L) - recipe.configurationInputs().getOrDefault(key, 0L);
                long gross = recipe.executionOutputs().getOrDefault(key, 0L);
                if (gross <= debit || gross >= proof.request().amount()) continue;
                guard.keep(384L + net.bitLength() / 8L);
                var gain = BigInteger.valueOf(gross - debit);
                var output = BigInteger.valueOf(gross);
                if (gain.multiply(cap).compareTo(net.multiply(output)) >= 0) {
                    if (!CapturedTurnover.indispensable(word, proof.request(), net, amount, guard)) throw new Limit();
                    return;
                }
            }
        }

        private final class StartupRule {
            final Pattern pattern;
            Summary action;
            boolean queued, alternatives;

            StartupRule(Pattern pattern) { this.pattern = pattern; }
        }

        // Independent sufficient startup proofs for the finite snapshot. A
        // delivered item can spend the last seed even when the word itself
        // consumes none. Keep coverage valid if stronger cycle reasoning would
        // be needed, without certifying that execution as preserving startup.
        void checkStartup(Summary total) {
            int target = proof.request().target();
            var spent = new HashSet<Integer>();
            for (var e : total.delta.entrySet()) {
                guard.work();
                int key = e.getKey();
                if (key != target && e.getValue().signum() < 0 && finite(key, Set.of())) {
                    guard.keep(64);
                    spent.add(key);
                }
            }
            if (finite(target, Set.of()) && total.delta.getOrDefault(target, BigInteger.ZERO)
                    .compareTo(BigInteger.valueOf(proof.request().amount())) < 0) spent.add(target);
            if (spent.isEmpty()) return;

            // Each added key has a repeatable concrete word which leaves
            // every previously finite resource at least as well funded. A
            // later word can run those suppliers before its first input.
            var renewable = new HashSet<Integer>();
            // A newly renewable item changes only bindings that can read it.
            // Subscribe to every alternative, including ones not selected yet.
            // Fixed bindings retain the same word across wakeups.
            guard.keep(640L + 64L * patterns.size());
            var waiting = new HashMap<Integer, List<StartupRule>>();
            var ready = new ArrayDeque<StartupRule>();
            var rules = new ArrayList<StartupRule>(patterns.size());
            var gains = new ArrayDeque<Integer>();
            for (var pattern : patterns.values()) {
                guard.work();
                var rule = new StartupRule(pattern);
                rules.add(rule);
                for (var slot : pattern.inputs()) {
                    guard.work();
                    if (slot.candidates().size() != 1) rule.alternatives = true;
                    for (var c : slot.candidates()) {
                        guard.work();
                        int key = c.stack().what();
                        if (!finite(key, renewable)) continue;
                        guard.keep(192);
                        waiting.computeIfAbsent(key, ignored -> new ArrayList<>(1)).add(rule);
                    }
                }
                rule.action = startupAction(pattern, renewable, total);
                if (rule.action != null && replayStartup(rule.action, total, renewable, spent, gains)) return;
            }
            while (true) {
                while (!gains.isEmpty() || !ready.isEmpty()) {
                    if (!gains.isEmpty()) {
                        guard.work();
                        var pending = waiting.remove(gains.removeFirst());
                        if (pending == null) continue;
                        for (var rule : pending) {
                            guard.work();
                            if (!rule.queued) {
                                rule.queued = true;
                                ready.addLast(rule);
                            }
                        }
                        continue;
                    }
                    guard.work();
                    var rule = ready.removeFirst();
                    rule.queued = false;
                    if (rule.alternatives) rule.action = startupAction(rule.pattern, renewable, total);
                    if (rule.action != null && replayStartup(rule.action, total, renewable, spent, gains)) return;
                }

                int before = renewable.size();
                guard.keep(128);
                var sources = new HashMap<Integer, Summary>();
                for (var rule : rules) {
                    guard.work();
                    var action = rule.action;
                    if (action == null) continue;
                    for (var e : action.delta.entrySet()) {
                        guard.work();
                        if (e.getValue().signum() <= 0 || !finite(e.getKey(), renewable)) continue;
                        var previous = sources.putIfAbsent(e.getKey(), action);
                        if (previous == null) guard.keep(128);
                        else if (dominates(action, previous)) sources.put(e.getKey(), action);
                    }
                }

                // A joined input may consume the same seed needed by its
                // producer. Compose actual words, then check ALL prefixes
                // together, never just the largest debit of one recipe.
                for (var rule : rules) {
                    guard.work();
                    var action = rule.action;
                    if (action == null) continue;
                    Summary prefix = null;
                    for (var e : action.need.entrySet()) {
                        guard.work();
                        int key = e.getKey();
                        if (!finite(key, renewable)) continue;
                        var deficit = e.getValue().subtract(remaining(total, key)).max(action.delta.get(key).negate());
                        if (deficit.signum() <= 0) continue;
                        var source = sources.get(key);
                        if (source == null || source == action) continue;
                        var runs = CheckedAmounts.ceilDiv(deficit, source.delta.get(key));
                        if (runs.bitLength() > 63) continue;
                        if (prefix == null) prefix = new Summary();
                        prefix.then(source.repeat(runs.longValueExact()));
                    }
                    if (prefix != null) {
                        prefix.then(action);
                        if (replayStartup(prefix, total, renewable, spent, gains)) return;
                    }
                }
                if (before == renewable.size() && replenish(sources, total, renewable, spent, gains)) return;
                if (before == renewable.size()) {
                    PassiveTransfers transfers = null;
                    for (int root : spent) {
                        if (transfers != null && transfers.checked.contains(root) || !feedback(root)) continue;
                        if (!completeModel) throw new Limit();
                        if (transfers == null) transfers = new PassiveTransfers();
                        if (!transfers.covers(root)) throw new Limit();
                    }
                    return;
                }
            }
        }

        // Follow one concrete producer per output. With one finite net debit
        // per leg the predecessor graph is functional. Each cycle gives a
        // candidate word, not a proof until all its prefixes have been paid.
        boolean replenish(Map<Integer, Summary> sources, Summary total, Set<Integer> renewable,
                Set<Integer> spent, ArrayDeque<Integer> gains) {
            guard.keep(384);
            var visited = new HashSet<Integer>();
            var path = new ArrayList<Integer>();
            for (int item : sources.keySet()) {
                guard.work();
                // Entries are cleared once per walk, covered by its visits.
                path.clear();
                int key = item;
                while (visited.add(key)) {
                    guard.work(); guard.keep(112);
                    var action = sources.get(key);
                    if (action == null) break;
                    int input = -1;
                    for (var e : action.delta.entrySet()) {
                        guard.work();
                        if (e.getValue().signum() >= 0 || !finite(e.getKey(), renewable)) continue;
                        if (input >= 0) { input = -1; break; }
                        input = e.getKey();
                    }
                    if (input < 0) break;
                    path.add(key);
                    key = input;
                }
                int begin = 0;
                while (begin < path.size() && path.get(begin) != key) {
                    guard.work();
                    begin++;
                }
                if (begin == path.size()) continue;

                // Start at a funded leg and route only fresh output on
                // subsequent legs. Other debits and catalysts are checked
                // against the post-delivery stock by replayStartup.
                int end = path.size() - 1;
                int start = end;
                while (start >= begin) {
                    guard.work();
                    int from = path.get(start == end ? begin : start + 1);
                    var first = sources.get(path.get(start));
                    if (remaining(total, from).compareTo(first.need.get(from)) < 0) {
                        start--;
                        continue;
                    }
                    var word = emptySummary();
                    BigInteger runs = BigInteger.ONE;
                    int i = start;
                    do {
                        guard.work();
                        int to = path.get(i);
                        var action = sources.get(to);
                        word.then(action.repeat(runs.longValueExact()));
                        i = i == begin ? end : i - 1;
                        if (i == start) break;
                        var output = action.delta.get(to).multiply(runs);
                        guard.integer(output);
                        runs = output.divide(sources.get(path.get(i)).delta.get(to).negate());
                        guard.integer(runs);
                    } while (runs.signum() > 0 && runs.bitLength() <= 63);
                    if (i == start) {
                        if (replayStartup(word, total, renewable, spent, gains)) return true;
                        if (!gains.isEmpty()) return false;
                        break;
                    }
                    // If fresh output falls below one batch, every interior
                    // one-batch start reaches the same bottleneck or stops
                    // earlier. Try the blocked leg itself. At most one wrap.
                    if (i > start) break;
                    start = i;
                }
            }
            return false;
        }

        // A spent intermediate may itself have a blocked supplier. This
        // matters to startup only if the intermediate can feed back into
        // its own supply. Work backwards over ALL candidate ports. Include
        // read arcs for the queried key. An unchanged input return on a
        // different key cannot increase its balance, so a path through it
        // needs a separate source of that key. No choice tuples are built.
        boolean feedback(int root) {
            guard.work(); guard.keep(384);
            var pending = new ArrayDeque<Integer>();
            var visited = new HashSet<Integer>();
            var scanned = new HashSet<String>();
            pending.add(root);
            while (!pending.isEmpty()) {
                int key = pending.removeFirst();
                for (var id : producers.get(key)) {
                    guard.work();
                    if (scanned.contains(id)) continue;
                    Pattern rule = patterns.get(id);
                    if (key != root && !maySupply(rule, key)) continue;
                    guard.keep(96);
                    scanned.add(id);
                    for (var slot : rule.inputs()) for (var c : slot.candidates()) {
                        guard.work();
                        int k = c.stack().what();
                        if (k == root) return true;
                        if (finite(k, Set.of()) && visited.add(k)) {
                            guard.keep(128);
                            pending.add(k);
                        }
                    }
                }
            }
            return false;
        }

        // Sufficient certificate for a finite transfer network. Every
        // incoming firing must have a sole output and pay its whole
        // quantity on EACH internal dependency it uses. Thus even if a
        // subset of the keys has independent supply, the remaining
        // subset cannot grow by recycling any of its own members.
        // A+B -> 2A fails this test, even with free supply of B.
        private final class PassiveTransfers {
            private final Set<Integer> internal = new HashSet<>(), configured = new HashSet<>();
            private final Set<Integer> checked = new HashSet<>();
            private final ArrayDeque<Integer> pending = new ArrayDeque<>();

            PassiveTransfers() {
                guard.keep(1024);
                for (var row : patterns.values()) {
                    guard.work();
                    for (var item : row.outputs()) {
                        guard.work();
                        if (item.amount() > 0 && internal.add(item.what())) guard.keep(128);
                    }
                    for (var slot : row.inputs()) {
                        guard.work();
                        for (var c : slot.candidates()) {
                            guard.work();
                            if (c.configuration() && configured.add(c.stack().what())) guard.keep(128);
                            if (c.remaining() != null && (c.configuration() || !c.remaining().equals(c.stack().what())) &&
                                    internal.add(c.remaining())) guard.keep(128);
                        }
                    }
                }
            }

            // Coverage is closed under every internal predecessor. Reuse
            // that closure only after the queue has successfully drained.
            // A failed check abandons this whole object and the claim.
            boolean covers(int root) {
                if (!internal.contains(root)) return false;
                visit(root);
                while (!pending.isEmpty()) {
                    guard.work();
                    int key = pending.removeFirst();
                    if (configured.contains(key)) return false;
                    for (String id : producers.getOrDefault(key, Set.of())) {
                        guard.work();
                        if (!pays(patterns.get(id), key)) return false;
                    }
                }
                return true;
            }

            private void visit(int key) {
                if (checked.add(key)) {
                    guard.keep(160);
                    pending.add(key);
                }
            }

            private boolean pays(Pattern row, int key) {
                BigInteger issued = BigInteger.ZERO;
                for (var out : row.outputs()) {
                    guard.work();
                    if (out.amount() == 0) continue;
                    if (out.what() != key) return false;
                    issued = issued.add(BigInteger.valueOf(out.amount()));
                    guard.integer(issued);
                }
                Map<Integer, BigInteger> lower = null;
                for (var slot : row.inputs()) {
                    guard.work();
                    for (var c : slot.candidates()) {
                        guard.work();
                        int from = c.stack().what();
                        if (c.configuration() || c.remaining() != null && c.remaining() != from) return false;
                        if (!internal.contains(from)) continue;
                        long paid = c.stack().amount() - (c.remaining() == null ? 0 : 1);
                        if (BigInteger.valueOf(paid).compareTo(issued) < 0) {
                            if (lower == null) lower = mandatory(row);
                            if (lower.getOrDefault(from, BigInteger.ZERO).compareTo(issued) < 0) return false;
                        }
                        visit(from);
                    }
                }
                return true;
            }
        }

        // A selected option may be cheaper than the whole output.
        // Count only ports that must take this key in every binding,
        // using the least net debit for each copy, even with splits.
        private Map<Integer, BigInteger> mandatory(Pattern row) {
            guard.keep(128);
            var lower = new HashMap<Integer, BigInteger>();
            slots: for (var slot : row.inputs()) {
                guard.work();
                if (slot.candidates().isEmpty()) continue;
                int from = slot.candidates().get(0).stack().what();
                long minimum = Long.MAX_VALUE;
                for (var c : slot.candidates()) {
                    guard.work();
                    if (c.configuration() || c.stack().what() != from ||
                            c.remaining() != null && c.remaining() != from) continue slots;
                    minimum = Math.min(minimum, c.stack().amount() - (c.remaining() == null ? 0 : 1));
                }
                var cost = BigInteger.valueOf(slot.multiplier()).multiply(BigInteger.valueOf(minimum));
                guard.integer(cost);
                if (!lower.containsKey(from)) guard.keep(128);
                guard.integer(lower.merge(from, cost, BigInteger::add));
            }
            return lower;
        }

        boolean maySupply(Pattern rule, int key) {
            for (var output : rule.outputs()) {
                guard.work();
                if (output.what() == key && output.amount() > 0) return true;
            }
            for (var slot : rule.inputs()) for (var c : slot.candidates()) {
                guard.work();
                if (Objects.equals(key, c.remaining()) &&
                        (c.configuration() || c.stack().what() != key)) return true;
            }
            return false;
        }

        // Every repetition of the preferred helper has no larger prefix
        // debit and leaves at least the same balance, including coproducts.
        // This only chooses a word to replay. Failure remains inconclusive.
        boolean dominates(Summary candidate, Summary other) {
            for (var e : candidate.need.entrySet()) {
                guard.work();
                int key = e.getKey();
                if (e.getValue().compareTo(other.need.getOrDefault(key, BigInteger.ZERO)) > 0 ||
                        candidate.delta.get(key).compareTo(other.delta.getOrDefault(key, BigInteger.ZERO)) < 0) return false;
            }
            for (var e : other.delta.entrySet()) {
                guard.work();
                if (e.getValue().signum() > 0 && !candidate.delta.containsKey(e.getKey())) return false;
            }
            return true;
        }

        // A repeatable word can pay a read arc with a retained entity.
        // This does not make the key renewable. Require all of its possible
        // returns to be pure reads and fully covered at the actual width.
        boolean retainedRead(Summary total, int key) {
            var held = remaining(total, key);
            for (var id : producers.get(key)) {
                guard.work();
                var pattern = patterns.get(id);
                BigInteger debit = BigInteger.ZERO, returned = BigInteger.ZERO;
                for (var input : pattern.inputs()) {
                    guard.work();
                    if (input.candidates().size() != 1) return false;
                    var c = input.candidates().get(0);
                    var copies = BigInteger.valueOf(input.multiplier());
                    if (key == c.stack().what()) {
                        if (c.configuration()) return false;
                        debit = debit.add(copies.multiply(BigInteger.valueOf(c.stack().amount())));
                        guard.integer(debit);
                    }
                    if (Objects.equals(c.remaining(), key)) {
                        returned = returned.add(copies);
                        guard.integer(returned);
                    }
                }
                for (var output : pattern.outputs()) {
                    guard.work();
                    if (key != output.what()) continue;
                    returned = returned.add(BigInteger.valueOf(output.amount()));
                    guard.integer(returned);
                }
                if (debit.compareTo(held) > 0 || !debit.equals(returned)) return false;
            }
            return true;
        }

        boolean finite(int key, Set<Integer> renewable) {
            return producers.containsKey(key) && !proof.request().external().contains(key) && !renewable.contains(key);
        }

        BigInteger remaining(Summary total, int key) {
            var change = total.delta.getOrDefault(key, BigInteger.ZERO);
            var n = PlanningInventory.exactAmount(proof.request().stock(), key)
                    .max(total.need.getOrDefault(key, BigInteger.ZERO))
                    .add(change).max(finalGoals.getOrDefault(key, BigInteger.ZERO));
            if (key == proof.request().target()) n = n.subtract(BigInteger.valueOf(proof.request().amount()));
            guard.integer(n);
            return n;
        }

        boolean replayStartup(Summary word, Summary total, Set<Integer> renewable, Set<Integer> spent,
                ArrayDeque<Integer> gains) {
            for (var e : word.need.entrySet()) {
                guard.work();
                int key = e.getKey();
                if (finite(key, renewable) && (word.delta.get(key).signum() < 0 ||
                        e.getValue().compareTo(remaining(total, key)) > 0)) return false;
            }
            for (var e : word.delta.entrySet()) {
                guard.work();
                if (e.getValue().signum() > 0 && renewable.add(e.getKey())) {
                    guard.keep(96);
                    gains.addLast(e.getKey());
                    spent.remove(e.getKey());
                } else if (e.getValue().signum() == 0 && word.need.get(e.getKey()).signum() > 0 &&
                        spent.contains(e.getKey()) && retainedRead(total, e.getKey())) {
                    spent.remove(e.getKey());
                }
            }
            return spent.isEmpty();
        }

        // One uniform binding per slot is valid in all input modes. Omitted
        // bindings can help, so failure to find a word remains inconclusive.
        Summary startupAction(Pattern pattern, Set<Integer> renewable, Summary total) {
            guard.keep(512);
            var inputs = new HashMap<Integer, Long>();
            var outputs = new HashMap<Integer, Long>();
            try {
                for (var input : pattern.inputs()) {
                    guard.work();
                    CapturedRecipe.Candidate<Integer> selected = null;
                    boolean paid = false;
                    for (var candidate : input.candidates()) {
                        guard.work();
                        int source = candidate.stack().what();
                        if (!finite(source, renewable)) { selected = candidate; break; }
                        // Prefer an actually held catalyst to an unfunded one.
                        // Debit all earlier slots before crediting any return.
                        if (paid) continue;
                        var copies = BigInteger.valueOf(input.multiplier());
                        var needed = copies.multiply(BigInteger.valueOf(candidate.stack().amount()))
                                .add(BigInteger.valueOf(inputs.getOrDefault(source, 0L)));
                        guard.integer(needed);
                        paid = needed.compareTo(remaining(total, source)) <= 0;
                        if (paid || selected == null) selected = candidate;
                    }
                    if (selected == null) return null;
                    guard.keep(384);
                    int key = selected.stack().what();
                    long n = Math.multiplyExact(selected.stack().amount(), input.multiplier());
                    inputs.merge(key, n, Math::addExact);
                    if (selected.reusable()) outputs.merge(key, n, Math::addExact);
                    if (selected.remaining() != null)
                        outputs.merge(selected.remaining(), input.multiplier(), Math::addExact);
                }
                for (var output : pattern.outputs()) {
                    guard.work(); guard.keep(96);
                    outputs.merge(output.what(), output.amount(), Math::addExact);
                }
            } catch (ArithmeticException notRepresentable) {
                return null;
            }
            var action = new Summary();
            for (var e : inputs.entrySet()) {
                guard.work();
                var amount = BigInteger.valueOf(e.getValue());
                action.add(e.getKey(), amount, amount.negate(), BigInteger.ZERO);
            }
            for (var e : outputs.entrySet()) {
                guard.work();
                action.output(e.getKey(), BigInteger.valueOf(e.getValue()));
            }
            return action;
        }

        // Programs are topologically ordered DAGs. A repeated reference is a
        // fresh execution, not a fresh copy of its arithmetic. Retire registers
        // on their last use; only uniquely owned summaries can be mutated.
        private Summary fold(List<Instruction> program, Map<String, Summary> recipes) {
            int n = program.size();
            require(n > 0);
            guard.keep(64L + 16L * n);
            int[] remaining = new int[n];
            for (int i = 0; i < n; i++) {
                guard.work();
                for (int child : program.get(i).children()) {
                    guard.work();
                    require(child >= 0 && child < i);
                    if (remaining[child] == Integer.MAX_VALUE) throw new Limit();
                    remaining[child]++;
                }
            }
            var slots = new Summary[n];
            for (int i = 0; i < n; i++) {
                var op = program.get(i);
                require(op.times() >= 0);
                Summary next;
                switch (op.kind()) {
                    case BATCH -> {
                        require(op.recipe() != null && op.children().isEmpty());
                        Summary recipe = recipes.get(op.recipe());
                        require(recipe != null);
                        next = recipe.repeat(op.times());
                    }
                    case REPEAT -> {
                        require(op.recipe() == null && op.children().size() == 1);
                        next = take(slots, remaining, op.children().get(0), 1).repeat(op.times());
                    }
                    case SEQUENCE -> {
                        require(op.recipe() == null && op.times() == 1);
                        next = null;
                        var children = op.children();
                        for (int at = 0; at < children.size();) {
                            int child = children.get(at);
                            int end = at + 1;
                            while (end < children.size() && children.get(end) == child) end++;
                            int copies = end - at;
                            var part = take(slots, remaining, child, copies).repeat(copies);
                            next = next == null ? part : join(next, part);
                            at = end;
                        }
                        if (next == null) next = emptySummary();
                    }
                    default -> throw new IllegalArgumentException("Unknown opcode");
                }
                if (i == n - 1) return next;
                if (remaining[i] != 0) {
                    slots[i] = next;
                    next.owners++;
                }
            }
            throw new AssertionError();
        }

        private Summary take(Summary[] slots, int[] remaining, int child, int uses) {
            var result = slots[child];
            if ((remaining[child] -= uses) == 0) {
                slots[child] = null;
                result.owners--;
            }
            return result;
        }

        private Summary emptySummary() {
            guard.keep(224);
            return new Summary();
        }

        private Summary join(Summary left, Summary right) {
            if (left == right) return left.repeat(2);
            if (right.owners == 0 && (left.owners > 0 || right.need.size() > left.need.size())) {
                right.combine(left, true);
                return right;
            }
            if (left.owners > 0) {
                var copy = emptySummary();
                copy.then(left);
                left = copy;
            }
            left.then(right);
            return left;
        }

        private final class Summary {
            int owners;
            final Map<Integer, BigInteger> need = new HashMap<>(), delta = new HashMap<>(), produced = new HashMap<>();
            void add(int key, BigInteger input, BigInteger change, BigInteger output) {
                guard.keep(384); need.merge(key, input, BigInteger::add); delta.merge(key, change, BigInteger::add); produced.merge(key, output, BigInteger::add);
            }
            void output(int key, BigInteger output) { add(key, BigInteger.ZERO, output, output); }
            void then(Summary child) { combine(child, false); }

            // Move the smaller key set into the larger one. Changing the
            // destination never changes which operation executes first.
            void combine(Summary child, boolean prepend) {
                Summary left = prepend ? child : this;
                Summary right = prepend ? this : child;
                for (int key : child.need.keySet()) {
                    guard.work(); guard.keep(384);
                    BigInteger previous = left.delta.getOrDefault(key, BigInteger.ZERO);
                    BigInteger required = left.need.getOrDefault(key, BigInteger.ZERO)
                            .max(right.need.getOrDefault(key, BigInteger.ZERO).subtract(previous));
                    BigInteger change = previous.add(right.delta.getOrDefault(key, BigInteger.ZERO));
                    BigInteger output = produced.getOrDefault(key, BigInteger.ZERO).add(child.produced.get(key));
                    guard.integer(required); guard.integer(change); guard.integer(output);
                    need.put(key, required); delta.put(key, change); produced.put(key, output);
                }
            }
            Summary repeat(long times) {
                if (times == 1) return this;
                var result = emptySummary();
                if (times == 0) return result;
                BigInteger count = BigInteger.valueOf(times);
                for (int key : need.keySet()) {
                    guard.work();
                    BigInteger required = need.get(key).add(delta.get(key).negate().max(BigInteger.ZERO).multiply(count.subtract(BigInteger.ONE)));
                    BigInteger change = delta.get(key).multiply(count), output = produced.get(key).multiply(count);
                    guard.integer(required); guard.integer(change); guard.integer(output);
                    result.add(key, required, change, output);
                }
                return result;
            }
        }
    }

    static void require(boolean condition) { if (!condition) throw new IllegalArgumentException("Invalid captured certificate"); }

    /** Conservative cumulative allocations, including discarded intermediate integers. */
    static final class Guard {
        long work, bytes;
        Guard(long work, long bytes) { if (work <= 0 || bytes <= 0) throw new IllegalArgumentException("Invalid proof limits"); this.work = work; this.bytes = bytes; }
        void work() { if (--work < 0) throw new Limit(); }
        void terms(long cost) {
            if (cost < 0 || cost > work) throw new Limit();
            work -= cost;
            keep(128L * cost);
        }
        void keep(long size) { if (size < 0 || size > bytes) throw new Limit(); bytes -= size; }
        void integer(BigInteger value) { keep(80L + ((long) value.bitLength() + 32) / 8); }
        void text(String value) { keep(64L + 2L * value.length()); }
    }

    public static final class Limit extends RuntimeException {
        private Limit() { super("Candidate proof export/replay limit", null, false, false); }
    }

    public static void write(Path path, Certificate proof) throws IOException { CapturedProofCodec.write(path, proof); }
    public static Certificate read(Path path) throws IOException { return CapturedProofCodec.read(path); }

    public static void main(String[] args) throws IOException {
        var proof = read(Path.of(args[0]));
        var replay = verify(proof, 20_000_000, 128L << 20);
        System.out.println("candidate_coverage=" + replay.coverage() + "; complete=" + proof.coverage().complete() +
                "; execution=" + replay.execution() + "; conditional=" + replay.conditional() +
                "; evidence=" + replay.evidence() + "; checked_in_snapshot=" + replay.checked());
        if (replay.coverage() != CountProof.Verdict.VERIFIED || replay.witnessPresent() && replay.execution() != CountProof.Verdict.VERIFIED ||
                proof.evidence() != null && replay.evidence() != CountProof.Verdict.VERIFIED)
            throw new IllegalStateException("Incomplete or invalid captured certificate");
    }
}
