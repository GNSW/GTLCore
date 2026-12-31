// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Necessary startup conditions, not a replacement for exact recovery search.
 *
 * An enabled recipe supplies all its outputs without limit and without spending
 * its inputs in this relaxation. Thus a closed deficit proves that the actual
 * final inventory cannot restart that input, even after replenishing terminal
 * materials. An open deficit does NOT prove a recovery word exists.
 */
final class SeedStartupGuard<K> implements AutoCloseable {
    private record Wait(int recipe, long amount) {}
    private final PlanningBudget budget;
    private final Set<String> excluded;
    private final SequenceSummary<K> summary;
    private final Map<K, Long> stock, retained;
    private final Set<K> external;
    private final K target;
    private final long amount;
    private Map<K, List<GraphRecipe<K>>> producers = new LinkedHashMap<>();
    private Map<K, List<GraphRecipe<K>>> returned = new LinkedHashMap<>();
    private final GraphRecipeCatalog<K> catalog;
    private boolean borrowedIndex;
    private long indexMemory;
    private final Map<K, Long> lost = new LinkedHashMap<>();
    private final Set<K> visited = new HashSet<>(), unlimited = new HashSet<>();
    private final ArrayDeque<K> pending = new ArrayDeque<>(), supplied = new ArrayDeque<>();
    private final Map<K, List<Wait>> waiting = new HashMap<>();
    private final List<GraphRecipe<K>> actions = new ArrayList<>();
    private final Set<GraphRecipe<K>> scanned = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<K> scanKeys = new HashSet<>();
    private final Set<K> unresolvedRoots = new HashSet<>();
    private final ArrayDeque<K> scanPending = new ArrayDeque<>();
    private final List<Integer> blocked = new ArrayList<>();
    private Iterator<K> keys;
    private Iterator<GraphRecipe<K>> recipes;
    private GraphRecipe<K> indexing, scanning, enabling;
    private Iterator<K> indexedOutputs, enabledOutputs;
    private Iterator<Map.Entry<K, Long>> scannedInputs, walkedInputs;
    private Iterator<GraphRecipe<K>> walkedRecipes;
    private final ArrayDeque<GraphRecipe<K>> enabled = new ArrayDeque<>();
    private Iterator<Wait> activeConsumers;
    private K suppliedKey;
    private int scanIndex, scanBlocked;
    private SeedConversionCertificate<K> conversion;
    private ClosedGain<K> finite;
    private TransferFloor joined;
    private Iterator<Map.Entry<K, ExactRational>> equivalents;
    private ExactRational credit;
    private K current, scanRoot;
    private long minimum, memory;
    private boolean rootProducers, selfRequired;
    private enum Phase { PROBE, INDEX, ROOTS, PROPAGATE, DEFICITS, CONVERSION, DONE }
    private Phase phase = Phase.INDEX;
    private int visitedCapacity;
    private Set<K> transfers = new HashSet<>();
    private boolean indexedDebits;
    private Iterator<K> debits;
    private Set<K> lotGains = new HashSet<>();
    private boolean targetChecked;
    private K pendingRoot;
    private StartupDebit<K, GraphRecipe<K>> indirect;
    private CapturedStateReturnClosure<K> wear;

    SeedStartupGuard(Collection<GraphRecipe<K>> available, SequenceSummary<K> summary,
                     Map<K, Long> stock, Map<K, Long> retained, Set<K> external,
                     K target, long amount, PlanningBudget budget) {
        this(available, Set.of(), summary, stock, retained, external, target, amount, budget);
    }

    SeedStartupGuard(Collection<GraphRecipe<K>> available, Set<String> excluded, SequenceSummary<K> summary,
                     Map<K, Long> stock, Map<K, Long> retained, Set<K> external,
                     K target, long amount, PlanningBudget budget) {
        this.summary = summary; this.stock = stock;
        this.excluded = excluded;
        this.retained = retained; this.external = external; this.target = target;
        this.amount = amount; this.budget = budget;
        catalog = excluded.isEmpty() && available instanceof GraphRecipeCatalog<K> indexed ? indexed : null;
        recipes = available.iterator();
        if (catalog != null && catalog.producerIndexAvailable() && catalog.startup() == null) {
            phase = Phase.PROBE;
            keys = summary.required().keySet().iterator();
        }
    }

    boolean step() {
        do {
            if (advance()) return true;
        } while (budget.continueTurn());
        return false;
    }

    void isolatedWear(CapturedStateReturnClosure<K> certificate) { wear = certificate; }

    private boolean advance() {
        budget.check();
        if (finite != null) {
            inspectConversions();
            return false;
        }
        // A transfer with an unpriced supplier can suspend for a
        // finite-conversion check. Resume it only after the walk.
        if (joined != null && phase != Phase.CONVERSION) {
            try {
                if (!joined.step()) return false;
            } catch (ExactRational.PrecisionLimit inconclusive) {
                // No partial lower bound survives an incomplete scan.
            }
            joined.close();
            joined = null;
            return false;
        }
        if (phase == Phase.PROPAGATE && unresolvedRoots.isEmpty()) { phase = Phase.DONE; return true; }
        if (enabledOutputs != null || !enabled.isEmpty()) {
            if (enabledOutputs == null) {
                enabling = enabled.removeFirst(); enabledOutputs = enabling.outputs().keySet().iterator();
            }
            if (enabledOutputs.hasNext()) {
                K key = enabledOutputs.next();
                if (enabling.outputs().get(key) > enabling.inputs().getOrDefault(key, 0L) && unlimited.add(key)) {
                    reserve(96);
                    unresolvedRoots.remove(key);
                    // Later inputs observe unlimited directly. Only consumers
                    // already registered need a propagation event.
                    if (waiting.containsKey(key)) supplied.add(key);
                }
                if (!enabledOutputs.hasNext()) { enabledOutputs = null; enabling = null; }
            } else { enabledOutputs = null; enabling = null; }
            return false;
        }
        if ((phase == Phase.PROPAGATE || phase == Phase.DEFICITS) && (activeConsumers != null || !supplied.isEmpty())) {
            if (activeConsumers == null) {
                suppliedKey = supplied.removeFirst();
                activeConsumers = waiting.getOrDefault(suppliedKey, List.of()).iterator();
            }
            if (activeConsumers.hasNext()) {
                var consumer = activeConsumers.next();
                if (unlimited.contains(suppliedKey) || finalStock(suppliedKey).compareTo(BigInteger.valueOf(consumer.amount())) >= 0) {
                    activeConsumers.remove(); int index = consumer.recipe();
                    int count = blocked.get(index) - 1; blocked.set(index, count);
                    if (count == 0) enable(actions.get(index));
                }
            }
            if (!activeConsumers.hasNext()) { activeConsumers = null; suppliedKey = null; }
            return false;
        }
        if (phase == Phase.INDEX) {
            if (catalog != null && catalog.startup() != null) {
                borrowIndex(catalog.startup());
                finishIndex();
                return false;
            }
            if (debits != null) {
                K input = debits.next();
                long delta = balance(indexing, input);
                if ((delta < 0 || delta == 0 && indexing.inputs().get(input) > indexing.outputs().getOrDefault(input, 0L))
                        && transfers.add(input)) {
                    reserve(64);
                    indexMemory += 64;
                }
                if (!debits.hasNext()) {
                    debits = null;
                    if (indexedOutputs == null) indexing = null;
                }
                return false;
            }
            if (indexedOutputs != null) {
                if (!indexedOutputs.hasNext()) { indexedOutputs = null; indexing = null; return false; }
                K key = indexedOutputs.next();
                if (indexing.outputs().get(key) > indexing.inputs().getOrDefault(key, 0L)) {
                    if (!indexedDebits) {
                        indexedDebits = true;
                        if (!indexing.inputs().isEmpty()) debits = indexing.inputs().keySet().iterator();
                    }
                    reserve(96); indexMemory += 96;
                    producers.computeIfAbsent(key, ignored -> new ArrayList<>()).add(indexing);
                } else {
                    reserve(96); indexMemory += 96;
                    returned.computeIfAbsent(key, ignored -> new ArrayList<>()).add(indexing);
                    if (balance(indexing, key) > 0 && lotGains.add(key)) {
                        reserve(64);
                        indexMemory += 64;
                    }
                }
                if (!indexedOutputs.hasNext()) { indexedOutputs = null; if (debits == null) indexing = null; }
            } else if (recipes.hasNext()) {
                indexing = recipes.next();
                if (excluded.contains(indexing.id())) { indexing = null; return false; }
                // An unused producer still makes its output a produced
                // material. Never mistake that output for raw supply.
                indexedDebits = false;
                indexedOutputs = indexing.outputs().keySet().iterator();
            } else {
                if (catalog != null) {
                    var known = catalog.rememberStartup(producers, returned, transfers, lotGains, indexMemory);
                    if (known != null) borrowIndex(known);
                }
                finishIndex();
            }
        } else if (phase == Phase.PROBE || phase == Phase.ROOTS) {
            // Only consumed, produced inputs can lose a restart token. If the
            // candidate spends only terminal material, the closure cannot add
            // a seed obligation. Inspect each key once before building it.
            if (pendingRoot != null || keys.hasNext() || !targetChecked && !summary.required().containsKey(target)) {
                K key;
                if (pendingRoot != null) { key = pendingRoot; pendingRoot = null; }
                else if (keys.hasNext()) key = keys.next();
                else { key = target; targetChecked = true; }
                if (!external.contains(key) && spendsAfterDelivery(summary, key, target, amount)) {
                    // Every net-growing producer has a physical output. If none
                    // of the consumed keys has one, building the full startup
                    // index cannot discover a root. A hit only requests indexing.
                    if (phase == Phase.PROBE) {
                        if (catalog.hasProducer(key)) {
                            phase = Phase.INDEX;
                            pendingRoot = key;
                        }
                        return false;
                    }
                    if (!producers.containsKey(key) || wear != null && wear.isolatedWear(key)) return false;
                    if (unresolvedRoots.add(key)) reserve(48);
                    enqueueScan(key);
                    // A finite intermediate stock may enable a conversion
                    // once without being sufficient for a whole startup lot.
                    var sources = producers.get(key);
                    if (transfers.contains(key) && !batchGain(key))
                        joined = new TransferFloor(key, sources);
                    if (sources.size() == 1 && sources.get(0).outputs().size() == 1 &&
                            (sources.get(0).inputs().size() == 1 || transfers.contains(key)))
                        finite = new ClosedGain<>(key, external, k -> batchGain(k) ? null : producers.get(k), budget);
                }
            } else {
                keys = null;
                if (scanPending.isEmpty()) { phase = Phase.DONE; return true; }
                phase = Phase.PROPAGATE;
            }
        } else if (phase == Phase.PROPAGATE) {
            if (scannedInputs == null && scanRoot != null && unlimited.contains(scanRoot)) recipes = null;
            if (scannedInputs != null) {
                if (scannedInputs.hasNext()) {
                    var input = scannedInputs.next(); K key = input.getKey();
                    if (!external.contains(key) && !unlimited.contains(key) && producers.containsKey(key) && finalStock(key).compareTo(BigInteger.valueOf(input.getValue())) < 0) {
                        reserve(96); waiting.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new Wait(scanIndex, input.getValue())); scanBlocked++;
                        enqueueScan(key);
                    }
                }
                if (!scannedInputs.hasNext()) finishScanning();
            } else if (recipes != null && recipes.hasNext()) {
                scanning = recipes.next();
                if (!scanned.add(scanning)) { scanning = null; return false; }
                reserve(96); scanIndex = actions.size(); actions.add(scanning); scanBlocked = 0;
                scannedInputs = scanning.inputs().entrySet().iterator();
                if (!scannedInputs.hasNext()) finishScanning();
            } else if (!scanPending.isEmpty()) {
                K key = scanPending.removeFirst();
                scanRoot = key;
                recipes = unlimited.contains(key) ? null : producers.getOrDefault(key, List.of()).iterator();
            } else {
                // Only the backward dependencies of spent inputs can affect
                // their restart closure. The producer index still covers the
                // entire allowed catalog, including unused alternatives.
                recipes = null;
                reserve(48L * (summary.required().size() + 1L));
                var ordered = new ArrayList<>(summary.required().keySet());
                if (!summary.required().containsKey(target)) ordered.add(target);
                ordered.sort(Comparator.comparing(summary::required));
                keys = ordered.iterator(); phase = Phase.DEFICITS;
            }
        } else if (phase == Phase.DEFICITS) {
            if (keys.hasNext()) {
                K key = keys.next();
                if (unresolvedRoots.contains(key)) {
                    // Only still-closed inputs need a cycle walk. Ordinary
                    // stocked or terminal-fed materials stop at the closure.
                    startWalk(key);
                }
            } else { phase = Phase.DONE; return true; }
        } else if (phase == Phase.CONVERSION) {
            if (walkedInputs != null) {
                if (walkedInputs.hasNext()) {
                    var input = walkedInputs.next();
                    // A receipt of the root may depend on itself. If all
                    // root producers require it, spending a smaller amount
                    // upstream cannot lower their minimum opening lot.
                    if (joined == null && (rootProducers || !selfRequired) && input.getKey().equals(current)) {
                        minimum = minimum == 0 ? input.getValue() : Math.min(minimum, input.getValue());
                        // The one-slot lower bound cannot prove a lost
                        // startup here. Joint debits were checked separately.
                        if (finalStock(current).compareTo(BigInteger.valueOf(minimum)) >= 0) {
                            pending.clear(); walkedInputs = null; walkedRecipes = null; current = null; phase = Phase.DEFICITS;
                            return false;
                        }
                    }
                    enqueue(input.getKey());
                } else walkedInputs = null;
            } else if (walkedRecipes != null) {
                if (walkedRecipes.hasNext()) {
                    var inputs = walkedRecipes.next().inputs();
                    if (rootProducers && !inputs.containsKey(current)) selfRequired = false;
                    walkedInputs = inputs.entrySet().iterator();
                } else walkedRecipes = null;
            } else if (pending.isEmpty()) {
                if (joined != null || minimum > 0 && finalStock(current).compareTo(BigInteger.valueOf(minimum)) < 0) {
                    if (conversion == null) conversion = new SeedConversionCertificate<>(producers, returned, visited, current, budget);
                    if (!conversion.step()) return false;
                    boolean exempt = conversion.certified(); conversion.close(); conversion = null;
                    if (joined != null) {
                        if (exempt) {
                            unresolvedRoots.remove(current);
                            joined.close(); joined = null;
                        }
                        current = null; phase = Phase.ROOTS;
                        return false;
                    }
                    if (!exempt) {
                        reserve(96); lost.merge(current, minimum, Math::max);
                        // Propagate one finite reserve before asking for another
                        // representation of the same startup.
                        supplied.add(current);
                    }
                }
                current = null; phase = Phase.DEFICITS;
            } else {
                K key = pending.removeFirst();
                rootProducers = key.equals(current);
                walkedRecipes = producers.getOrDefault(key, List.of()).iterator();
            }
        } else return true;
        return false;
    }

    /**
     * A pure read preserves value in every batch. A non-reusable fixed
     * charge may balance at one firing but create stock in a larger push.
     * Only the latter can hide a producer from the single-firing index.
     */
    private boolean batchGain(K key) { return lotGains.contains(key); }

    /** Upper bound on per-firing net balance for any allowed push size. */
    private long balance(GraphRecipe<K> recipe, K key) {
        long variable = recipe.inputs().getOrDefault(key, 0L) - recipe.configurationInputs().getOrDefault(key, 0L);
        return recipe.executionOutputs().getOrDefault(key, 0L) - variable;
    }

    /**
     * Priced startup tokens. A form produced only by direct conversions
     * from the root is worth the cheapest exact input/output ratio. These
     * conversions never increase total value. Before the first value gain
     * some producer of the root must be enabled, including ALL its inputs
     * at once. Other inputs are priced at zero. E.g. A -> B, A+B -> 3A
     * requires two tokens across A and B even though each slot needs one.
     * This is a reserve for this word, never a refutation of the order.
     */
    private final class TransferFloor implements AutoCloseable {
        private final K root;
        private final Iterator<GraphRecipe<K>> gains;
        private record Quote(ExactRational unit, long minDebit, long maxYield, long collateral, boolean shared) {}
        private final Map<K, Quote> prices = new HashMap<>();
        private Iterator<Map.Entry<K, Long>> inputs;
        private Iterator<GraphRecipe<K>> conversions;
        private Map.Entry<K, Long> input;
        private ExactRational price, cost, output, threshold;
        private BigInteger launch, single, first;
        private GraphRecipe<K> firing, cheapest;
        private long minDebit, maxYield, collateral;
        private boolean shared, unpriced;
        private boolean indirectStarted, nested;
        private BigInteger beforeReceipt;
        private Set<K> useful;
        private ExactRational other = ExactRational.ZERO;
        private long bytes;

        TransferFloor(K root, List<GraphRecipe<K>> sources) {
            this.root = root;
            gains = sources.iterator();
            budget.reserve(4096);
            bytes = 4096;
        }

        // A coproduct can pay several ports. Distribute its debit only
        // among forms present in an opening. Irrelevant outputs have
        // zero weight. Do not charge the same batch twice at launch.
        private Iterator<GraphRecipe<K>> openings;
        private Iterator<K> forms, coproducts;
        private GraphRecipe<K> pricing;
        private BigInteger debit, yield;
        private Iterator<Map.Entry<K, Long>> fallback;

        private void updatePrice() {
            var rate = new ExactRational(debit, yield);
            if (price == null || rate.compareTo(price) < 0) price = rate;
        }

        boolean step() {
            if (fallback != null) {
                var port = fallback.next();
                K key = port.getKey();
                if ((key.equals(root) || prices.get(key) != null ||
                        beforeReceipt != null && !external.contains(key) && producers.containsKey(key)) &&
                        finalStock(key).compareTo(BigInteger.valueOf(port.getValue())) < 0) {
                    reserve(96);
                    lost.merge(key, port.getValue(), Math::max);
                }
                return !fallback.hasNext();
            }
            if (openings != null) {
                if (forms == null || !forms.hasNext()) {
                    forms = openings.next().inputs().keySet().iterator();
                }
                if (forms.hasNext() && useful.add(forms.next())) {
                    budget.reserve(64);
                    bytes += 64;
                }
                if (!forms.hasNext() && !openings.hasNext()) {
                    forms = null;
                    openings = null;
                }
                return false;
            }
            if (coproducts != null) {
                K form = coproducts.next();
                if (!input.getKey().equals(form) && useful.contains(form)) {
                    long extra = balance(pricing, form);
                    if (extra > 0) {
                        shared = true;
                        yield = yield.add(BigInteger.valueOf(extra));
                    }
                }
                if (!coproducts.hasNext()) {
                    coproducts = null;
                    pricing = null;
                    updatePrice();
                }
                return false;
            }
            if (conversions != null) {
                if (conversions.hasNext()) {
                    var source = conversions.next();
                    long debit = -balance(source, root);
                    nested |= source.inputs().size() > 1;
                    if (debit <= 0) return priced(null);
                    long units = balance(source, input.getKey());
                    minDebit = Math.min(minDebit, debit);
                    maxYield = Math.max(maxYield, units);
                    // The final conversion must also fund any returned root
                    // material before receiving its own output.
                    collateral = Math.min(collateral, source.inputs().get(root) - debit);
                    this.debit = BigInteger.valueOf(debit);
                    yield = BigInteger.valueOf(units);
                    if (source.executionOutputs().size() == 1) updatePrice();
                    else {
                        if (useful == null) {
                            useful = new HashSet<>();
                            openings = producers.get(root).iterator();
                        }
                        pricing = source;
                        coproducts = source.executionOutputs().keySet().iterator();
                    }
                    return false;
                }
                return priced(new Quote(price, minDebit, maxYield, collateral, shared));
            }
            if (inputs != null) {
                if (inputs.hasNext()) {
                    input = inputs.next();
                    K key = input.getKey();
                    if (key.equals(root)) {
                        var debit = BigInteger.valueOf(input.getValue());
                        cost = cost.add(ExactRational.of(debit));
                        launch = launch.add(debit);
                    } else if (prices.containsKey(key)) addCost(prices.get(key));
                    else if (!external.contains(key) && producers.containsKey(key) && !batchGain(key)) {
                        conversions = producers.get(key).iterator();
                        price = null;
                        shared = false;
                        minDebit = collateral = Long.MAX_VALUE;
                        maxYield = 0;
                    }
                    return false;
                }
                launch = launch.max(single);
                first = first == null ? launch : first.min(launch);
                if (cost.signum() == 0 && (!unpriced || producers.get(root).size() != 1)) return true;
                if (cost.signum() > 0 && cost.compareTo(output) < 0 && (threshold == null || cost.compareTo(threshold) < 0)) {
                    threshold = cost;
                    cheapest = firing;
                }
                inputs = null;
                return false;
            }
            if (gains.hasNext()) {
                firing = gains.next();
                if (firing.batchSensitiveInputs()) {
                    // The direct price is per run. Only the first push
                    // has to pay a configuration charge in the relaxation.
                    if (producers.get(root).size() != 1) return true;
                    unpriced = true;
                    return false;
                }
                output = ExactRational.of(BigInteger.valueOf(firing.outputs().get(root)));
                inputs = firing.inputs().entrySet().iterator();
                cost = ExactRational.ZERO;
                single = launch = BigInteger.ZERO;
                return false;
            }
            // A missing direct quote can still be paid through other
            // intermediates. Account for their joint lot sizes as well.
            if (beforeReceipt == null && (unpriced || nested) && producers.get(root).size() == 1) {
                if (!indirectStarted) {
                    ledger().begin(root, firing);
                    indirectStarted = true;
                }
                if (!indirect.step()) return false;
                beforeReceipt = indirect.dissipative() ? BigInteger.ZERO : indirect.required();
                if (beforeReceipt.compareTo(finalStock(root)) > 0) unpriced = true;
            }
            if (beforeReceipt != null || threshold != null && !prices.isEmpty()) {
                // Both are necessary: the first increase of total value,
                // and the first net receipt of the root itself. Before that
                // receipt only direct conversions can supply deficient forms.
                BigInteger needed = beforeReceipt == null ? BigInteger.ZERO : beforeReceipt;
                if (threshold != null && !prices.isEmpty())
                    needed = needed.max(threshold.subtract(other).ceil().max(first));
                if (needed.compareTo(finalStock(root)) > 0) {
                    // An unpriced form may still belong to a dissipative
                    // transformation chain. Consult the ordinary conversion
                    // certificate before imposing a transfer reserve.
                    if (unpriced) {
                        unpriced = false;
                        startWalk(root);
                        return false;
                    }
                    if (needed.bitLength() <= 63) {
                        reserve(96);
                        lost.merge(root, needed.longValueExact(), Math::max);
                    } else {
                        // Converting the joint requirement to root units
                        // overflowed. Keep the actual one-firing basket. Each
                        // port fits even when their root equivalent does not.
                        fallback = (cheapest == null ? firing : cheapest).inputs().entrySet().iterator();
                        return !fallback.hasNext();
                    }
                }
            }
            return true;
        }

        private boolean priced(Quote quote) {
            budget.reserve(288);
            bytes += 288;
            prices.put(input.getKey(), quote);
            if (quote == null) unpriced = true;
            else {
                other = other.add(quote.unit.multiply(ExactRational.of(finalStock(input.getKey()))));
                addCost(quote);
            }
            conversions = null;
            return false;
        }

        private void addCost(Quote quote) {
            if (quote == null) return;
            BigInteger full = BigInteger.valueOf(input.getValue());
            cost = cost.add(quote.unit.multiply(ExactRational.of(full)));
            // Returned forms must be present at launch but contribute
            // equally to the value after the firing.
            Long restored = firing.outputs().get(input.getKey());
            if (restored != null)
                output = output.add(quote.unit.multiply(ExactRational.of(BigInteger.valueOf(restored))));
            var missing = full.subtract(finalStock(input.getKey()));
            if (missing.signum() <= 0) return;
            // Every combination of conversions must cost at least these
            // two relaxations. No fractional conversion may supply a lot.
            var runs = CheckedAmounts.ceilDiv(missing, BigInteger.valueOf(quote.maxYield));
            var price = quote.unit.multiply(ExactRational.of(missing)).ceil();
            var amount = price.max(runs.multiply(BigInteger.valueOf(quote.minDebit)));
            single = single.max(amount.add(BigInteger.valueOf(quote.collateral)));
            if (!quote.shared) launch = launch.add(amount);
        }

        public void close() { budget.release(bytes); bytes = 0; }
    }

    private void inspectConversions() {
        if (equivalents == null) {
            if (!finite.step()) return;
            if (finite.growth() != null && finalStock(finite.root()).compareTo(BigInteger.valueOf(finite.lot())) < 0) {
                credit = ExactRational.ZERO;
                equivalents = finite.weights().entrySet().iterator();
                return;
            }
        } else if (equivalents.hasNext()) {
            var entry = equivalents.next();
            if (entry.getKey().equals(finite.anchor())) return;
            try {
                credit = credit.add(entry.getValue().multiply(ExactRational.of(finalStock(entry.getKey()))));
                return;
            } catch (ExactRational.PrecisionLimit tooWide) {
                // Keep the ordinary closure when this check is inconclusive.
            }
        } else {
            var w = finite.weights().get(finite.anchor());
            var required = BigInteger.valueOf(finite.lot()).multiply(credit.denominator()).subtract(credit.numerator());
            var floor = CheckedAmounts.ceilDiv(required.multiply(w.denominator()), w.numerator().multiply(credit.denominator()));
            if (finalStock(finite.anchor()).compareTo(floor) < 0) {
                reserve(96);
                if (floor.bitLength() > 63) lost.merge(finite.root(), finite.lot(), Math::max);
                else lost.merge(finite.anchor(), floor.longValueExact(), Math::max);
            }
        }
        finite.close();
        finite = null;
        equivalents = null;
        credit = null;
    }

    private BigInteger finalStock(K key) {
        BigInteger result = summary.remaining(key, target, amount, stock, retained);
        return result.max(BigInteger.valueOf(lost.getOrDefault(key, 0L)));
    }

    private void finishIndex() {
        recipes = null; indexing = null; indexedOutputs = debits = null;
        if (keys == null) keys = summary.required().keySet().iterator();
        phase = Phase.ROOTS;
    }

    private void borrowIndex(GraphRecipeCatalog.Startup<K> index) {
        // A completed catalog index contains no stock, exclusions, pending
        // checks or decisions. A cancelled partial index is never published.
        producers = index.growing(); returned = index.returned();
        transfers = index.transfers(); lotGains = index.lotGains(); borrowedIndex = true;
        budget.release(indexMemory); memory -= indexMemory; indexMemory = 0;
    }

    static <K> boolean spendsAfterDelivery(SequenceSummary<K> summary, K key, K target, long amount) {
        return summary.delta(key).compareTo(key.equals(target) ? BigInteger.valueOf(amount) : BigInteger.ZERO) < 0;
    }

    private StartupDebit<K, GraphRecipe<K>> ledger() {
        if (indirect == null) indirect = new StartupDebit<>(budget) {
            GraphRecipe<K> option(K key, int n) {
                if (external.contains(key) || batchGain(key)) return null;
                var rows = producers.get(key);
                return rows == null || n >= rows.size() ? null : rows.get(n);
            }
            boolean single(GraphRecipe<K> row) { return row.executionOutputs().size() == 1; }
            int width(GraphRecipe<K> row) { return row.inputs().size(); }
            Iterator<K> inputs(GraphRecipe<K> source) { return source.inputs().keySet().iterator(); }
            BigInteger balance(GraphRecipe<K> source, K key) {
                return BigInteger.valueOf(SeedStartupGuard.this.balance(source, key));
            }
            BigInteger launch(GraphRecipe<K> source, K key) {
                return BigInteger.valueOf(source.inputs().getOrDefault(key, 0L));
            }
            BigInteger once(GraphRecipe<K> source, K key) {
                return BigInteger.valueOf(source.configurationInputs().getOrDefault(key, 0L)
                        - source.reusableInputs().getOrDefault(key, 0L));
            }
            boolean returned(K key) { return returned.containsKey(key); }
            BigInteger stock(K key) { return finalStock(key); }
        };
        return indirect;
    }

    private void finishScanning() {
        blocked.add(scanBlocked);
        if (scanBlocked == 0) enable(scanning);
        scannedInputs = null; scanning = null;
    }

    private void enable(GraphRecipe<K> recipe) {
        enabled.add(recipe);
    }

    private void enqueueScan(K key) {
        if (scanKeys.add(key)) { reserve(96); scanPending.addLast(key); }
    }

    private void startWalk(K key) {
        current = key;
        minimum = 0;
        // The FIFO walk examines all root producers before any upstream
        // transfer. A batch-only gain may escape the single-firing index.
        selfRequired = !batchGain(key);
        visited.clear();
        enqueue(key);
        phase = Phase.CONVERSION;
    }

    private void enqueue(K key) {
        // An emitter is an unlimited leaf, even when the key is
        // craftable. Its manufacturing route cannot lower a startup
        // debit or back a finite conversion weight.
        if (external.contains(key) || !producers.containsKey(key) || !visited.add(key)) return;
        if (visited.size() > visitedCapacity) { reserve(96); visitedCapacity = visited.size(); }
        pending.add(key);
    }

    private void reserve(long bytes) { budget.reserve(bytes); memory += bytes; }
    Map<K, Long> lost() { return lost; }
    @Override public void close() {
        if (indirect != null) { indirect.close(); indirect = null; }
        if (joined != null) { joined.close(); joined = null; }
        if (finite != null) { finite.close(); finite = null; }
        if (conversion != null) { conversion.close(); conversion = null; }
        budget.release(memory); memory = 0;
        if (!borrowedIndex && producers != null) { producers.clear(); returned.clear(); }
        producers = null; returned = null; transfers = lotGains = null; debits = null; indexMemory = 0;
        pending.clear(); supplied.clear(); enabled.clear(); waiting.clear(); actions.clear(); blocked.clear(); visited.clear(); unlimited.clear();
        scanned.clear(); scanKeys.clear(); scanPending.clear(); unresolvedRoots.clear();
        indexedOutputs = null; enabledOutputs = null; scannedInputs = null; walkedInputs = null; walkedRecipes = null;
        keys = null; recipes = null; pendingRoot = null;
        activeConsumers = null; indexing = null; scanning = null; enabling = null; suppliedKey = null;
    }
}
