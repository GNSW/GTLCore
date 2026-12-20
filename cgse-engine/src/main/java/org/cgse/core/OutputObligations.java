// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/** Separates requested external material from outputs of accepted physical batches. */
public final class OutputObligations<K> {

    /** A guaranteed return; amount is the total for this physical dispatch, not a per-run amount. */
    public record ReturnChoice<K>(int inputSlot, K predicted, Set<K> allowed, long amount) {
        public ReturnChoice {
            if (inputSlot < 0 || amount <= 0) throw new IllegalArgumentException("Invalid return choice");
            Objects.requireNonNull(predicted);
            allowed = Set.copyOf(allowed);
            if (!allowed.contains(predicted)) throw new IllegalArgumentException("Predicted return is not allowed");
        }
    }

    public record Flight<K>(long id, String recipe, long runs, Map<K, Long> remaining, boolean ambiguous,
                            List<ReturnChoice<K>> choices) {

        public Flight(long id, String recipe, long runs, Map<K, Long> remaining, boolean ambiguous) {
            this(id, recipe, runs, remaining, ambiguous, List.of());
        }

        public Flight {
            if (id <= 0 || runs <= 0 || recipe.isEmpty()) throw new IllegalArgumentException("Invalid output owner");
            remaining = GraphRecipe.amounts(remaining);
            choices = List.copyOf(choices);
            validate(remaining, choices, Set.of());
        }
    }

    /** predicted is the obligation retired; the caller must credit only the actual received key. */
    public record Receipt<K>(K predicted, long amount, long preparingAmount, boolean changed) {}

    public record Snapshot<K>(Map<K, Long> external, List<Flight<K>> flights, long nextId) {

        public Snapshot {
            external = GraphRecipe.amounts(external);
            flights = List.copyOf(flights);
        }
    }

    private final Map<K, Long> external = new LinkedHashMap<>();
    private final Map<Long, Ticket<K>> flights = new LinkedHashMap<>();
    private final Map<K, Due<K>> byKey = new HashMap<>();
    // Only a homogeneous set of outstanding providers can give a useful
    // machine availability hint. Forget mixed keys until the queue drains.
    private final Map<K, Object> providers = new HashMap<>();
    private final Map<K, ChoiceLine<K>> alternatives = new HashMap<>();
    private long nextId = 1;

    public OutputObligations(Map<K, Long> external) {
        this.external.putAll(GraphRecipe.amounts(external));
    }

    public OutputObligations(Snapshot<K> state) {
        external.putAll(state.external());
        for (Flight<K> flight : state.flights()) add(flight);
        if (state.nextId() < nextId) throw new IllegalArgumentException("Output owner sequence moved backwards");
        nextId = state.nextId();
    }

    public void dispatch(String recipe, long runs, Map<K, Long> outputs, boolean ambiguous) {
        dispatch(recipe, runs, outputs, ambiguous, List.of());
    }

    public long dispatch(String recipe, long runs, Map<K, Long> outputs, boolean ambiguous, List<ReturnChoice<K>> choices) {
        if (!capacityAvailable()) throw new IllegalStateException("Too many in-flight batches");
        if (!compatible(outputs, choices)) throw new IllegalStateException("Overlapping return domains");
        long id = nextId;
        add(new Flight<>(id, recipe, runs, outputs, ambiguous, choices));
        return id;
    }

    /** Identical return contracts are interchangeable; different overlapping domains are not. */
    public boolean compatible(Map<K, Long> outputs, List<ReturnChoice<K>> choices) {
        if (choices.isEmpty() && alternatives.isEmpty()) return true;
        if (!validate(outputs, choices, alternatives.keySet())) return false;
        for (var choice : choices) for (K key : choice.allowed()) {
            var group = alternatives.get(key);
            if (external.containsKey(key) || group == null && byKey.containsKey(key) ||
                    group != null && !interchangeable(choice, group.first.choice)) return false;
        }
        return true;
    }

    private static <K> boolean interchangeable(ReturnChoice<K> left, ReturnChoice<K> right) {
        return left.predicted().equals(right.predicted()) && left.allowed().equals(right.allowed());
    }

    // Check the contract and report any fixed outputs that would overlap
    // a live variable return. Only unrelated domains need a slot index.
    private static <K> boolean validate(Map<K, Long> outputs, List<ReturnChoice<K>> choices, Set<K> active) {
        if (choices.isEmpty()) {
            if (active.isEmpty()) return true;
            for (K key : outputs.keySet()) if (active.contains(key)) return false;
            return true;
        }
        var first = choices.get(0);
        boolean shared = true;
        if (choices.size() > 1) {
            for (var choice : choices) if (!interchangeable(first, choice)) {
                shared = false;
                break;
            }
        }
        if (shared) {
            // The predicted key must be exhausted exactly. Everything
            // else is fixed, and has to lie outside the whole domain.
            long left = outputs.getOrDefault(first.predicted(), 0L);
            for (var choice : choices) {
                if (left < choice.amount()) throw new IllegalArgumentException("Return exceeds predicted output");
                left -= choice.amount();
            }
            if (left != 0) throw new IllegalArgumentException("Return overlaps fixed output");
            if (outputs.size() == 1) return true;
            boolean available = true;
            for (K key : outputs.keySet()) {
                if (key.equals(first.predicted())) continue;
                if (first.allowed().contains(key)) throw new IllegalArgumentException("Return overlaps fixed output");
                if (active.contains(key)) available = false;
            }
            return available;
        }
        Map<K, ReturnChoice<K>> domain = new HashMap<>();
        Map<K, Long> fixed = new HashMap<>(outputs);
        for (var choice : choices) {
            for (K key : choice.allowed()) {
                var previous = domain.putIfAbsent(key, choice);
                if (previous != null && !interchangeable(previous, choice)) throw new IllegalArgumentException("Overlapping return choices");
            }
            long left = fixed.getOrDefault(choice.predicted(), 0L) - choice.amount();
            if (left < 0) throw new IllegalArgumentException("Return exceeds predicted output");
            if (left == 0) fixed.remove(choice.predicted());
            else fixed.put(choice.predicted(), left);
        }
        for (K key : fixed.keySet()) if (domain.containsKey(key)) throw new IllegalArgumentException("Return overlaps fixed output");
        for (K key : fixed.keySet()) if (active.contains(key)) return false;
        return true;
    }

    // Internal handoff only. GraphRecipe.dispatchOutputs and the runtime
    // supply immutable amounts and contracts. Public dispatch still snapshots
    // caller data. Keep the same key object through commit and final receipt.
    Long prepare(GraphRecipe<K> recipe, long runs, Map<K, Long> outputs, List<ReturnChoice<K>> choices) {
        if (!capacityAvailable()) throw new IllegalStateException("Too many in-flight batches");
        if (runs <= 0 || recipe.id().isEmpty()) throw new IllegalArgumentException("Invalid output owner");
        Long id = nextId;
        add(new Ticket<>(id, recipe.id(), runs, true, choices), outputs, choices);
        return id;
    }

    private void add(Flight<K> flight) {
        add(new Ticket<>(flight.id(), flight.recipe(), flight.runs(), flight.ambiguous(), flight.choices()),
                flight.remaining(), flight.choices());
    }

    private void add(Ticket<K> ticket, Map<K, Long> outputs, List<ReturnChoice<K>> choices) {
        if (ticket.id == Long.MAX_VALUE) throw new IllegalArgumentException("Output owner sequence exhausted");
        if (!compatible(outputs, choices)) throw new IllegalArgumentException("Overlapping saved return owners");
        if (flights.putIfAbsent(ticket.id, ticket) != null) throw new IllegalArgumentException("Duplicate output owner");
        outputs.forEach(ticket);
        for (Due<K> due = ticket.first; due != null; due = due.next) {
            var head = byKey.putIfAbsent(due.key, due);
            if (head == null) {
                due.newer = due.older = due;
            } else {
                due.newer = head;
                due.older = head.older;
                head.older.newer = due;
                head.older = due;
            }
        }
        for (int i = 0; i < choices.size(); i++) {
            var choice = choices.get(i);
            var owner = new ChoiceOwner<>(ticket, choice);
            ticket.choices.add(owner);
            var group = alternatives.get(choice.predicted());
            if (group == null) {
                group = new ChoiceLine<>();
                for (K key : choice.allowed()) alternatives.put(key, group);
            }
            group.addLast(owner);
        }
        if (ticket.first == null) flights.remove(ticket.id);
        nextId = Math.max(nextId, ticket.id + 1);
    }

    /** Called only after an actual return, never on a simulated insertion. */
    public void returned(K key, long amount) {
        receive(key, amount, 0);
    }

    public Receipt<K> receive(K key, long amount, long preparingId) {
        return receive(key, amount, preparingId, null);
    }

    interface ReturnObserver<K> {
        void returned(long owner, K key, long amount);
        default void completed(long owner, Object pool) {}
    }

    Receipt<K> receive(K key, long amount, long preparingId, ReturnObserver<K> observer) {
        CheckedAmounts.nonNegative(amount);
        var group = alternatives.get(key);
        if (group != null) {
            if (amount > receivable(key)) throw new IllegalStateException("Return exceeds choice owners");
            ReturnChoice<K> contract = group.first.choice;
            K predicted = contract.predicted();
            long remaining = amount, preparing = 0;
            while (remaining > 0) {
                var variable = group.first;
                long received = Math.min(remaining, variable.remaining);
                // Compatible choices share their complete domain and prediction,
                // so both FIFOs retire the same ticket, even across split receipts.
                var due = byKey.get(predicted);
                if (due.owner != variable.ticket || due.amount < received)
                    throw new IllegalStateException("Return owner mismatch");
                due.amount -= received;
                variable.remaining -= received;
                group.debit(received);
                remaining -= received;
                if (observer != null) observer.returned(variable.ticket.id, key, received);
                if (variable.ticket.id == preparingId) preparing = CheckedAmounts.add(preparing, received);
                if (variable.remaining == 0) {
                    group.remove(variable);
                    variable.ticket.choices.remove(variable);
                }
                if (due.amount == 0) retire(due, null);
            }
            if (group.first == null) for (K allowed : contract.allowed()) alternatives.remove(allowed, group);
            return new Receipt<>(predicted, amount, preparing, !predicted.equals(key));
        }
        long original = amount, preparing = 0;
        long supplied = Math.min(amount, external.getOrDefault(key, 0L));
        reduce(external, key, supplied);
        amount -= supplied;
        while (amount > 0) {
            var due = byKey.get(key);
            if (due == null) throw new IllegalStateException("Return has no output owner");
            var ticket = due.owner;
            long returned = Math.min(amount, due.amount);
            if (ticket.id == preparingId) preparing = CheckedAmounts.add(preparing, returned);
            if (ticket.pool != null && ticket.pool != providers.get(key)) ticket.pool = null;
            due.amount -= returned;
            amount -= returned;
            if (observer != null) observer.returned(ticket.id, key, returned);
            if (due.amount == 0) retire(due, observer);
        }
        return new Receipt<>(key, original, preparing, false);
    }

    /** Maximum real receipt; alternative keys do not add inventory to the exact forecast. */
    public long receivable(K key) {
        var group = alternatives.get(key);
        if (group == null) return CheckedAmounts.add(external(key), inFlight(key));
        return group.amount();
    }

    public Set<K> receivableKeys() {
        Set<K> keys = new LinkedHashSet<>(external.keySet());
        keys.addAll(byKey.keySet());
        keys.addAll(alternatives.keySet());
        return Set.copyOf(keys);
    }

    public boolean hasChoices() { return !alternatives.isEmpty(); }

    public boolean variableKey(K key) { return alternatives.containsKey(key); }

    /** Commit a successful handoff. A synchronous receipt may already have retired this owner. */
    public void confirm(long id) {
        confirm(id, null);
    }

    void confirm(Long id, Object pool) {
        Ticket<K> ticket = flights.get(id);
        if (ticket != null) {
            ticket.ambiguous = false;
            ticket.pool = pool;
            if (pool == null && providers.isEmpty()) return;
            for (var due = ticket.first; due != null; due = due.next) {
                if (pool != null && due.newer == due && !external.containsKey(due.key))
                    providers.put(due.key, pool);
                else if (providers.get(due.key) != pool) providers.remove(due.key);
            }
        }
    }

    /** Only the runtime's no-receipts rejection path may discard a prepared owner. */
    public void reject(long id) {
        Ticket<K> ticket = flights.remove(id);
        if (ticket == null) return;
        for (var due = ticket.first; due != null; due = due.next) unlink(due);
        for (var choice : ticket.choices) {
            var group = alternatives.get(choice.choice.predicted());
            group.remove(choice);
            if (group.first == null) for (K key : choice.choice.allowed()) alternatives.remove(key, group);
        }
    }

    private void retire(Due<K> due, ReturnObserver<K> observer) {
        unlink(due);
        var ticket = due.owner;
        if (due.prev == null) ticket.first = due.next;
        else due.prev.next = due.next;
        if (due.next == null) ticket.last = due.prev;
        else due.next.prev = due.prev;
        if (ticket.first == null) {
            flights.remove(ticket.id);
            if (ticket.pool != null && observer != null) observer.completed(ticket.id, ticket.pool);
        }
    }

    private void unlink(Due<K> due) {
        if (due.newer == due) {
            byKey.remove(due.key);
            if (!providers.isEmpty()) providers.remove(due.key);
        } else {
            due.older.newer = due.newer;
            due.newer.older = due.older;
            byKey.replace(due.key, due, due.newer);
        }
    }

    private static <K> void reduce(Map<K, Long> map, K key, long count) {
        long remaining = map.getOrDefault(key, 0L) - count;
        if (remaining < 0) throw new IllegalStateException("Negative output obligation");
        if (remaining == 0) map.remove(key);
        else map.put(key, remaining);
    }

    public Map<K, Long> external() {
        return GraphRecipe.amounts(external);
    }

    public void addExternal(Map<K, Long> additional) {
        for (K key : additional.keySet()) if (alternatives.containsKey(key)) throw new IllegalStateException("External supply overlaps return domain");
        if (!providers.isEmpty()) for (K key : additional.keySet()) providers.remove(key);
        additional.forEach((key, count) -> external.merge(key, CheckedAmounts.nonNegative(count), CheckedAmounts::add));
    }

    /** Postpone unreceived supply to make room for a physical batch's returns. */
    public void deferExternal(K key, long amount) {
        reduce(external, key, CheckedAmounts.nonNegative(amount));
    }

    public long external(K key) {
        return external.getOrDefault(key, 0L);
    }

    // A key already returned in full may be absent or point at a newer dispatch.
    // The oldest unfinished dispatch must head at least one remaining FIFO.
    // Inspect only this recipe's outputs, never the full in-flight ledger.
    long multiOutputProbeTicket(GraphRecipe<K> recipe, JitExecutionGraph<K> graph) {
        long oldest = Long.MAX_VALUE;
        for (K key : recipe.executionOutputs().keySet()) {
            if (!graph.singleSource(key) || external.containsKey(key)) return 0;
            var head = byKey.get(key);
            if (head == null) continue;
            var ticket = head.owner;
            if (ticket.ambiguous || !ticket.choices.isEmpty() || !recipe.id().equals(ticket.recipe)) return 0;
            oldest = Math.min(oldest, ticket.id);
        }
        return oldest == Long.MAX_VALUE ? 0 : oldest;
    }

    // A single-source pool may free one slot before the entire pool drains.
    // Only the final key of a complete ledger entry warrants a fresh probe.
    long outputProbeTicket(K key, String recipe, long receipt, boolean singleSource) {
        var head = byKey.get(key);
        if (head == null || !singleSource && head.newer != head || external.containsKey(key)) return 0;
        var ticket = head.owner;
        if (ticket.first != ticket.last || receipt < head.amount) return 0;
        if (ticket.ambiguous || !ticket.choices.isEmpty() || recipe != null && !recipe.equals(ticket.recipe)) return 0;
        return ticket.id;
    }

    public long inFlight(K key) {
        long count = 0;
        var head = byKey.get(key);
        if (head == null) return 0;
        var due = head;
        do {
            count = CheckedAmounts.add(count, due.amount);
            due = due.newer;
        } while (due != head);
        return count;
    }

    public Map<K, Long> inFlight() {
        Map<K, Long> result = new LinkedHashMap<>();
        for (var ticket : flights.values()) {
            for (var due = ticket.first; due != null; due = due.next)
                result.merge(due.key, due.amount, CheckedAmounts::add);
        }
        return GraphRecipe.amounts(result);
    }

    public Map<K, Long> all() {
        Map<K, Long> result = new LinkedHashMap<>(external);
        inFlight().forEach((key, count) -> result.merge(key, count, CheckedAmounts::add));
        return GraphRecipe.amounts(result);
    }

    public boolean capacityAvailable() {
        return flights.size() < 4096 && nextId < Long.MAX_VALUE;
    }

    public boolean hasFlights() {
        return !flights.isEmpty();
    }

    public boolean ambiguous() {
        return flights.values().stream().anyMatch(ticket -> ticket.ambiguous);
    }

    public void clear() {
        external.clear();
        flights.clear();
        byKey.clear();
        providers.clear();
        alternatives.clear();
    }

    public Snapshot<K> snapshot() {
        return new Snapshot<>(external, flights.values().stream().map(ticket -> new Flight<>(ticket.id, ticket.recipe, ticket.runs, ticket.remaining(), ticket.ambiguous,
                ticket.choices.stream().map(owner -> new ReturnChoice<>(owner.choice.inputSlot(), owner.choice.predicted(), owner.choice.allowed(), owner.remaining)).toList())).toList(), nextId);
    }

    // One live balance per (dispatch, output). A linear list preserves the
    // original output order for saves. A circular FIFO per key lets a late
    // rejection remove a middle ticket without searching other dispatches.
    private static final class Due<K> {
        final Ticket<K> owner;
        final K key;
        long amount;
        Due<K> prev, next;
        Due<K> older, newer;

        Due(Ticket<K> owner, K key, long amount) {
            this.owner = owner;
            this.key = key;
            this.amount = amount;
        }
    }

    private static final class Ticket<K> implements java.util.function.BiConsumer<K, Long> {
        final Long id;
        final long runs;
        final String recipe;
        boolean ambiguous;
        Object pool;
        Due<K> first, last;
        final List<ChoiceOwner<K>> choices;

        Ticket(Long id, String recipe, long runs, boolean ambiguous, List<ReturnChoice<K>> contracts) {
            this.id = id;
            this.recipe = recipe;
            this.runs = runs;
            this.ambiguous = ambiguous;
            choices = contracts.isEmpty() ? List.of() : new ArrayList<>(contracts.size());
        }

        @Override public void accept(K key, Long amount) {
            var due = new Due<>(this, key, amount);
            due.prev = last;
            if (last == null) first = due;
            else last.next = due;
            last = due;
        }

        Map<K, Long> remaining() {
            if (first == last) return Collections.singletonMap(first.key, first.amount);
            var result = new LinkedHashMap<K, Long>();
            for (var due = first; due != null; due = due.next) result.put(due.key, due.amount);
            return result;
        }
    }

    // One FIFO per interchangeable return domain, shared by all of
    // its aliases. Keep the balance once, not once per returned key.
    private static final class ChoiceLine<K> {
        ChoiceOwner<K> first, last;
        long total; // -1 for an aggregate outside the scalar range

        void addLast(ChoiceOwner<K> owner) {
            if (last == null) first = owner;
            else last.next = owner;
            owner.prev = last;
            last = owner;
            if (total >= 0) total = total > Long.MAX_VALUE - owner.remaining ? -1 : total + owner.remaining;
        }

        void debit(long amount) {
            if (total >= 0) total -= amount;
        }

        void remove(ChoiceOwner<K> owner) {
            if (owner.prev == null) first = owner.next;
            else owner.prev.next = owner.next;
            if (owner.next == null) last = owner.prev;
            else owner.next.prev = owner.prev;
            debit(owner.remaining);
        }

        long amount() {
            if (total >= 0) return total;
            // A standalone ledger may contain more than Long.MAX_VALUE
            // across owners. Preserve the checked read and allow a
            // rejection to bring the total back into range.
            long sum = 0;
            for (var due = first; due != null; due = due.next)
                sum = CheckedAmounts.add(sum, due.remaining);
            return total = sum;
        }
    }

    private static final class ChoiceOwner<K> {
        ChoiceOwner<K> prev, next;
        final Ticket<K> ticket;
        final ReturnChoice<K> choice;
        long remaining;

        ChoiceOwner(Ticket<K> ticket, ReturnChoice<K> choice) {
            this.ticket = ticket;
            this.choice = choice;
            remaining = choice.amount();
        }
    }
}
