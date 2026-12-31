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

    private Map<K, Long> external = new LinkedHashMap<>();
    private Ticket<K> oldest, latest;
    private int flights;
    private Map<Long, Ticket<K>> index;
    private final Map<K, Due<K>> byKey = new HashMap<>();
    // MIXED permits only speculative probes from live confirmed owners.
    // Unknown external or variable sources cannot identify a free slot.
    private static final Object MIXED = new Object();
    private Map<K, Object> providers = new HashMap<>();
    private final Map<K, ChoiceLine<K>> alternatives = new HashMap<>();
    private long nextId = 1;
    private final long firstLiveId;

    public OutputObligations(Map<K, Long> external) {
        this.external.putAll(GraphRecipe.amounts(external));
        firstLiveId = nextId;
    }

    public OutputObligations(Snapshot<K> state) {
        external.putAll(state.external());
        for (Flight<K> flight : state.flights()) add(flight);
        if (state.nextId() < nextId) throw new IllegalArgumentException("Output owner sequence moved backwards");
        nextId = state.nextId();
        firstLiveId = nextId;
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
    // caller data. A synchronous receipt can retire the owner inside push.
    long prepare(GraphRecipe<K> recipe, long runs, Map<K, Long> outputs, List<ReturnChoice<K>> choices) {
        if (!capacityAvailable()) throw new IllegalStateException("Too many in-flight batches");
        if (runs <= 0 || recipe.id().isEmpty()) throw new IllegalArgumentException("Invalid output owner");
        long id = nextId;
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
        // New ids are monotone. Preserve arbitrary snapshot order (including
        // holes) without assuming restored ids arrive in sorted order.
        if (ticket.id < nextId && index == null) indexOwners();
        if (index != null && index.putIfAbsent(ticket.id, ticket) != null)
            throw new IllegalArgumentException("Duplicate output owner");
        if (latest == null) oldest = ticket;
        else latest.after = ticket;
        ticket.before = latest;
        latest = ticket;
        flights++;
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
        if (ticket.first == null) retire(ticket);
        nextId = Math.max(nextId, ticket.id + 1);
    }

    // The provider confirms or rejects the tail. A receipt already has the
    // exact ticket through its per-key FIFO. Only arbitrary id lookups and
    // out-of-order restores need a second index in addition to emission order.
    private void indexOwners() {
        index = new HashMap<>();
        for (var t = oldest; t != null; t = t.after) index.put(t.id, t);
    }

    private Ticket<K> find(long id) {
        if (latest == null) return null;
        if (latest.id == id) return latest;
        if (index == null) {
            // This also covers a synchronous receipt before confirmation.
            if (id < oldest.id || id > latest.id) return null;
            indexOwners();
        }
        return index.get(id);
    }

    private void retire(Ticket<K> t) {
        if (t.before == null) oldest = t.after;
        else t.before.after = t.after;
        if (t.after == null) latest = t.before;
        else t.after.before = t.before;
        if (--flights == 0) index = null;
        else if (index != null) index.remove(t.id);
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
        default void possible(long owner, Object pool) {}
    }

    K prediction(K key) {
        var group = alternatives.get(key);
        return group == null ? key : group.first.choice.predicted();
    }

    Receipt<K> receive(K key, long amount, long preparingId, ReturnObserver<K> observer) {
        K predicted = prediction(key);
        boolean changed = !predicted.equals(key);
        var notices = observer == null ? null : new Notices<K>();
        long preparing = credit(key, predicted, amount, preparingId, notices);
        if (notices != null) notices.publish(observer, key);
        return new Receipt<>(predicted, amount, preparing, changed);
    }

    // A receipt can pay several owners. Publish timing samples only after
    // both ledgers agree, using the detached FIFO prefix as the event list.
    // Retired entries keep their paid amounts. At most one live entry is
    // partially paid, and receives the balance of the notification.
    static final class Notices<K> {
        private Due<K> first, live;
        private long paid;
        private Object source;

        // A settled, single-pool key can warrant a capacity check even when
        // a previous key came from a mix. Never restore owner attribution.
        Object publish(ReturnObserver<K> observer, K key) {
            Object provider = source;
            source = null;
            var due = first;
            var end = live;
            long left = paid;
            first = live = null;
            paid = 0;
            while (left > 0) {
                var ticket = due.owner;
                long portion = due == end ? left : due.amount;
                left -= portion;
                observer.returned(ticket.id, key, portion);
                if (provider != null && ticket.first == null) {
                    if (ticket.pool != null) {
                        if (provider == MIXED) observer.possible(ticket.id, ticket.pool);
                        else observer.completed(ticket.id, ticket.pool);
                    } else if (ticket.mixedPrefix && provider != MIXED && left == 0) return provider;
                }
                due = due.newer;
            }
            return null;
        }
    }

    // Verify the entire owner prefix before changing even its first ticket.
    // The common single-owner path needs no temporary collection. The prefix
    // sum is bounded by this receipt, even for orders larger than a long.
    long credit(K key, K predicted, long amount, long preparingId, Notices<K> notices) {
        if (CheckedAmounts.nonNegative(amount) == 0) return 0;
        var group = alternatives.isEmpty() ? null : alternatives.get(key);
        long supply = external.isEmpty() || group != null ? 0 : external(predicted);
        if (amount <= supply) {
            reduce(external, predicted, amount);
            return 0;
        }
        amount -= supply;
        var head = byKey.get(predicted);
        if (head == null) throw new IllegalStateException("Return exceeds owners");
        var provider = providers.isEmpty() ? null : providers.get(predicted);
        var end = head;
        var choice = group == null ? null : group.first;
        long needed = amount;
        while (true) {
            long portion = Math.min(needed, end.amount);
            if (group != null) {
                // Compatible choices share their entire return domain. The
                // two queues must refer to the same ticket at each boundary.
                long pending = portion;
                while (pending > 0) {
                    if (choice == null || choice.ticket != end.owner)
                        throw new IllegalStateException("Return owner mismatch");
                    pending -= choice.remaining;
                    choice = choice.next;
                }
                if (portion == end.amount && (pending < 0 || choice != null && choice.ticket == end.owner))
                    throw new IllegalStateException("Return owner mismatch");
            }
            needed -= portion;
            if (needed == 0) {
                if (portion == end.amount) end = end.newer == head ? null : end.newer;
                break;
            }
            end = end.newer;
            if (end == head) throw new IllegalStateException("Return exceeds owners");
        }
        if (head != end) unlink(head, end, group, supply, provider);
        else if (supply > 0) external.remove(predicted);

        // No material-index mutation remains. Retire along the old links;
        // a partially funded tail stays the head for the next receipt.
        if (notices != null) {
            notices.first = head;
            notices.live = end;
            notices.paid = amount;
            notices.source = group == null && supply == 0 ? provider : null;
        }
        long preparing = 0;
        for (var due = head; amount > 0; due = due.newer) {
            var ticket = due.owner;
            long returned = Math.min(amount, due.amount);
            if (ticket.id == preparingId) preparing += returned;
            // Preserve a contested owner only for a complete final key.
            // Its identity is FIFO attribution, not evidence of a free slot.
            boolean last = due.amount == returned && ticket.first == ticket.last;
            // Keep only a sequence of completely paid keys from known providers.
            if (!last) ticket.mixedPrefix = due.amount == returned && group == null && supply == 0 &&
                    provider != null && (ticket.mixedPrefix || ticket.pool != null && provider == MIXED);
            if (ticket.pool != provider && !(provider == MIXED && last)) ticket.pool = null;
            amount -= returned;
            if (group != null) {
                group.debit(returned);
                long left = returned;
                while (left > 0) {
                    var variable = group.first;
                    long part = Math.min(left, variable.remaining);
                    variable.remaining -= part;
                    left -= part;
                    if (variable.remaining == 0) {
                        group.remove(variable);
                        ticket.choices.remove(variable);
                    }
                }
            }
            if (due.amount == returned) retire(due);
            else due.amount -= returned;
        }
        return preparing;
    }

    /** One index edit per receipt, before any destructive FIFO update. */
    private void unlink(Due<K> head, Due<K> next, ChoiceLine<K> group, long supply, Object provider) {
        try {
            if (supply > 0) external.remove(head.key);
            if (next == null) {
                if (group != null) for (K allowed : group.first.choice.allowed()) alternatives.remove(allowed, group);
                if (provider != null) providers.remove(head.key);
                byKey.remove(head.key);
            } else byKey.put(head.key, next);
        } catch (RuntimeException | Error failure) {
            if (supply > 0) external.put(head.key, supply);
            if (next == null) {
                if (group != null) for (K allowed : group.first.choice.allowed()) alternatives.put(allowed, group);
                if (provider != null) providers.put(head.key, provider);
            }
            throw failure;
        }
        if (next != null) {
            head.older.newer = next;
            next.older = head.older;
        }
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

    void confirm(long id, Object pool) {
        Ticket<K> ticket = find(id);
        if (ticket != null) {
            ticket.ambiguous = false;
            ticket.pool = pool;
            if (pool == null && providers.isEmpty()) return;
            for (var due = ticket.first; due != null; due = due.next) {
                if (pool != null && due.newer == due && !external.containsKey(due.key))
                    providers.put(due.key, pool);
                else if (pool == null) providers.remove(due.key);
                else {
                    Object known = providers.get(due.key);
                    if (known == pool || known == MIXED) continue;
                    // A restored FIFO can stay nonempty for the entire order.
                    // Its owners carry no token. Only the new suffix can suggest
                    // a fresh probe, and only after an owner settles in full.
                    var previous = due.older.owner;
                    if (known != null || previous.id < firstLiveId && id >= firstLiveId &&
                            !previous.ambiguous && previous.choices.isEmpty() && ticket.choices.isEmpty() &&
                            !external.containsKey(due.key)) providers.put(due.key, MIXED);
                }
            }
        }
    }

    /** Only the runtime's no-receipts rejection path may discard a prepared owner. */
    public void reject(long id) {
        Ticket<K> ticket = find(id);
        if (ticket == null) return;
        retire(ticket);
        for (var due = ticket.first; due != null; due = due.next) unlink(due);
        for (var choice : ticket.choices) {
            var group = alternatives.get(choice.choice.predicted());
            group.remove(choice);
            if (group.first == null) for (K key : choice.choice.allowed()) alternatives.remove(key, group);
        }
    }

    private void retire(Due<K> due) {
        var ticket = due.owner;
        if (due.prev == null) ticket.first = due.next;
        else due.prev.next = due.next;
        if (due.next == null) ticket.last = due.prev;
        else due.next.prev = due.prev;
        if (ticket.first == null) retire(ticket);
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

    /**
     * Stage just the replaceable external window. Physical tickets, return
     * order and machine pool identity stay with this ledger. The publisher
     * performs no hashing, validation or allocation during the owner swap.
     */
    Runnable prepareWindow(Map<K, Long> window) {
        var next = new LinkedHashMap<>(GraphRecipe.amounts(window));
        var kept = providers.isEmpty() || next.isEmpty() ? providers : new HashMap<>(providers);
        for (K key : next.keySet()) {
            if (alternatives.containsKey(key)) throw new IllegalStateException("External supply overlaps return domain");
            if (!kept.isEmpty()) kept.remove(key);
        }
        return () -> {
            external = next;
            providers = kept;
        };
    }

    public void addExternal(Map<K, Long> additional) {
        var delta = GraphRecipe.amounts(additional);
        delta.forEach((key, count) -> {
            if (alternatives.containsKey(key)) throw new IllegalStateException("External supply overlaps return domain");
            CheckedAmounts.add(external(key), count);
        });
        if (!providers.isEmpty()) for (K key : delta.keySet()) providers.remove(key);
        delta.forEach((key, count) -> external.merge(key, count, CheckedAmounts::add));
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
    long multiOutputProbeTicket(GraphRecipe<K> recipe, JitExecutionGraph<K> graph, boolean lastOnly,
                                ExecutionCounts<String> runs, ExecutionCounts<K> produced) {
        long oldest = Long.MAX_VALUE;
        for (K key : recipe.executionOutputs().keySet()) {
            if (external.containsKey(key)) return 0;
            // Several patterns may produce a catalyst. After priming,
            // the pending suffix can still have a single live producer.
            if (!graph.singleSource(key) &&
                    !soleRemaining(recipe, key, runs, produced)) return 0;
            var head = byKey.get(key);
            if (head == null) continue;
            var ticket = head.owner;
            if (ticket.ambiguous || !ticket.choices.isEmpty() || !recipe.id().equals(ticket.recipe)) return 0;
            // After a failed early check, require the same sole owner on
            // every nonempty output queue before subscribing a second time.
            if (lastOnly && (head.newer != head || oldest != Long.MAX_VALUE && oldest != ticket.id)) return 0;
            oldest = Math.min(oldest, ticket.id);
        }
        return oldest == Long.MAX_VALUE ? 0 : oldest;
    }

    private static <K> boolean soleRemaining(GraphRecipe<K> recipe, K key, ExecutionCounts<String> runs,
                                              ExecutionCounts<K> produced) {
        long units = recipe.executionOutputs().get(key);
        long pending = produced.capped(key);
        // Do not infer equality of two saturated totals.
        if (pending == Long.MAX_VALUE)
            return produced.exact(key).equals(runs.exact(recipe.id()).multiply(java.math.BigInteger.valueOf(units)));
        return pending % units == 0 && pending / units == runs.capped(recipe.id());
    }

    // A carrier can be produced by a startup recipe and then owned by a
    // single running stage. Use the same suffix test as split-output stages.
    long outputProbeTicket(K key, GraphRecipe<K> recipe, JitExecutionGraph<K> graph,
                           ExecutionCounts<String> runs, ExecutionCounts<K> produced) {
        boolean single = graph.singleSource(key) || soleRemaining(recipe, key, runs, produced);
        return outputProbeTicket(key, recipe.id(), Long.MAX_VALUE, single);
    }

    // A single-source pool may free one slot before the entire pool drains.
    long outputProbeTicket(K key, String recipe, long receipt, boolean singleSource) {
        var head = byKey.get(key);
        if (head == null || !singleSource && head.newer != head ||
                recipe != null && !recipe.equals(head.owner.recipe)) return 0;
        return completing(head, receipt);
    }

    // Source eligibility belongs to subscription. The wake is addressed
    // to one exact ticket. Its last key may be a shared co-product, in
    // either receipt order. A wake only allows a new capacity check.
    long completingOwner(K key, long receipt) {
        var head = byKey.get(key);
        return head == null ? 0 : completing(head, receipt);
    }

    private long completing(Due<K> head, long receipt) {
        var ticket = head.owner;
        if (ticket.first != ticket.last || receipt < head.amount) return 0;
        if (ticket.ambiguous || !ticket.choices.isEmpty() || external.containsKey(head.key)) return 0;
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
        for (var ticket = oldest; ticket != null; ticket = ticket.after) {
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
        return flights < 4096 && nextId < Long.MAX_VALUE;
    }

    public boolean hasFlights() {
        return flights != 0;
    }

    public boolean ambiguous() {
        for (var t = oldest; t != null; t = t.after) if (t.ambiguous) return true;
        return false;
    }

    public void clear() {
        external.clear();
        index = null;
        oldest = latest = null;
        flights = 0;
        byKey.clear();
        providers.clear();
        alternatives.clear();
    }

    public Snapshot<K> snapshot() {
        var saved = new ArrayList<Flight<K>>(flights);
        for (var t = oldest; t != null; t = t.after) {
            saved.add(new Flight<>(t.id, t.recipe, t.runs, t.remaining(), t.ambiguous, t.remainingChoices()));
        }
        return new Snapshot<>(external, saved, nextId);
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
        Ticket<K> before, after;
        final long id;
        final long runs;
        final String recipe;
        boolean ambiguous;
        boolean mixedPrefix;
        Object pool;
        Due<K> first, last;
        final List<ChoiceOwner<K>> choices;

        Ticket(long id, String recipe, long runs, boolean ambiguous, List<ReturnChoice<K>> contracts) {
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

        List<ReturnChoice<K>> remainingChoices() {
            if (choices.isEmpty()) return List.of();
            var result = new ArrayList<ReturnChoice<K>>(choices.size());
            for (var owner : choices) {
                // Untouched return contracts are immutable. Only split receipts need a copy.
                var c = owner.choice;
                result.add(owner.remaining == c.amount() ? c :
                        new ReturnChoice<>(c.inputSlot(), c.predicted(), c.allowed(), owner.remaining));
            }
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
