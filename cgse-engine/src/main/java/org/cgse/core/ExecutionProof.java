// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Independent checks for execution exclusions, without replaying the search algorithm. */
public final class ExecutionProof {

    private ExecutionProof() {}

    public enum Kind {
        BACKWARD_CLOSURE,
        FORWARD_BOUNDARY,
        STARTUP_BOX,
        // Append: ordinals of existing serialized proof kinds remain stable.
        FORWARD_DOMINANCE
    }

    public record Certificate(String scope, Kind kind, List<BigInteger> initial, List<BigInteger> goal,
                              List<List<BigInteger>> inputs, List<List<BigInteger>> outputs,
                              List<List<BigInteger>> states, Set<Integer> marked) {

        public Certificate {
            initial = List.copyOf(initial);
            goal = List.copyOf(goal);
            inputs = inputs.stream().map(List::copyOf).toList();
            outputs = outputs.stream().map(List::copyOf).toList();
            states = states.stream().map(List::copyOf).toList();
            marked = Set.copyOf(marked);
        }
    }

    /**
     * Independent transition relation in the caller's place and transition order.
     * With a nonempty boundary the statement is conditional: any successful
     * sequence must cross at least one of the listed transitions.
     */
    public record Target(List<BigInteger> initial, List<BigInteger> goal,
                         List<List<BigInteger>> inputs, List<List<BigInteger>> outputs, Set<Integer> boundary) {
        public Target(List<BigInteger> initial, List<BigInteger> goal,
                      List<List<BigInteger>> inputs, List<List<BigInteger>> outputs) {
            this(initial, goal, inputs, outputs, Set.of());
        }

        public Target {
            initial = List.copyOf(initial);
            goal = List.copyOf(goal);
            inputs = inputs.stream().map(List::copyOf).toList();
            outputs = outputs.stream().map(List::copyOf).toList();
            boundary = Set.copyOf(boundary);
        }
    }

    /** Standalone local lemma. The scope string is diagnostic. */
    public static CountProof.Verdict verify(Certificate proof, long maximumWork) {
        return verify(proof, maximumWork, unused -> {});
    }

    static CountProof.Verdict verify(Certificate proof, long maximumWork, java.util.function.LongConsumer charged) {
        if (maximumWork <= 0) return CountProof.Verdict.INCOMPLETE;
        if (proof == null) return CountProof.Verdict.INVALID;
        var check = new Replay(proof);
        return check.step(maximumWork, charged) ? check.result() : CountProof.Verdict.INCOMPLETE;
    }

    public static CountProof.Verdict verifyAgainst(Target expected, Certificate proof, long maximumWork) {
        if (maximumWork <= 0) return CountProof.Verdict.INCOMPLETE;
        if (expected == null || proof == null) return CountProof.Verdict.INVALID;
        return new Replay(expected, proof).advance(maximumWork);
    }

    /** A grant may end at any coordinate, including during input validation.
     * The checker has no graph solver, budget or thread-local state. */
    public static final class Replay {
        private final Certificate proof;
        private final Iterator<Integer> marked;
        private final int size;
        private final boolean forward;
        private Target expected;
        private int phase, vector, coordinate, state, recipe;
        private List<BigInteger> next;
        private CountProof.Verdict result;

        // Scratch for the forward invariant. Build the sparse debit index on
        // demand, so even an interrupted first scan pays for what it touches.
        private final List<BitSet> required = new ArrayList<>();
        private final Set<List<BigInteger>> states = new HashSet<>();
        private final BitSet nonIncreasing = new BitSet(), decreasing = new BitSet();
        private final Map<List<BigInteger>, BigInteger> covered = new HashMap<>();
        private int dominanceCoordinate = -1;
        private List<BigInteger> group;
        private BigInteger value;

        Replay(Certificate proof) {
            this.proof = proof;
            size = proof.initial.size();
            marked = proof.marked.iterator();
            forward = proof.kind == Kind.FORWARD_BOUNDARY || proof.kind == Kind.FORWARD_DOMINANCE;
            if (proof.kind == null || size == 0 || size != proof.goal.size() ||
                    proof.inputs.size() != proof.outputs.size() ||
                    proof.kind == Kind.BACKWARD_CLOSURE && !proof.marked.isEmpty()) result = CountProof.Verdict.INVALID;
        }

        public Replay(Target expected, Certificate proof) {
            this(proof);
            this.expected = Objects.requireNonNull(expected);
            if (size != expected.initial.size() || size != expected.goal.size() ||
                    proof.inputs.size() != expected.inputs.size() || proof.outputs.size() != expected.outputs.size() ||
                    expected.boundary.size() != (forward ? proof.marked.size() : 0)) result = CountProof.Verdict.INVALID;
        }

        public synchronized CountProof.Verdict advance(long maximumWork) {
            return step(maximumWork, unused -> {}) ? result : CountProof.Verdict.INCOMPLETE;
        }

        boolean step(long maximumWork, java.util.function.LongConsumer charged) {
            for (long used = 0; result == null && used < maximumWork; used++) {
                // Charge before changing a cursor, including on a worker handoff.
                charged.accept(1);
                advanceCursor();
            }
            return result != null;
        }

        /** One or more indivisible checks, with a durable cursor at every handoff. */
        long replay(PlanningBudget budget) {
            long checked = 0;
            while (result == null && (checked == 0 || budget.continueTurn())) {
                budget.check();
                checked++;
                advanceCursor();
            }
            return checked;
        }

        private void advanceCursor() {
            if (phase == 0) validate();
            else if (phase == 1) validateMark();
            else if (forward) forward();
            else if (proof.kind == Kind.STARTUP_BOX) startup();
            else backward();
        }

        CountProof.Verdict result() { return result; }

        private void validate() {
            int firstInput = 2, firstOutput = firstInput + proof.inputs.size();
            int firstState = firstOutput + proof.outputs.size();
            if (vector == firstState + proof.states.size()) {
                nonIncreasing.and(decreasing);
                if (proof.kind == Kind.FORWARD_DOMINANCE) dominanceCoordinate = nonIncreasing.nextSetBit(0);
                phase = 1;
                return;
            }
            List<BigInteger> values, anchor = null;
            if (vector == 0) {
                values = proof.initial;
                if (expected != null) anchor = expected.initial;
            } else if (vector == 1) {
                values = proof.goal;
                if (expected != null) anchor = expected.goal;
            } else if (vector < firstOutput) {
                values = proof.inputs.get(vector - firstInput);
                if (expected != null) anchor = expected.inputs.get(vector - firstInput);
            } else if (vector < firstState) {
                values = proof.outputs.get(vector - firstOutput);
                if (expected != null) anchor = expected.outputs.get(vector - firstOutput);
            } else values = proof.states.get(vector - firstState);
            if (values.size() != size || values.get(coordinate).signum() < 0 ||
                    anchor != null && (anchor.size() != size || !anchor.get(coordinate).equals(values.get(coordinate)))) {
                result = CountProof.Verdict.INVALID;
                return;
            }
            if (forward && vector >= firstInput && vector < firstOutput) {
                if (coordinate == 0) required.add(new BitSet());
                if (values.get(coordinate).signum() > 0) required.get(vector - firstInput).set(coordinate);
            }
            if (proof.kind == Kind.FORWARD_DOMINANCE && vector >= firstOutput && vector < firstState) {
                int output = vector - firstOutput;
                int sign = values.get(coordinate).compareTo(proof.inputs.get(output).get(coordinate));
                if (output == 0) nonIncreasing.set(coordinate);
                if (sign > 0) nonIncreasing.clear(coordinate);
                else if (sign < 0) decreasing.set(coordinate);
            }
            if (++coordinate == size) { coordinate = 0; vector++; }
        }

        private void validateMark() {
            if (marked.hasNext()) {
                int id = marked.next();
                // A startup box drops coordinates, never transitions. Only a
                // forward certificate may exclude exits from the transition set.
                if (id < 0 || id >= (forward ? proof.inputs.size() : size) ||
                        forward && expected != null && !expected.boundary.contains(id)) result = CountProof.Verdict.INVALID;
            } else {
                phase = 2;
                if (proof.kind == Kind.BACKWARD_CLOSURE) state = -1;
            }
        }

        // Outside the unlimited coordinates no enabled transition may
        // increase any coordinate. The goal must exceed one finite bound.
        private boolean grows;

        private void startup() {
            int k = coordinate++;
            if (phase == 2) {
                if (!proof.marked.contains(k) && proof.goal.get(k).compareTo(proof.initial.get(k)) > 0) {
                    phase = 3;
                    coordinate = 0;
                } else if (coordinate == size) result = CountProof.Verdict.INVALID;
                return;
            }
            if (recipe == proof.inputs.size()) {
                result = CountProof.Verdict.VERIFIED;
                return;
            }
            if (!proof.marked.contains(k)) {
                var debit = proof.inputs.get(recipe).get(k);
                if (debit.compareTo(proof.initial.get(k)) > 0) {
                    grows = false;
                    coordinate = size;
                } else grows |= proof.outputs.get(recipe).get(k).compareTo(debit) > 0;
            }
            if (coordinate == size) {
                if (grows) result = CountProof.Verdict.INVALID;
                coordinate = 0;
                recipe++;
            }
        }

        // The upward closure of states contains the goal (state = -1) and
        // every minimal predecessor, and excludes the initial marking.
        private int candidate;

        private void backward() {
            switch (phase) {
                case 2 -> {
                    if (state == -1) {
                        next = proof.goal;
                        phase = 3;
                    } else {
                        if (coordinate == 0) next = new ArrayList<>(size);
                        next.add(proof.inputs.get(recipe).get(coordinate).add(proof.states.get(state).get(coordinate)
                                .subtract(proof.outputs.get(recipe).get(coordinate)).max(BigInteger.ZERO)));
                        if (++coordinate == size) { coordinate = 0; phase = 3; }
                    }
                }
                case 3 -> {
                    if (candidate == proof.states.size()) result = CountProof.Verdict.INVALID;
                    else if (proof.states.get(candidate).get(coordinate).compareTo(next.get(coordinate)) > 0) {
                        coordinate = 0;
                        candidate++;
                    } else if (++coordinate == size) {
                        candidate = coordinate = 0;
                        if (state == -1 || ++recipe == proof.inputs.size()) {
                            state++;
                            recipe = 0;
                            phase = 4;
                        } else phase = 2;
                    }
                }
                case 4 -> {
                    if (state == proof.states.size()) result = CountProof.Verdict.VERIFIED;
                    else if (proof.states.get(state).get(coordinate).compareTo(proof.initial.get(coordinate)) > 0) {
                        coordinate = 0;
                        if (proof.inputs.isEmpty()) state++;
                        else phase = 2;
                    } else if (++coordinate == size) result = CountProof.Verdict.INVALID;
                }
                default -> throw new IllegalStateException("Invalid backward proof phase");
            }
        }

        private void forward() {
            switch (phase) {
                case 2 -> {
                    if (state < proof.states.size()) {
                        var marking = proof.states.get(state);
                        if (dominanceCoordinate < 0) { states.add(marking); state++; }
                        else if (coordinate < size) {
                            if (group == null) group = new ArrayList<>(size - 1);
                            if (coordinate != dominanceCoordinate) group.add(marking.get(coordinate));
                            coordinate++;
                        } else {
                            covered.merge(List.copyOf(group), marking.get(dominanceCoordinate), BigInteger::max);
                            states.add(marking); state++; coordinate = 0; group = null;
                        }
                    }
                    else if (!states.contains(proof.initial)) result = CountProof.Verdict.INVALID;
                    else { state = 0; phase = 3; }
                }
                case 3 -> {
                    if (state == proof.states.size()) result = CountProof.Verdict.VERIFIED;
                    else if (coordinate == size) result = CountProof.Verdict.INVALID; // Goal is reachable.
                    else if (proof.goal.get(coordinate).compareTo(proof.states.get(state).get(coordinate)) > 0) {
                        coordinate = 0;
                        recipe = 0;
                        phase = 4;
                    } else coordinate++;
                }
                case 4 -> {
                    if (recipe == proof.inputs.size()) { state++; coordinate = 0; phase = 3; }
                    else {
                        int input = required.get(recipe).nextSetBit(coordinate);
                        if (input < 0) { next = new ArrayList<>(size); coordinate = 0; phase = 5; }
                        else if (proof.inputs.get(recipe).get(input).compareTo(proof.states.get(state).get(input)) > 0) {
                            recipe++;
                            coordinate = 0;
                        } else coordinate = input + 1;
                    }
                }
                case 5 -> {
                    if (coordinate < size) {
                        next.add(proof.states.get(state).get(coordinate).subtract(proof.inputs.get(recipe).get(coordinate))
                                .add(proof.outputs.get(recipe).get(coordinate)));
                        coordinate++;
                    } else if (states.contains(next) || proof.marked.contains(recipe)) nextRecipe();
                    else if (dominanceCoordinate < 0) result = CountProof.Verdict.INVALID;
                    else { group = new ArrayList<>(size - 1); value = next.get(dominanceCoordinate); coordinate = 0; phase = 6; }
                }
                case 6 -> {
                    if (coordinate < size) {
                        if (coordinate != dominanceCoordinate) group.add(next.get(coordinate));
                        coordinate++;
                    } else {
                        var maximum = covered.get(group);
                        if (maximum == null || maximum.compareTo(value) < 0) result = CountProof.Verdict.INVALID;
                        else { group = null; value = null; nextRecipe(); }
                    }
                }
                default -> throw new IllegalStateException("Invalid forward proof phase");
            }
        }

        private void nextRecipe() {
            next = null; coordinate = 0; recipe++; phase = 4;
        }
    }
}
