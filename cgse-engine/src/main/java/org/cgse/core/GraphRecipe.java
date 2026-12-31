// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.Collections;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** One resolved input choice. Binding refers to the registered pattern, not a synthetic pattern. */
public final class GraphRecipe<K> {

    private final String id;
    private final String binding;
    private final List<Slot<K>> slots;
    private final Map<K, Long> outputs;
    private final Map<K, Long> inputs;
    private final Map<K, Long> configurationInputs;
    private final Map<K, Long> reusableInputs;
    private final Map<K, Long> executionOutputs;
    private final boolean inputReturns, productiveReturn;
    private volatile Dispatch<K> dispatch;

    public GraphRecipe(String id, String binding, List<Slot<K>> slots, Map<K, Long> outputs) {
        this.id = Objects.requireNonNull(id);
        this.binding = Objects.requireNonNull(binding);
        this.slots = List.copyOf(slots);
        this.outputs = amounts(outputs);
        if (this.outputs.isEmpty()) throw new IllegalArgumentException("Pattern without outputs");
        Map<K, Long> aggregated = new LinkedHashMap<>();
        Map<K, Long> configuration = null;
        Map<K, Long> reusable = null;
        boolean returns = false;
        boolean inspectSlots = this.slots.size() <= this.outputs.size();
        for (Slot<K> slot : this.slots) {
            aggregated.merge(slot.key(), slot.amount(), CheckedAmounts::add);
            if (slot.configuration()) {
                if (configuration == null) configuration = new LinkedHashMap<>();
                configuration.merge(slot.key(), slot.amount(), CheckedAmounts::add);
            }
            if (slot.reusable()) {
                if (reusable == null) reusable = new LinkedHashMap<>();
                reusable.merge(slot.key(), slot.amount(), CheckedAmounts::add);
            }
            if (inspectSlots && !returns && this.outputs.containsKey(slot.key())) returns = true;
        }
        // Classify once on the smaller side; reuse the aggregation pass when
        // inputs are smaller. A one-output recipe must not probe every input.
        // Verification then needs no scan at each immutable batch boundary.
        if (!inspectSlots) for (K key : this.outputs.keySet()) if (aggregated.containsKey(key)) { returns = true; break; }
        this.inputReturns = returns;
        this.productiveReturn = returns && grows(aggregated, this.outputs);
        this.inputs = Collections.unmodifiableMap(aggregated);
        this.configurationInputs = configuration == null ? Collections.emptyMap() : Collections.unmodifiableMap(configuration);
        this.reusableInputs = reusable == null ? Map.of() : Collections.unmodifiableMap(reusable);
        if (reusable == null) this.executionOutputs = this.outputs;
        else {
            Map<K, Long> actual = new LinkedHashMap<>(this.outputs);
            reusable.forEach((key, amount) -> {
                long returned = actual.getOrDefault(key, 0L);
                if (returned < amount) throw new IllegalArgumentException("Missing reusable input balance");
                if (returned == amount) actual.remove(key);
                else actual.put(key, returned - amount);
            });
            if (actual.isEmpty()) throw new IllegalArgumentException("Pattern without physical outputs");
            this.executionOutputs = Collections.unmodifiableMap(actual);
        }
    }

    public String id() {
        return id;
    }

    public String binding() {
        return binding;
    }

    public List<Slot<K>> slots() {
        return slots;
    }

    public Map<K, Long> outputs() {
        return outputs;
    }

    public record Slot<K>(K key, long amount, int inputSlot, boolean configuration, boolean reusable) {

        public Slot(K key, long amount, int inputSlot, boolean configuration) {
            this(key, amount, inputSlot, configuration, false);
        }

        public Slot(K key, long amount, int inputSlot) {
            this(key, amount, inputSlot, false);
        }

        public Slot(K key, long amount) {
            this(key, amount, -1, false);
        }

        public Slot {
            Objects.requireNonNull(key);
            if (amount <= 0) throw new IllegalArgumentException("Non-positive input");
            if (inputSlot < -1) throw new IllegalArgumentException("Invalid input slot");
            if (reusable && !configuration) throw new IllegalArgumentException("Reusable input must be configuration");
        }
    }

    public Map<K, Long> inputs() {
        return inputs;
    }

    /** Logical returns include reusable tokens, even without a physical output. */
    boolean hasInputReturns() { return inputReturns; }

    private static <K> boolean grows(Map<K, Long> input, Map<K, Long> output) {
        for (var key : input.size() <= output.size() ? input.keySet() : output.keySet()) {
            Long debit = input.get(key);
            if (debit != null && debit < output.getOrDefault(key, 0L)) return true;
        }
        return false;
    }

    boolean productiveReturn() { return productiveReturn; }

    public Map<K, Long> configurationInputs() {
        return configurationInputs;
    }

    /** Sealed virtual supply tokens remain owned by the CPU and can configure every push. */
    public Map<K, Long> reusableInputs() {
        return reusableInputs;
    }

    /** A consumed configuration is charged per push; reusable tokens are exact read arcs. */
    public boolean batchSensitiveInputs() {
        return !configurationInputs.equals(reusableInputs);
    }

    /** Real machine returns; excludes the logical self-return of virtual supply tokens. */
    public Map<K, Long> executionOutputs() {
        return executionOutputs;
    }

    record Debit<K>(K key, long amount, long fixed) {}
    record Credit<K>(K key, long maxRuns, long net, long withdrawn) {}
    record Dispatch<K>(List<Debit<K>> inputs, List<Credit<K>> outputs) {}

    /** Combine repeated slots and split the fixed and proportional terms once.
     * Catalog entries never sent to a machine don't need the extra tables. */
    Dispatch<K> dispatch() {
        var cached = dispatch;
        if (cached != null) return cached;
        var debits = new ArrayList<Debit<K>>(inputs.size());
        inputs.forEach((key, unit) -> debits.add(new Debit<>(key, unit, configurationInputs.getOrDefault(key, 0L))));
        var credits = new ArrayList<Credit<K>>(executionOutputs.size());
        executionOutputs.forEach((key, unit) -> {
            long fixed = configurationInputs.getOrDefault(key, 0L);
            long net = unit - (inputs.getOrDefault(key, 0L) - fixed);
            credits.add(new Credit<>(key, Long.MAX_VALUE / unit, net, fixed - reusableInputs.getOrDefault(key, 0L)));
        });
        return dispatch = new Dispatch<>(List.copyOf(debits), List.copyOf(credits));
    }

    /** Logical planning reserves a safe upper bound; each real push consumes one configuration. */
    public Map<K, Long> dispatchInputs(long batch) {
        if (batch == 1 && reusableInputs.isEmpty()) return inputs;
        if (batch > 0 && configurationInputs.isEmpty()) return scale(inputs, batch);
        Map<K, Long> result = new LinkedHashMap<>();
        for (Slot<K> slot : slots) if (!slot.reusable()) result.merge(slot.key(), CheckedAmounts.multiply(slot.amount(), slot.configuration() ? 1 : batch), CheckedAmounts::add);
        return batch > 0 ? Collections.unmodifiableMap(result) : amounts(result);
    }

    Map<K, Long> dispatchOutputs(long batch) {
        return scale(executionOutputs, batch);
    }

    /** Only positive batches of immutable, already validated ports. */
    private static <K> Map<K, Long> scale(Map<K, Long> ports, long batch) {
        if (batch == 1 || ports.isEmpty()) return ports;
        if (ports.size() == 1) {
            var entry = ports.entrySet().iterator().next();
            return Collections.singletonMap(entry.getKey(), CheckedAmounts.multiply(entry.getValue(), batch));
        }
        var result = new LinkedHashMap<K, Long>();
        ports.forEach((key, value) -> result.put(key, CheckedAmounts.multiply(value, batch)));
        return Collections.unmodifiableMap(result);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof GraphRecipe<?> recipe && id.equals(recipe.id) && binding.equals(recipe.binding) &&
                slots.equals(recipe.slots) && outputs.equals(recipe.outputs);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, binding, slots, outputs);
    }

    @Override
    public String toString() {
        return "GraphRecipe[id=" + id + ", binding=" + binding + ", slots=" + slots + ", outputs=" + outputs + "]";
    }

    public static <K> Map<K, Long> amounts(Map<K, Long> source) {
        return amounts(source, false);
    }

    static <K> Map<K, Long> amounts(Map<K, Long> source, boolean index) {
        if (PlanningInventory.hasWideAmounts(source))
            throw new IllegalArgumentException("Physical amount exceeds transfer range");
        // Size and iteration may observe different revisions of a copy-on-write map.
        var entries = source.entrySet().iterator();
        if (!entries.hasNext()) return Collections.emptyMap();
        Map<K, Long> result = null;
        do {
            var entry = entries.next();
            K key = Objects.requireNonNull(entry.getKey());
            Long value = entry.getValue();
            CheckedAmounts.nonNegative(value);
            if (result == null) {
                if (!entries.hasNext()) return value == 0 ? Collections.emptyMap() : Collections.singletonMap(key, value);
                result = index ? new ReceiptAmounts<>() : new LinkedHashMap<>();
            }
            if (value != 0) result.put(key, value);
        } while (entries.hasNext());
        return ReceiptAmounts.freeze(result);
    }
}
