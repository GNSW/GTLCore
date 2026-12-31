// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayList;
import java.util.Objects;

/**
 * Ready continuations share service, never pieces of the request allowance.
 * A ticket owns the accumulated (fractional) cost, a turn owns the clock
 * reading on one worker. Parking retains both the cursor and any overshoot.
 * A new arrival or a dependency wake-up cannot collect idle-time credit.
 *
 * Selection leases the cursor to exactly one worker. The owner may select
 * several tickets before dispatching them, or execute one inline. Returning
 * a turn has no implication about feasibility, proof or completeness.
 *
 * A queue of independent cursors is a tournament tree. The next leaf
 * competes at its own service, not the total cost of all its siblings.
 * Each level forwards just the advance of the minimum. Alternative
 * encodings are the exception: they represent one cursor to the caller.
 */
final class AnytimeQueue {
    private final PlanningBudget budget;
    private final ArrayList<Ticket> tasks = new ArrayList<>();
    private final boolean variants;
    private long floor, sequence;

    AnytimeQueue(PlanningBudget budget) {
        this(budget, false);
    }

    /** Alternative encodings spend their owner's share, regardless of their multiplicity. */
    static AnytimeQueue variants(PlanningBudget budget) {
        return new AnytimeQueue(budget, true);
    }

    private AnytimeQueue(PlanningBudget budget, boolean variants) {
        this.budget = Objects.requireNonNull(budget);
        this.variants = variants;
    }

    Ticket add(Object key) {
        return add(key, 1, 0);
    }

    // An existing cursor may have paid for some of its setup before it
    // joins a portfolio. Estimates set the first visit only, never eligibility.
    synchronized Ticket add(Object key, long estimatedVisitTicks, long paidTicks) {
        if (paidTicks < 0 || estimatedVisitTicks < 0) throw new IllegalArgumentException("Negative service");
        Ticket ticket = new Ticket(Objects.requireNonNull(key));
        ticket.cost = Math.max(1, estimatedVisitTicks);
        ticket.service += Math.min(paidTicks, Long.MAX_VALUE - floor);
        tasks.add(ticket);
        return ticket;
    }

    synchronized int readyPeers() {
        int n = 0;
        for (Ticket t : tasks) if (t.ready) n++;
        return n;
    }

    synchronized Ticket select() {
        Ticket best = null;
        long other = Long.MAX_VALUE;
        int ready = 0;
        for (Ticket t : tasks) {
            if (!t.ready || t.leased) continue;
            ready++;
            if (best == null || t.precedes(best)) {
                if (best != null) other = best.service;
                best = t;
            } else other = Math.min(other, t.service);
        }
        if (best == null) return null;
        floor = Math.max(floor, best.service);
        best.leased = true;
        best.peers = ready - 1;
        // Catch up to the next live peer. At equality give one observed
        // unit of service, initially a single operation. Always yield at a
        // continuation boundary, never abort a cursor to enforce fairness.
        best.quantum = other == Long.MAX_VALUE ? best.cost : Math.max(best.cost, other - best.service);
        return best;
    }

    final class Ticket {
        private final Object key;
        private long service = floor, order = sequence++, cost = 1, quantum;
        private volatile boolean ready = true;
        private boolean leased, active, done, progress;
        private long weight, remainder;
        private int peers;

        private Ticket(Object key) { this.key = key; }

        private Turn receive(Route route, long ticks) {
            return new Turn(this, ticks, route);
        }

        Object key() { return key; }

        /** Attribute completed child work from another worker, exactly once.
         * The worker has already paid the request ledger. */
        void account(long paidTicks) {
            if (paidTicks < 0) throw new IllegalArgumentException("Negative service");
            synchronized (AnytimeQueue.this) {
                service += Math.min(paidTicks, Long.MAX_VALUE - service);
            }
        }

        // No parent lock is acquired here. In particular a delayed
        // donation may finish after its original dispatch turn.
        private long forward(long ticks) {
            synchronized (AnytimeQueue.this) {
                long previous = service;
                service += Math.min(ticks, Long.MAX_VALUE - service);
                long next = service;
                if (!variants) {
                    for (Ticket t : tasks) if (t.ready) next = Math.min(next, t.service);
                }
                return Math.max(0, next - previous);
            }
        }

        // The remainder belongs to this cursor. Rounding each short visit
        // up to a tick would penalize the same work split into more visits.
        // Service weights never change the global work or time counters.
        private long normalize(long paid, long divisor) {
            if (weight != divisor) {
                weight = divisor;
                remainder = 0;
            }
            long whole = paid / divisor;
            long part = paid % divisor;
            if (remainder >= divisor - part) {
                remainder -= divisor - part;
                return whole + 1;
            }
            remainder += part;
            return whole;
        }

        private boolean precedes(Ticket other) {
            if (service != other.service) return service < other.service;
            if (progress != other.progress) return progress;
            return order < other.order;
        }

        void ready(boolean value) {
            synchronized (AnytimeQueue.this) {
                if (value && !ready) service = Math.max(service, floor);
                ready = value && !done;
            }
        }

        void finish() {
            synchronized (AnytimeQueue.this) {
                if (done) return;
                done = true;
                ready = false;
                tasks.remove(this);
            }
        }

        void release() {
            synchronized (AnytimeQueue.this) {
                if (active) throw new IllegalStateException("Running continuation");
                leased = false;
            }
        }

        Turn begin() {
            synchronized (AnytimeQueue.this) {
                if (active || !leased || done) throw new IllegalStateException("No continuation lease");
                active = true;
            }
            return new Turn(this, quantum, null);
        }
    }

    /**
     * A donation is a receipt address, never a thread clock or an
     * invitation to lease another cursor. All workers of a fork reuse
     * the same immutable route, even after the dispatch turn returns.
     */
    record Route(Ticket ticket, Route parent) {
        Turn enter(long ticks) {
            if (ticks <= 0) throw new IllegalArgumentException("Empty worker slice");
            return ticket.receive(this, ticks);
        }
    }

    final class Turn implements AutoCloseable {
        private final Ticket ticket;
        private final long quantum;
        private final Route remote;
        private final long start = budget.serviceTicks();
        private final Turn outer;
        private boolean progress, closed;
        private boolean relay;
        private long children, forwarded, focus;

        private Turn(Ticket ticket, long quantum, Route remote) {
            this.ticket = ticket;
            this.remote = remote;
            outer = budget.enterTurn(this);
            if (outer == null) {
                this.quantum = quantum;
            } else {
                long elapsed = start - outer.start;
                long left = Long.compareUnsigned(elapsed, outer.quantum) >= 0 ? 0 : outer.quantum - elapsed;
                // A sole child has no peer to yield to. Inherit the
                // existing owner's remaining visit without restarting it.
                this.quantum = remote == null && ticket.peers == 0 ? left : Math.min(quantum, left);
            }
        }

        Route route() {
            if (remote != null) return remote;
            // Even an empty dispatch will be paid by the worker receipt.
            // Do not charge a synthetic transition on each ancestor too.
            relay = true;
            return new Route(ticket, outer == null ? null : outer.route());
        }

        boolean yielded() { return budget.yieldRequested(this); }

        boolean spent(long now) {
            return (remote == null && !ticket.ready) || Long.compareUnsigned(now - start, quantum) >= 0;
        }

        void progress() { progress = true; }

        // One service preference per path. A batch may cover many
        // decisions. Count the alternatives and the batch width once,
        // never multiply votes from nested wrappers. No work is free on
        // the request ledger and the visit deadline is unchanged.
        void focus() { focus(1); }

        void focus(long decisions) {
            focus = Math.max(focus, decisions);
        }

        private void receive(long work, long advance) {
            relay = true;
            children += Math.min(Long.MAX_VALUE - children, Math.max(0, work));
            forwarded += Math.min(Long.MAX_VALUE - forwarded, advance);
        }

        private long advance(long used, long paid) {
            if (!relay) return paid;
            long direct = used < 0 ? Long.MAX_VALUE : Math.max(0, used - children);
            return direct + Math.min(Long.MAX_VALUE - direct, forwarded);
        }

        @Override
        public void close() {
            if (closed) return;
            budget.leaveTurn(this, outer);
            closed = true;
            long used = budget.serviceTicks() - start;
            if (remote != null) {
                // Local ancestors observe this interval on the same
                // clock. A remote owner receives exactly one debit per
                // participating worker before the barrier is released.
                long advance = advance(used, used < 0 ? Long.MAX_VALUE : used);
                for (var r = remote; r != null; r = r.parent()) {
                    for (Turn t = outer; t != null; t = t.outer) {
                        if (t.ticket == r.ticket()) {
                            t.receive(used, advance);
                            return;
                        }
                    }
                    advance = r.ticket().forward(advance);
                }
                return;
            }
            synchronized (AnytimeQueue.this) {
                // A zero-work dependency transition yields its place, but
                // never debits the search account. Estimate the next atomic
                // visit only from overshoots, not from a whole catch-up run.
                long paid = used < 0 ? Long.MAX_VALUE : Math.max(1, used);
                if (quantum == ticket.cost) ticket.cost += (paid - ticket.cost) / 2;
                else if (paid > quantum) ticket.cost += (paid - quantum) / 2;
                // Only local work adds a new charge. A relay can advance
                // by zero when a sibling is still on the same service.
                long service = advance(used, paid);
                // Cap against the original interval, never divide a child's
                // forwarded service. Carry the fractional clock even when
                // a sibling leaves the current minimum unchanged.
                if (focus > 0) {
                    long competitors = 1;
                    for (var t = this; t != null && t.remote == null; t = t.outer)
                        competitors += t.ticket.peers;
                    service = Math.min(service, ticket.normalize(paid, Math.max(competitors, focus)));
                }
                if (outer == null) {
                    ticket.service += Math.min(service, Long.MAX_VALUE - ticket.service);
                } else {
                    outer.receive(used, ticket.forward(service));
                }
                ticket.order = sequence++;
                ticket.progress = progress && used > 0;
                ticket.active = ticket.leased = false;
            }
        }
    }
}
