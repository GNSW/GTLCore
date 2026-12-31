// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0
package org.cgse.core;

import java.math.BigInteger;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Predicate;

/** Compares completed bills within one request; no search state or inventory is cached. */
final class RefillPreviewSelection<K> extends RefillComparison<K> {
    private final GraphPlan<K> retained, proposed;
    private boolean less, more, retainedTerminal = true, proposedTerminal = true;
    private GraphPlan<K> result;
    private final Reference<K> reference;
    private final Profile old = new Profile(), next = new Profile();
    private boolean growing, largerOpening, smallerOpening, higherDraw, lowerDraw;

    /** One index per request, built lazily only for incomparable payments.
     * A finished source ordering may replace the provisional catalog view. */
    static final class Reference<K> {
        private final GraphCompiler<K> catalog;
        private final Predicate<K> producer;
        private final Map<K, Long> stock, mandatory;
        private final Map<K, BigInteger> invoice;
        private final PlanningBudget budget;
        private RefillProducerOrder<K> order;
        private Iterator<K> pending;
        private int manufactured;

        Reference(GraphCompiler<K> catalog, Predicate<K> producer, Map<K, Long> stock,
                  Map<K, Long> mandatory, Map<K, BigInteger> invoice, PlanningBudget budget) {
            this.catalog = catalog;
            this.producer = producer;
            this.stock = stock;
            this.mandatory = mandatory;
            this.invoice = invoice;
            this.budget = budget;
            pending = invoice.keySet().iterator();
        }

        void ranked(RefillProducerOrder<K> order) {
            if (this.order == order) return;
            this.order = order;
            pending = invoice.keySet().iterator();
            manufactured = 0;
        }

        boolean step() {
            while (pending.hasNext()) {
                budget.check();
                if (producer.test(pending.next())) manufactured++;
                if (!budget.continueTurn()) return false;
            }
            return true;
        }
    }

    private static final class Profile {
        final Share share = new Share();
        int produced, absent, reserved, carry, unchanged, depth;
        boolean increased;

        // A substitution discharges a manufactured debt if it lowers
        // at least one such coordinate, raises none, and adds no types
        // to the shopping list. The reference is the original invoice,
        // never the last winner of a comparison. This is a preference,
        // not dominance in the full payment space.
        boolean relieved(Reference<?> ref, int types) {
            return !increased && unchanged < ref.manufactured && types <= ref.invoice.size();
        }
    }

    /** A dimensionless tie break between stocked cycle forms. A change of
     * unit (for example, buckets to millibuckets) cannot change this order. */
    private static final class Share {
        private BigInteger need = BigInteger.ZERO, opening = BigInteger.ONE;

        void observe(BigInteger gap, BigInteger stock) {
            if (gap.multiply(opening).compareTo(need.multiply(stock)) > 0) {
                need = gap;
                opening = stock;
            }
        }

        int compare(Share other) {
            return need.multiply(other.opening).compareTo(other.need.multiply(opening));
        }
    }

    // A settled archive can change the displayed terminal bill without
    // steering a subsequent search. Incomparable currencies have no
    // exchange rate. Prefer fewer restocks, fewer absent materials and
    // then the smallest worst fractional top-up. Equal scores keep the
    // incumbent. No scores, proofs or states are shared across orders.
    static final class Display<K> {
        private final GraphPlan<K> original;
        private final Predicate<K> producer;
        private final CapturedBounds.Floor<K> floor;
        private BigInteger due;
        private final Map<K, Long> stock;
        private final PlanningBudget budget;
        private GraphPlan<K> member, selected;
        private int index = -1, best = -1, absent, bestAbsent;
        private Share fraction, bestFraction;
        private java.util.Iterator<Map.Entry<K, BigInteger>> remaining;

        Display(GraphPlan<K> plan, GraphCompiler<K> compiler, Map<K, Long> stock, PlanningBudget budget) {
            this(plan, compiler::hasRegisteredProducer, stock, budget, null);
        }

        Display(GraphPlan<K> plan, Predicate<K> producer, Map<K, Long> stock, PlanningBudget budget,
                CapturedBounds.Floor<K> floor) {
            this.floor = floor;
            original = selected = plan;
            this.producer = producer;
            this.stock = stock;
            this.budget = budget;
        }

        boolean step() {
            do {
                if (index == original.alternatives().size()) return true;
                budget.dispatch();
                if (remaining == null) {
                    member = index < 0 ? original : original.alternatives().get(index);
                    if (index >= 0 && !comparable(member)) {
                        index++;
                        continue;
                    }
                    remaining = member.missingExact().entrySet().iterator();
                    if (floor != null) due = floor.lower();
                    fraction = new Share();
                    absent = 0;
                }
                var value = remaining.next();
                if (producer.test(value.getKey())) {
                    if (index < 0) return true;
                } else {
                    if (floor != null) {
                        budget.check();
                        var cost = floor.debit(value.getKey(), value.getValue());
                        if (cost == null || cost.compareTo(due) > 0) {
                            if (index < 0) return true;
                            remaining = null;
                            index++;
                            continue;
                        }
                        due = due.subtract(cost);
                    }
                    var have = PlanningInventory.exactAmount(stock, value.getKey());
                    if (have.signum() == 0) absent++;
                    else fraction.observe(value.getValue(), have);
                    if (remaining.hasNext()) continue;
                    if (floor != null && due.signum() != 0) throw new PlanChannel.Conflict();
                    if (index < 0 || member.missingExact().size() < selected.missingExact().size() ||
                            absent < bestAbsent || absent == bestAbsent && absent == 0 &&
                                    fraction.compare(bestFraction) < 0) {
                        best = index;
                        bestAbsent = absent;
                        bestFraction = fraction;
                        selected = member;
                    }
                }
                remaining = null;
                index++;
            } while (budget.continueTurn());
            return false;
        }

        private boolean comparable(GraphPlan<K> option) {
            if (!PlanRetention.preview(option)) return false;
            int types = Integer.compare(option.missingExact().size(), selected.missingExact().size());
            if (types > 0) return false;
            // Only a checked, transferable stock inequality allows us
            // to re-prove a smaller support across conditional receipts.
            if (floor == null && option.conditionalPreview() != original.conditionalPreview()) return false;
            return floor != null && types < 0 || !RefillFrontier.provesMore(selected, option);
        }

        GraphPlan<K> result() {
            return promote(original, best);
        }
    }

    static <K> GraphPlan<K> promote(GraphPlan<K> original, int best) {
        if (best < 0) return original;
        var others = ReceiptOptions.copy(original.alternatives());
        var selected = others.get(best);
        var rotated = others.range(0, best).append(RefillFrontier.flat(original))
                .concat(others.range(best + 1, others.size()));
        var display = original.alternativesCompared() ? selected.comparedAlternatives(rotated)
                : selected.withAlternatives(rotated);
        return original.alternativesLimited() ? display.withLimitedAlternatives() : display;
    }

    RefillPreviewSelection(GraphPlan<K> retained, GraphPlan<K> proposed, PlanningBudget budget) {
        this(retained, proposed, budget, null);
    }

    RefillPreviewSelection(GraphPlan<K> retained, GraphPlan<K> proposed, PlanningBudget budget,
                           Reference<K> reference) {
        super(proposed, retained, budget);
        this.reference = reference;
        this.retained = retained; this.proposed = proposed;
    }

    @Override void observe(K key, BigInteger value, boolean reverse, int comparison) {
        var plan = reverse ? retained : proposed;
        boolean terminal = plan.missingBoundary(key).source() ==
                GraphPlan.MissingSource.TERMINAL_UNDER_CURRENT_COVERAGE;
        if (reference != null && reference.producer.test(key)) {
            Profile profile = reverse ? old : next;
            profile.produced++;
            int change = value.compareTo(reference.invoice.getOrDefault(key, BigInteger.ZERO));
            profile.increased |= change > 0;
            if (change == 0) profile.unchanged++;
            if (reference.order != null) profile.depth = Math.max(profile.depth, reference.order.rank(key));
            largerOpening |= comparison > 0;
            smallerOpening |= comparison < 0;
            var producers = reference.catalog.producers(key);
            if (producers.size() == 1) {
                var r = producers.get(0);
                growing |= r.inputs().containsKey(key);
                if (r.outputs().size() > 1) profile.carry++;
            }
            // Use only quantities fixed for this payment book. Seeds inferred
            // by an individual candidate cannot raise its own denominator.
            var opening = PlanningInventory.exactAmount(reference.stock, key);
            if (opening.signum() == 0) profile.absent++;
            long minimum = reference.mandatory.getOrDefault(key, 0L);
            if (minimum > 0) {
                profile.reserved++;
                opening = opening.max(BigInteger.valueOf(minimum));
            }
            if (opening.signum() > 0) profile.share.observe(value, opening);
        } else if (reference != null && comparison != 0) {
            var available = PlanningInventory.exactAmount(reference.stock, key);
            if (available.signum() > 0) {
                // Giving up a feed entirely can make a bill shorter
                // merely by buying the product of that feed instead.
                var smaller = comparison > 0 ? retained : proposed;
                if (smaller.initialExact().getOrDefault(key, BigInteger.ZERO).signum() > 0) {
                    higherDraw |= comparison > 0;
                    lowerDraw |= comparison < 0;
                }
            }
        }
        if (reverse) retainedTerminal &= terminal;
        else proposedTerminal &= terminal;
        less |= comparison < 0;
        more |= comparison > 0;
    }

    boolean step() {
        if (result != null) return true;
        if (!advance()) return false;
        if (less != more) result = less ? proposed : retained;
        else if (reference == null) result = retainedTerminal && !proposedTerminal ? retained : proposed;
        else {
            // A request requiring all these reserves gives each debt a scale.
            // Compare the largest top-up first. Consolidating a lossy cycle
            // onto fewer keys can multiply the loan on every conversion.
            int relative = old.reserved == retained.missingExact().size()
                    && next.reserved == proposed.missingExact().size() ? next.share.compare(old.share) : 0;
            if (relative != 0) result = relative < 0 ? proposed : retained;
            else if (old.produced != next.produced) result = old.produced < next.produced ? retained : proposed;
            else if (old.produced > 0 && !reference.step()) return false;
            else result = preferNext() ? proposed : retained;
        }
        return true;
    }

    private boolean preferNext() {
        if (old.produced > 0) {
            boolean a = old.relieved(reference, retained.missingExact().size());
            boolean b = next.relieved(reference, proposed.missingExact().size());
            if ((old.absent == 0) != (next.absent == 0)) return next.absent == 0;
            if (old.carry != next.carry) return old.carry < next.carry;
            if (a != b) return b;
            if (old.absent != next.absent) return old.absent > next.absent;
            if (!growing && retained.missingExact().size() != proposed.missingExact().size())
                return retained.missingExact().size() > proposed.missingExact().size();
            if (higherDraw != lowerDraw) return lowerDraw;
            if (smallerOpening != largerOpening) return smallerOpening;
            if (old.absent == 0) {
                int relative = next.share.compare(old.share);
                if (relative != 0) return relative < 0;
            }
            // Prefer an upstream source over buying its downstream
            // conversion. Equal-rank carriers have no exchange rate.
            if (old.depth > 0 && next.depth > 0 && old.depth != next.depth) return old.depth > next.depth;
        }
        return !less && !more && proposed.recipes().size() < retained.recipes().size();
    }

    GraphPlan<K> result() { return result; }
}
