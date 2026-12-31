// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Consumer;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/**
 * Proof kernel over the original slot domains. No column numbers, bindings,
 * search limits or branch choices are inputs. It can also run on a detached
 * integer-key archive. Only the producer of a price vector needs an LP.
 */
final class CapturedBounds<K> {
    record Rule<K>(List<CapturedRecipe.Input<K>> inputs, List<CapturedRecipe.Amount<K>> outputs,
                   boolean external) {
        Rule(CapturedRecipe<K> recipe) { this(recipe.inputs(), recipe.outputs(), recipe.external()); }

        boolean mixed(CapturedRecipe.Input<K> input) {
            return switch (input.mode()) {
                case LEGACY -> !external && input.multiplier() <= 9;
                case MIXED -> true;
                case INDIVISIBLE -> false;
            };
        }
    }

    record Order<K>(K target, long amount, Map<K, Long> stock, Set<K> external, Map<K, Long> required,
                    boolean force) {
        // Emission relaxes input balances only. It cannot satisfy a request
        // for physical output. No net valuation may charge an emitted key.

        BigInteger demand(K key) {
            BigInteger deficit = BigInteger.valueOf(required.getOrDefault(key, 0L))
                    .subtract(PlanningInventory.exactAmount(stock, key));
            if (!key.equals(target)) return deficit;
            deficit = deficit.add(BigInteger.valueOf(amount));
            return force ? ONE.max(deficit) : deficit;
        }
    }

    /** Non-negative integer units. A common denominator cancels out. */
    record Price<K>(Map<K, BigInteger> keys, BigInteger gross, Map<K, BigInteger> activation) {
        Price { keys = Map.copyOf(keys); activation = Map.copyOf(activation); }
        Price(Map<K, BigInteger> keys, BigInteger gross) { this(keys, gross, Map.of()); }
        BigInteger of(K key) { return keys.getOrDefault(key, ZERO); }
        BigInteger supplied(K key) { return of(key).add(activation.getOrDefault(key, ZERO)); }
        static <K> Price<K> empty() { return new Price<>(Map.of(), ZERO); }
        boolean present() { return !keys.isEmpty() || gross.signum() != 0 || !activation.isEmpty(); }
    }

    record LotCut<K>(Price<K> price, BigInteger gap, Map<K, BigInteger> loss) {}

    /** A verified linear obligation on all purchases in the order, before
     * lot rounding. Reusable on another physical word without retaining
     * the mutable proof model. Only positive weights imply necessity. */
    record Floor<K>(Price<K> price, BigInteger lower) {
        BigInteger debit(K key, BigInteger amount) {
            return price.of(key).signum() <= 0 ? null : price.supplied(key).multiply(amount);
        }
    }

    /** The immutable, order-scoped part of a live publication. */
    record Facts<K>(Set<CapturedProof.Claim> claims, List<Price<K>> prices,
                    List<CapturedProof.Projection<K>> projections, Floor<K> floor) {
        Facts(Set<CapturedProof.Claim> claims, List<Price<K>> prices) { this(claims, prices, List.of(), null); }
        Facts {
            claims = Set.copyOf(claims);
            prices = List.copyOf(prices);
            projections = List.copyOf(projections);
        }

        Facts<K> inventory() {
            var original = CapturedProof.Claim.ORIGINAL_INFEASIBLE;
            if (!has(original)) return empty();
            // At most one stock discharge, always before any bill obligations.
            return new Facts<>(Set.of(original), prices.isEmpty() ? List.of() : List.of(prices.get(0)),
                    prices.isEmpty() && !projections.isEmpty() && projections.get(0).claim() == original
                            ? List.of(projections.get(0)) : List.of(), floor);
        }
        // The immutable empty snapshot contains no K and is also the
        // initial publication token. A step that earned nothing must not
        // look like a new revision, even if interrupted on entry.
        private static final Facts<?> EMPTY = new Facts<>(Set.of(), List.of());

        @SuppressWarnings("unchecked")
        static <K> Facts<K> empty() { return (Facts<K>) EMPTY; }
        boolean has(CapturedProof.Claim claim) { return claims.contains(claim); }

        // No search can improve on one key when zero keys have been
        // independently excluded. This join must survive a cut on this step.
        Facts<K> funded(Map<K, BigInteger> bill) {
            if (bill.size() != 1 || !has(CapturedProof.Claim.ORIGINAL_INFEASIBLE) ||
                    has(CapturedProof.Claim.REFILL_TYPES)) return this;
            var joined = EnumSet.copyOf(claims);
            joined.add(CapturedProof.Claim.REFILL_TYPES);
            return new Facts<>(joined, prices, projections, floor);
        }

        Facts<K> tight(Floor<K> checked) {
            if (floor == null || floor != checked) throw new PlanChannel.Conflict();
            var joined = EnumSet.copyOf(claims);
            joined.add(CapturedProof.Claim.REFILL_PARETO);
            return new Facts<>(joined, prices, projections, floor);
        }
    }

    private final List<Rule<K>> rules;
    private final Order<K> order;
    private final Runnable tick;
    private final Consumer<BigInteger> integer;
    private final Runnable compare;

    CapturedBounds(List<Rule<K>> rules, Order<K> order, Runnable tick, Consumer<BigInteger> integer) {
        this(rules, order, tick, integer, tick);
    }

    CapturedBounds(List<Rule<K>> rules, Order<K> order, Runnable tick, Consumer<BigInteger> integer, Runnable compare) {
        this.compare = compare;
        this.rules = rules;
        this.order = order;
        this.tick = tick;
        this.integer = integer;
    }

    // Match normalized domains by value, never by how the caller allocated
    // the candidates. A comparison is a scan, not another arithmetic result.
    private boolean sameDomain(List<CapturedRecipe.Candidate<K>> a, List<CapturedRecipe.Candidate<K>> b) {
        if (a == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).equals(b.get(i))) return false;
            compare.run();
        }
        return true;
    }

    private CapturedActivation<K> activation;

    CapturedActivation<K> activation() {
        if (activation == null) {
            var next = new CapturedActivation<>(order, tick, integer);
            if (links().settled < rules.size()) for (var rule : rules) next.add(rule);
            next.finish();
            activation = next;
        }
        return activation;
    }
    /**
     * Each firing pays for its outputs, including every return. Minimising a
     * linear price over one slot means taking the minimum per copy, even
     * for mixed stacks. A sum of these minima covers every joint binding.
     * Omit consumption of configuration inputs (a push may group runs).
     */
    boolean admits(Price<K> price, Rule<K> rule) {
        return admits(price, rule, null);
    }

    boolean admits(Price<K> price, Rule<K> rule, Units.Lots lots) {
        tick.run();
        BigInteger balance = ZERO;
        List<CapturedRecipe.Candidate<K>> priced = null;
        BigInteger minimum = null;
        for (var input : rule.inputs()) {
            if (!sameDomain(priced, input.candidates())) {
                priced = input.candidates();
                minimum = null;
                for (var item : priced) {
                    tick.run();
                    var cost = payment(price, rule, item);
                    minimum = minimum == null ? cost : minimum.min(cost);
                }
            }
            if (minimum == null) return true; // no binding
            if (lots != null) lots.add(price, rule, input, minimum);
            balance = balance.add(minimum.multiply(BigInteger.valueOf(input.multiplier())));
            integer.accept(balance);
        }
        for (var yield : rule.outputs()) {
            tick.run();
            balance = balance.subtract(output(price, rule, yield.what()).multiply(BigInteger.valueOf(yield.amount())));
            integer.accept(balance);
        }
        return balance.signum() >= 0;
    }

    private BigInteger payment(Price<K> price, Rule<K> rule, CapturedRecipe.Candidate<K> c) {
        BigInteger debit = c.configuration() ? ZERO :
                price.of(c.stack().what()).multiply(BigInteger.valueOf(c.stack().amount()));
        if (c.remaining() != null) debit = debit.subtract(output(price, rule, c.remaining()));
        // Include even a logical self return in the gross upper bound.
        if (c.reusable() && c.stack().what().equals(order.target))
            debit = debit.subtract(price.gross.multiply(BigInteger.valueOf(c.stack().amount())));
        return debit;
    }

    private BigInteger output(Price<K> price, Rule<K> rule, K key) {
        BigInteger cost = price.of(key);
        if (!price.activation.isEmpty() && activation().credits(rule, key)) cost = price.supplied(key);
        return key.equals(order.target) ? cost.add(price.gross) : cost;
    }

    BigInteger deficit(Price<K> price) {
        if (price.gross.signum() < 0 || price.gross.signum() > 0 && !order.force())
            throw new IllegalArgumentException("Invalid production weight");
        BigInteger gap = price.gross.multiply(BigInteger.valueOf(order.amount));
        for (var e : price.keys.entrySet()) {
            tick.run();
            if (order.external.contains(e.getKey()) || e.getValue().signum() <= 0)
                throw new IllegalArgumentException("Invalid stock weight");
            gap = gap.add(order.demand(e.getKey()).multiply(e.getValue()));
            integer.accept(gap);
        }
        for (var e : price.activation.entrySet()) {
            tick.run();
            var need = activation().deficits().get(e.getKey());
            if (need == null || e.getValue().signum() <= 0)
                throw new IllegalArgumentException("Invalid startup price");
            gap = gap.add(need.multiply(e.getValue()));
            integer.accept(gap);
        }
        return gap;
    }

    BigInteger slack(Price<K> price, BigInteger gap, Map<K, BigInteger> bill) {
        BigInteger excess = gap.negate();
        for (var e : bill.entrySet()) {
            tick.run();
            excess = excess.add(price.supplied(e.getKey()).multiply(e.getValue()));
            integer.accept(excess);
        }
        return excess;
    }

    /**
     * For a raw key every legal debit is an integer multiple of its unit.
     * With R mandatory and S in inventory, at most floor((S-R)/unit)
     * whole units can be spent. A returned, configured or manufactured key
     * falls back to unit one. This rounding is independent of the price
     * proposal, and is also applied to each smaller funded inventory.
     */
    final class Units {
        private final Map<K, BigInteger> raw = new LinkedHashMap<>();
        private boolean alternatives;

        boolean alternatives() { return alternatives; }

        Units() {
            Set<K> produced = new HashSet<>(order.external);
            produced.add(order.target);
            for (var rule : rules) {
                tick.run();
                for (var out : rule.outputs()) {
                    tick.run();
                    if (out.amount() > 0) produced.add(out.what());
                }
                List<CapturedRecipe.Candidate<K>> prior = null;
                long scale = 0;
                for (var slot : rule.inputs()) {
                    tick.run();
                    alternatives |= slot.candidates().size() > 1;
                    long factor = rule.mixed(slot) ? 1 : slot.multiplier();
                    // Repeating a debit does not change its gcd. An indivisible
                    // slot with a different lot size still contributes its own unit.
                    if (scale == factor && sameDomain(prior, slot.candidates())) continue;
                    prior = slot.candidates();
                    scale = factor;
                    var copies = BigInteger.valueOf(factor);
                    for (var c : prior) {
                        tick.run();
                        K key = c.stack().what();
                        if (c.configuration()) produced.add(key);
                        if (c.remaining() != null) produced.add(c.remaining());
                        if (!produced.contains(key) && !ONE.equals(raw.get(key)))
                            raw.merge(key, BigInteger.valueOf(c.stack().amount()).multiply(copies), BigInteger::gcd);
                    }
                }
            }
            produced.forEach(raw::remove);
        }

        // No recipe or return can contribute a positive balance.
        boolean rawBalanced(K key) {
            return raw.containsKey(key) && order.demand(key).signum() == 0;
        }

        BigInteger unusable(K key, BigInteger extra) {
            var unit = raw.get(key);
            return unit == null || unit.equals(ONE) ? ZERO : extra.subtract(order.demand(key)).mod(unit);
        }

        // A raw supplier either pays only minimum-cost alternatives,
        // hence a multiple of their gcd, or pays at least one strict
        // reduced cost. Each slot contributes at most one such debit per
        // independent choice. Charge that waste once per disjoint raw key.
        private final class Lot {
            BigInteger unit = ZERO, penalty;
        }

        final class Lots {
            private final Map<K, Lot> lots = new LinkedHashMap<>();

            private void add(Price<K> price, Rule<K> rule, CapturedRecipe.Input<K> slot, BigInteger minimum) {
                var copies = rule.mixed(slot) ? ONE : BigInteger.valueOf(slot.multiplier());
                for (var c : slot.candidates()) {
                    tick.run();
                    var key = c.stack().what();
                    if (!raw.containsKey(key) || price.of(key).signum() == 0) continue;
                    var lot = lots.computeIfAbsent(key, ignored -> new Lot());
                    var loss = payment(price, rule, c).subtract(minimum).multiply(copies);
                    integer.accept(loss);
                    if (loss.signum() > 0) lot.penalty = lot.penalty == null ? loss : lot.penalty.min(loss);
                    else lot.unit = lot.unit.gcd(BigInteger.valueOf(c.stack().amount()).multiply(copies));
                }
            }

            LotCut<K> finish(Price<K> price, BigInteger base) {
                var adjustment = new HashMap<K, BigInteger>();
                var deficit = base;
                for (var e : lots.entrySet()) {
                    tick.run();
                    var lot = e.getValue();
                    var k = e.getKey();
                    if (lot.penalty == null || lot.unit.equals(raw.get(k))) continue;
                    var net = order.demand(k).negate();
                    if (net.signum() <= 0) continue;
                    var residue = lot.unit.signum() == 0 ? net : net.mod(lot.unit);
                    var bonus = residue.subtract(net.mod(raw.get(k))).multiply(price.of(k)).min(lot.penalty);
                    if (bonus.signum() > 0) {
                        integer.accept(bonus);
                        deficit = deficit.add(bonus);
                        integer.accept(deficit);
                        adjustment.put(k, bonus);
                    }
                }
                return new LotCut<>(price, deficit, adjustment);
            }
        }

        // Let every top-up of a corrected supplier buy away its entire
        // extra waste allowance. Removing the last item restores it.
        BigInteger excess(LotCut<K> cut, Map<K, BigInteger> bill) {
            var total = excess(cut.price, cut.gap, bill);
            for (var e : cut.loss.entrySet()) {
                tick.run();
                if (bill.containsKey(e.getKey())) {
                    total = total.add(e.getValue());
                    integer.accept(total);
                }
            }
            return total;
        }

        BigInteger marginal(LotCut<K> cut, K k, Map<K, BigInteger> bill) {
            var v = marginal(cut.price, k, bill);
            if (!ONE.equals(bill.get(k)) || cut.loss.isEmpty()) return v;
            return v.add(cut.loss.getOrDefault(k, ZERO));
        }

        BigInteger gap(Price<K> price) {
            return gap(price, deficit(price));
        }

        BigInteger gap(Price<K> price, BigInteger value) {
            for (var e : price.keys.entrySet()) {
                tick.run();
                value = value.add(e.getValue().multiply(unusable(e.getKey(), ZERO)));
                integer.accept(value);
            }
            return value;
        }

        BigInteger excess(Price<K> price, BigInteger gap, Map<K, BigInteger> bill) {
            var value = slack(price, gap, bill);
            for (var e : bill.entrySet()) {
                tick.run();
                K k = e.getKey();
                value = value.add(price.of(k).multiply(unusable(k, ZERO).subtract(unusable(k, e.getValue()))));
                integer.accept(value);
            }
            return value;
        }

        BigInteger marginal(Price<K> price, K key, Map<K, BigInteger> bill) {
            return unusable(key, bill.get(key)).signum() == 0
                    ? price.supplied(key).multiply(raw.getOrDefault(key, ONE)) : ZERO;
        }

        /**
         * A forced single producer has to run at least ceil(need / out)
         * times. Count only pairwise disjoint raw slots which cannot cover
         * those runs with stock even in isolation. Other demands are free.
         */
        private final Set<K> compulsory = new HashSet<>();
        private int count = -1;

        int distinctRawDeficits() {
            if (count < 0) count = collectCompulsory();
            return count;
        }

        private int collectCompulsory() {
            if (order.external.contains(order.target)) return 0;
            Rule<K> source = null;
            BigInteger quantity = ZERO;
            for (var rule : rules) {
                tick.run();
                for (var slot : rule.inputs()) for (var c : slot.candidates()) {
                    tick.run();
                    if (order.target.equals(c.remaining()) ||
                            c.reusable() && order.target.equals(c.stack().what())) return 0;
                }
                for (var out : rule.outputs()) {
                    tick.run();
                    if (out.amount() == 0 || !order.target.equals(out.what())) continue;
                    if (source != null && source != rule) return 0;
                    source = rule;
                    quantity = quantity.add(BigInteger.valueOf(out.amount()));
                }
            }
            if (source == null) return 0;
            var need = order.demand(order.target);
            if (order.force()) need = need.max(BigInteger.valueOf(order.amount));
            if (need.signum() <= 0) return 0;
            var runs = need.subtract(ONE).divide(quantity).add(ONE);
            int required = 0;
            rows: for (var slot : source.inputs()) {
                tick.run();
                if (slot.candidates().isEmpty()) continue;
                var copies = BigInteger.valueOf(slot.multiplier());
                boolean mixed = source.mixed(slot);
                var demand = mixed ? runs.multiply(copies) : runs;
                for (var item : slot.candidates()) {
                    tick.run();
                    K key = item.stack().what();
                    if (!raw.containsKey(key) || compulsory.contains(key)) continue rows;
                    var unit = BigInteger.valueOf(item.stack().amount());
                    if (!mixed) unit = unit.multiply(copies);
                    demand = demand.subtract(PlanningInventory.exactAmount(order.stock, key).divide(unit));
                    if (demand.signum() <= 0) continue rows;
                }
                for (var item : slot.candidates()) {
                    tick.run();
                    compulsory.add(item.stack().what());
                }
                required++;
            }
            return required;
        }

        // Each disjoint understocked slot forces a purchase from its raw
        // set. If a checked separating price gives ALL those keys zero
        // value, buying any number of them cannot close the remaining
        // gap. Another type is necessary, whatever its identity.
        int supportFloor(Price<K> separating) {
            int minimum = distinctRawDeficits();
            for (K key : compulsory) {
                tick.run();
                if (separating.supplied(key).signum() != 0) return minimum;
            }
            return minimum + 1;
        }

        // Only a suggestion. Even discarded or already priced coproducts
        // enter the independent original-row checks before publication.
        private CapturedRecipe.Amount<K> pricedOutput(Rule<K> rule, Links index, Map<K, BigInteger> prices) {
            if (rule.outputs().size() == 1) return rule.outputs().get(0);
            CapturedRecipe.Amount<K> chosen = null;
            for (var out : rule.outputs()) {
                tick.run();
                K key = out.what();
                if (out.amount() <= 0 || order.external.contains(key)) continue;
                if (key.equals(order.target)) return out;
                if (!order.required.containsKey(key) && index.outputs.get(key).readers.isEmpty()) continue;
                // Competing producers should cap the same tentative price.
                if (chosen == null || prices.containsKey(key) && !prices.containsKey(chosen.what())) chosen = out;
            }
            return chosen;
        }

        // Propagate a raw price along one output per feeder. The cheapest
        // provider caps each intermediate value. Extra stock is paid for by
        // deficit(), and every rule (including omitted or cyclic providers)
        // must pass admits() before the proposal can justify a conclusion.
        Price<K> propagate() { return propagate(false); }

        Price<K> propagate(boolean residual) { return propagate(residual, false); }

        // Quote one unit of value per cheapest whole debit. Non-multiples
        // can cost more; the minimum is NOT a divisibility assumption. Keep
        // the original gcds for unusable inventory and marginal price tests.
        Price<K> cheapestStacks() { return propagate(false, true); }

        private boolean priceStacks(Map<K, BigInteger> prices) {
            for (var rule : rules) {
                tick.run();
                for (var row : rule.inputs()) {
                    tick.run();
                    var scale = rule.mixed(row) ? ONE : BigInteger.valueOf(row.multiplier());
                    for (var c : row.candidates()) {
                        tick.run();
                        var key = c.stack().what();
                        if (raw.containsKey(key)) prices.merge(key,
                                scale.multiply(BigInteger.valueOf(c.stack().amount())), BigInteger::min);
                    }
                }
            }
            BigInteger scale = ONE;
            for (var size : prices.values()) {
                tick.run();
                integer.accept(scale);
                scale = scale.divide(scale.gcd(size)).multiply(size);
                if (scale.bitLength() > ExactRational.MAX_BITS) return false;
            }
            boolean distinct = false;
            for (var e : prices.entrySet()) {
                tick.run();
                integer.accept(scale);
                var rate = scale.divide(e.getValue());
                distinct |= !rate.equals(ONE);
                e.setValue(rate);
            }
            return distinct;
        }

        Set<K> rawKeys() { return Collections.unmodifiableSet(raw.keySet()); }

        Price<K> fromRoots(Map<K, BigInteger> proposals) {
            return propagate(false, true, proposals);
        }

        private Price<K> propagate(boolean residual, boolean byStack) {
            return propagate(residual, byStack, new LinkedHashMap<>());
        }

        private Price<K> propagate(boolean residual, boolean byStack, Map<K, BigInteger> prices) {
            var index = links();
            if (order.external.contains(order.target)) return Price.empty();
            // A first-use cut can break an otherwise cyclic price chain.
            // Price only ungated sources of such a key, never its consumption.
            var starts = activation().deficits();
            int end = starts.isEmpty() ? index.settled : index.order.size();
            var startup = new LinkedHashMap<K, BigInteger>();
            // Price all roots of the relaxation together. A purchased raw
            // material can feed an intermediate, competing with a different
            // root that never occurs in the paid word or even the same slot.
            if (byStack) {
                if (prices.isEmpty() && !priceStacks(prices)) return Price.empty();
            } else for (K key : raw.keySet()) {
                tick.run();
                if (!residual || !compulsory.contains(key)) prices.put(key, ONE);
            }
            if (prices.isEmpty()) return Price.empty();
            for (int i = 0; i < end; i++) {
                tick.run();
                var rule = rules.get(index.order.get(i));
                var out = pricedOutput(rule, index, prices);
                if (out == null || out.amount() <= 0 || order.external.contains(out.what())) continue;
                var total = ZERO;
                for (var row : rule.inputs()) {
                    BigInteger minimum = null;
                    for (var c : row.candidates()) {
                        tick.run();
                        var cost = c.configuration() ? ZERO : prices.getOrDefault(c.stack().what(), ZERO)
                                .multiply(BigInteger.valueOf(c.stack().amount()));
                        if (byStack) integer.accept(cost);
                        minimum = minimum == null ? cost : minimum.min(cost);
                        if (minimum.signum() == 0) break;
                    }
                    if (minimum != null) total = total.add(minimum.multiply(BigInteger.valueOf(row.multiplier())));
                }
                if (total.bitLength() > ExactRational.MAX_BITS) return Price.empty();
                var value = total.divide(BigInteger.valueOf(out.amount()));
                if (starts.containsKey(out.what())) {
                    if (activation().credits(rule, out.what())) startup.merge(out.what(), value, BigInteger::min);
                } else prices.merge(out.what(), value, BigInteger::min);
            }
            prices.values().removeIf(BigInteger.ZERO::equals);
            if (!prices.containsKey(order.target)) return Price.empty();
            var gross = order.force() ? prices.remove(order.target) : ZERO;
            startup.values().removeIf(BigInteger.ZERO::equals);
            return new Price<>(prices, gross, startup);
        }

        // Price one whole raw unit at par. For each target producer take
        // the cheapest possible slot costs per output. Only hints: the
        // ordinary all-rule inequality is still checked before publication.
        Price<K> direct(Map<K, BigInteger> bill) {
            var used = new LinkedHashSet<K>();
            BigInteger numerator = null, denominator = ONE, scale = ONE, lift = ONE;
            for (var rule : rules) {
                tick.run();
                BigInteger output = ZERO;
                for (var item : rule.outputs()) {
                    tick.run();
                    if (item.what().equals(order.target)) output = output.add(BigInteger.valueOf(item.amount()));
                }
                if (output.signum() == 0) continue;
                var expense = ZERO;
                for (var row : rule.inputs()) {
                    tick.run();
                    BigInteger minimum = null, paying = null;
                    boolean involved = bill.isEmpty();
                    boolean mixed = rule.mixed(row);
                    BigInteger n = BigInteger.valueOf(row.multiplier());
                    for (var c : row.candidates()) {
                        tick.run();
                        K k = c.stack().what();
                        involved |= bill.containsKey(k);
                        var unit = raw.get(k);
                        if (unit == null) { minimum = ZERO; break; }
                        var amount = BigInteger.valueOf(c.stack().amount());
                        var cost = (mixed ? amount.divide(unit).multiply(n) : amount.multiply(n).divide(unit));
                        minimum = minimum == null ? cost : minimum.min(cost);
                        if (bill.containsKey(k) || !rawBalanced(k))
                            paying = paying == null ? cost : paying.min(cost);
                    }
                    if (!involved || minimum == null || minimum.signum() == 0) continue;
                    // A balanced raw key outside the bill can be priced higher
                    // without spending opening stock or changing invoice cost.
                    // Lift all these keys together until none is the cheap option.
                    if (paying != null && paying.compareTo(minimum) > 0) {
                        lift = lift.max(CheckedAmounts.ceilDiv(paying, minimum));
                        minimum = paying;
                    }
                    expense = expense.add(minimum);
                    for (var c : row.candidates()) {
                        tick.run();
                        used.add(c.stack().what());
                    }
                }
                if (expense.signum() == 0) return Price.empty();
                if (numerator == null || numerator.multiply(output).compareTo(expense.multiply(denominator)) > 0) {
                    numerator = expense;
                    denominator = output;
                }
            }
            if (numerator == null) return Price.empty();
            for (var k : used) {
                tick.run();
                var q = raw.get(k);
                scale = scale.divide(scale.gcd(q)).multiply(q);
                if (scale.bitLength() > ExactRational.MAX_BITS) return Price.empty();
            }
            var prices = new LinkedHashMap<K, BigInteger>();
            for (var k : used) {
                tick.run();
                BigInteger weight = scale.divide(raw.get(k)).multiply(denominator);
                if (!lift.equals(ONE) && !bill.containsKey(k) && rawBalanced(k)) weight = weight.multiply(lift);
                prices.put(k, weight);
            }
            var value = scale.multiply(numerator);
            if (order.force()) return new Price<>(prices, value);
            if (order.external.contains(order.target)) return Price.empty();
            prices.put(order.target, value);
            return new Price<>(prices, ZERO);
        }
    }

    /**
     * An edge per produced key and consumer, not per binding or Cartesian
     * pair of producers and consumers. Settle acyclic feeders first. A
     * residual cycle is still visited by the quantity worklist below.
     */
    private Links links;

    private Links links() {
        if (links == null) links = new Links();
        return links;
    }

    private final class Links {
        final class Supply {
            int sources;
            final List<Integer> readers = new ArrayList<>();
        }

        final Map<K, Supply> outputs = new HashMap<>();
        final List<Integer> order = new ArrayList<>();
        final int settled;

        Links() {
            var produced = new ArrayList<List<Supply>>();
            for (var rule : rules) {
                tick.run();
                var keys = new ArrayList<Supply>();
                for (var output : rule.outputs()) {
                    tick.run();
                    if (output.amount() > 0) keys.add(outputs.computeIfAbsent(output.what(), k -> new Supply()));
                }
                for (var slot : rule.inputs()) for (var c : slot.candidates()) {
                    tick.run();
                    if (c.remaining() != null) keys.add(outputs.computeIfAbsent(c.remaining(), k -> new Supply()));
                }
                for (var key : keys) key.sources++;
                produced.add(keys);
            }
            int[] pending = new int[rules.size()];
            for (int i = 0; i < rules.size(); i++) {
                tick.run();
                for (var slot : rules.get(i).inputs()) for (var c : slot.candidates()) {
                    tick.run();
                    var key = outputs.get(c.stack().what());
                    if (key == null) continue;
                    var readers = key.readers;
                    if (readers.isEmpty() || readers.get(readers.size() - 1) != i) {
                        readers.add(i);
                        pending[i]++;
                    }
                }
                if (pending[i] == 0) order.add(i);
            }
            for (int at = 0; at < order.size(); at++) {
                for (var key : produced.get(order.get(at))) {
                    tick.run();
                    if (--key.sources == 0) for (int reader : key.readers) {
                        tick.run();
                        if (--pending[reader] == 0) order.add(reader);
                    }
                }
            }
            settled = order.size();
            for (int i = 0; i < pending.length; i++) if (pending[i] != 0) order.add(i);
        }
    }

    /** An arbitrary payment on any other purchasable key cannot help. */
    boolean forces(Price<K> price, K key) {
        if (order.target.equals(key) || price.supplied(key).signum() <= 0) return false;
        int support = price.keys.size() - (price.keys.containsKey(order.target) ? 1 : 0);
        return support == (price.keys.containsKey(key) ? 1 : 0) &&
                price.activation.size() == (price.activation.containsKey(key) ? 1 : 0);
    }

    /**
     * Upper bounds on cumulative supply, including stock and ALL possible
     * returns. Count each slot in isolation and give each rule the entire
     * supply. A prefix exceeding a firing bound for the first time would
     * require more than that supply in some slot, even after relaxing all
     * competition. A closed vector is therefore a necessary condition,
     * including in cycles. No count here authorizes a physical firing.
     *
     * null means infinity. Process acyclic feeders once. Inside feedback,
     * every reader in a wave observes the same supply. Widen only after a
     * repeated gain in a rule's firing cap (or an over-wide sum). This
     * adds supply. A final sweep checks closure before any refutation.
     */
    private final class Closure {
        final Map<K, BigInteger> produced = new HashMap<>();
        Links index;
        K incremented;
        BigInteger allowance;
        final List<Gate> gates = new ArrayList<>();
        final Deque<Gate> queue = new ArrayDeque<>();
        // Each changed key fans out once per round even with many producers.
        final Set<Links.Supply> changed = new LinkedHashSet<>();
        final java.util.function.Function<K, BigInteger> supply;

        Closure(java.util.function.Function<K, BigInteger> supply) {
            this.supply = supply;
        }

        BigInteger available(K key) {
            var initial = supply.apply(key);
            var added = produced.getOrDefault(key, ZERO);
            return initial == null || added == null ? null : initial.add(added);
        }

        final class Gate {
            final Rule<K> rule;
            BigInteger bound = ZERO;
            boolean queued;
            BigInteger next;
            boolean increased;

            Gate(Rule<K> rule) { this.rule = rule; }

            void wake() {
                if (!queued && bound != null) {
                    queued = true;
                    queue.addLast(this);
                }
            }

            // Each entry can be credited in every firing. Duplicate
            // candidates and container alternatives overestimate supply.
            void credit(K key, long perRun, BigInteger priorBound) {
                tick.run();
                var prior = produced.getOrDefault(key, ZERO);
                if (prior == null || perRun == 0) return;
                // Terminal products cannot feed a growing recurrence. Keep
                // their exact sum, even when a supplier was processed first.
                var entry = index.outputs.get(key);
                var increment = bound == null || increased && !entry.readers.isEmpty() ? null :
                        bound.subtract(priorBound).multiply(BigInteger.valueOf(perRun));
                var total = increment == null ? null : prior.add(increment);
                if (total != null && total.bitLength() > 2 * Long.SIZE) total = null;
                produced.put(key, total);
                if (entry.sources != 0 && !entry.readers.isEmpty()) changed.add(entry);
            }

            BigInteger limit() {
                BigInteger limit = null;
                for (var row : rule.inputs()) {
                    tick.run();
                    var capacity = copies(rule, row);
                    if (capacity == null) continue;
                    if (capacity.signum() == 0) return ZERO;
                    limit = limit == null ? capacity : limit.min(capacity);
                }
                return limit;
            }

            boolean covers(BigInteger runs) {
                return bound == null || runs != null && bound.compareTo(runs) >= 0;
            }

            void read() {
                tick.run();
                queued = false;
                next = limit();
            }

            void publish() {
                if (covers(next)) return;
                var previous = bound;
                bound = next;
                for (var item : rule.outputs()) credit(item.what(), item.amount(), previous);
                for (var row : rule.inputs()) for (var c : row.candidates()) {
                    tick.run();
                    if (c.remaining() != null) credit(c.remaining(), row.multiplier(), previous);
                }
                increased = previous.signum() > 0;
            }
        }

        BigInteger copies(Rule<K> rule, CapturedRecipe.Input<K> row) {
            var copies = BigInteger.valueOf(row.multiplier());
            var total = ZERO;
            boolean reads = false;
            boolean mixed = rule.mixed(row);
            for (var c : row.candidates()) {
                tick.run();
                BigInteger stock = available(c.stack().what());
                if (stock == null) return null;
                var unit = BigInteger.valueOf(c.stack().amount());
                BigInteger n = stock.divide(unit);
                // Check every wave so independent replay sees the same
                // gate sequence, including any widening. Candidate reads
                // skipped by a zero bottleneck or an infinite gate do not
                // participate in that gate's upper bound.
                if (incremented != null && allowance.signum() > 0 &&
                        incremented.equals(c.stack().what())) {
                    tick.run();
                    if (stock.add(allowance).compareTo(n.add(ONE).multiply(unit)) >= 0) incremented = null;
                }
                if (!mixed) n = n.divide(copies);
                if (n.signum() > 0 && c.configuration()) reads = true;
                total = total.add(n);
            }
            if (mixed) total = total.divide(copies);
            // Configuration may be charged just once per dispatch.
            return reads && total.signum() > 0 ? null : total;
        }

        boolean impossible(boolean seeds) {
            index = links();
            for (var rule : rules) {
                tick.run();
                gates.add(new Gate(rule));
            }
            for (int i = 0; i < index.settled; i++) {
                var gate = gates.get(index.order.get(i));
                gate.read();
                gate.publish();
            }
            for (int i = index.settled; i < index.order.size(); i++) gates.get(index.order.get(i)).wake();
            while (!queue.isEmpty()) {
                // Keep the frontier invisible to its own writes. All residual
                // gates run in the first wave, including readers of settled keys.
                changed.clear();
                for (var gate : queue) gate.read();
                while (!queue.isEmpty()) queue.removeFirst().publish();
                // Optimistic supply only increases. Once it could fund the
                // request, further propagation cannot establish a shortfall.
                if (!shortfall(seeds)) return false;
                for (var key : changed) for (int id : key.readers) {
                    tick.run();
                    gates.get(id).wake();
                }
            }
            if (index.settled == index.order.size() && !shortfall(seeds)) return false;
            for (var gate : gates) {
                tick.run();
                if (gate.bound != null && !gate.covers(gate.limit())) return false;
            }
            return true;
        }

        private Iterator<K> obligations;
        private K waitingFor;

        boolean shortfall(boolean seeds) {
            if (order.force()) {
                var gross = produced.getOrDefault(order.target, ZERO);
                if (gross != null && gross.compareTo(BigInteger.valueOf(order.amount)) < 0) return true;
            }
            if (seeds) return false;
            if (obligations == null) obligations = order.required.keySet().iterator();
            if (waitingFor != null && shortOf(waitingFor)) return true;
            waitingFor = null;
            while (obligations.hasNext()) {
                tick.run();
                var key = obligations.next();
                if (shortOf(key)) {
                    waitingFor = key;
                    return true;
                }
            }
            return shortOf(order.target);
        }

        boolean shortOf(K key) {
            var stock = available(key);
            if (stock == null) return false;
            var finalAmount = BigInteger.valueOf(order.required.getOrDefault(key, 0L));
            if (order.target.equals(key)) finalAmount = finalAmount.add(BigInteger.valueOf(order.amount));
            return stock.compareTo(finalAmount) < 0;
        }
    }

    /** A stock closure also excludes a smaller single-key payment when
     * the extra units cannot cross any used slot's next lot boundary.
     * The delivery and reserve predicates must see unchanged quantities.
     * The verifier still reconstructs the paid challenge independently. */
    enum ClosureResult { OPEN, BLOCKED, TIGHT }

    ClosureResult stockBound(Map<K, BigInteger> bill) {
        var test = stock(Map.of(), null, null);
        if (bill.size() == 1) {
            var line = bill.entrySet().iterator().next();
            var key = line.getKey();
            if (!order.target.equals(key) && !order.required.containsKey(key) &&
                    !order.external.contains(key) && line.getValue().signum() > 0) {
                test.incremented = key;
                test.allowance = line.getValue().subtract(ONE);
            }
        }
        if (!test.impossible(false)) return ClosureResult.OPEN;
        return test.incremented == null ? ClosureResult.BLOCKED : ClosureResult.TIGHT;
    }

    /** For support minimisation, give away every other legal purchase. */
    boolean blocked(Map<K, BigInteger> bill, K lowerOne, K onlyFinite) {
        return stock(bill, lowerOne, onlyFinite).impossible(false);
    }

    private Closure stock(Map<K, BigInteger> bill, K lowerOne, K onlyFinite) {
        return new Closure(key -> {
            if (order.external.contains(key) ||
                    onlyFinite != null && !onlyFinite.equals(key) && !order.target.equals(key)) return null;
            BigInteger quantity = PlanningInventory.exactAmount(order.stock, key).add(bill.getOrDefault(key, ZERO));
            return key.equals(lowerOne) ? quantity.subtract(ONE) : quantity;
        });
    }

    // A zero firing vector is already closed if every gate has limit zero.
    // Use the same stock, slot capacities and request checks as the full
    // closure. No production or supplier index is needed for this first wave.
    final class Opening {
        private final Closure zero = stock(Map.of(), null, null);
        boolean shortfall() { return zero.shortfall(false); }
        boolean blocked(Rule<K> rule) { return ZERO.equals(zero.new Gate(rule).limit()); }
    }

    /**
     * Keys whose every possible firing has nonnegative net change and
     * which have a real return. Their prefix requirement is a seed in
     * PRESERVE. Treat all other materials as freely available to the startup.
     */
    Set<K> catalysts() {
        Set<K> inputs = new HashSet<>(), spent = new HashSet<>();
        for (var rule : rules) {
            tick.run();
            var total = new HashMap<K, BigInteger>();
            for (var row : rule.inputs()) {
                var most = new HashMap<K, BigInteger>();
                for (var c : row.candidates()) {
                    tick.run();
                    K key = c.stack().what();
                    if (c.configuration() || order.external.contains(key) || order.target.equals(key)) {
                        spent.add(key);
                        continue;
                    }
                    inputs.add(key);
                    long net = c.stack().amount() - (key.equals(c.remaining()) ? 1 : 0);
                    most.merge(key, BigInteger.valueOf(net), BigInteger::max);
                }
                most.forEach((key, unit) -> {
                    tick.run();
                    total.merge(key, unit.multiply(BigInteger.valueOf(row.multiplier())), BigInteger::add);
                });
            }
            for (var out : rule.outputs()) {
                tick.run();
                total.merge(out.what(), BigInteger.valueOf(out.amount()).negate(), BigInteger::add);
            }
            total.forEach((key, cost) -> { tick.run(); if (cost.signum() > 0) spent.add(key); });
        }
        inputs.removeAll(spent);
        return inputs;
    }

    boolean needsSeed(Set<K> protectedKeys, Map<K, Long> allowed, K lowerOne, K onlyFinite) {
        if (!order.force()) return false;
        return new Closure(key -> {
            if (!protectedKeys.contains(key) || onlyFinite != null && !key.equals(onlyFinite)) return null;
            long count = allowed.getOrDefault(key, 0L);
            return BigInteger.valueOf(key.equals(lowerOne) ? count - 1 : count);
        }).impossible(true);
    }

    boolean requiredSeedsCovered(Map<K, Long> seeds) {
        for (var e : order.required.entrySet()) {
            tick.run();
            if (seeds.getOrDefault(e.getKey(), 0L) < e.getValue()) return false;
        }
        return true;
    }

    boolean coversSeeds(Set<K> protectedKeys, Map<K, Long> seeds, Map<K, BigInteger> initial) {
        if (!requiredSeedsCovered(seeds)) return false;
        // Without a replayed prefix, use the full initial load as an upper bound.
        for (var e : initial.entrySet()) {
            tick.run();
            if (protectedKeys.contains(e.getKey()) &&
                    e.getValue().compareTo(BigInteger.valueOf(seeds.getOrDefault(e.getKey(), 0L))) > 0) return false;
        }
        return true;
    }

    /** Existing mandatory keys can be increased for free in a type proof. */
    boolean smallerSupportBlocked(Set<K> protectedKeys, Map<K, Long> seeds) {
        var optional = new HashSet<>(protectedKeys);
        optional.removeAll(order.required.keySet());
        int extra = seeds.size() - order.required.size();
        if (extra <= 0) return extra == 0;
        if (extra == 1) return needsSeed(optional, Map.of(), null, null);
        for (K key : seeds.keySet()) {
            tick.run();
            if (!order.required.containsKey(key) && !needsSeed(optional, Map.of(), null, key)) return false;
        }
        return true;
    }
}
