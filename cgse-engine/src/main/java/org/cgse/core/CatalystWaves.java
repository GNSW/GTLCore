// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/**
 * Optional larger batches starting from a verified physical word. Compute
 * the price of one extra working set in terminal materials, then project
 * first uses onto their selected components. All numbers here only choose
 * a proposal. No insufficiency, optimality or coverage proof uses them.
 */
final class CatalystWaves<K> implements AutoCloseable {
    private GraphCompiler.Compiled<K> graph;
    private final Set<String> active;
    private GraphCompilation<K> projection;
    private Iterator<Primer> quotes;
    private Primer current;
    private Iterator<String> matching;
    private final GraphCompiler<K> compiler;
    private final GraphPlan<K> paid;
    private final Map<K, Long> stock;
    private final Set<K> external;
    private final PlanningBudget budget;
    private final int extra;
    private final Map<K, Primer> direct = new LinkedHashMap<>();
    private final Map<K, BigInteger> price = new HashMap<>();
    private final Map<String, List<GraphRecipe<K>>> groups = new HashMap<>();
    private Iterator<K> keys;
    private Iterator<String> uses;
    private int region, port;
    private long bytes;
    private boolean useful;

    CatalystWaves(GraphCompiler.Compiled<K> graph, GraphCompiler<K> compiler, GraphPlan<K> paid, Map<K, Long> stock,
                  Set<K> external, CatalystPolicy policy, PlanningBudget budget) {
        this.graph = graph;
        this.compiler = compiler;
        this.paid = paid;
        this.stock = stock;
        this.external = external;
        this.budget = budget;
        extra = policy.maxExtraCopies();
        var counts = paid.knownPatternTimes();
        active = (counts == null ? paid.recipes() : counts).keySet();
        keys = paid.initialExact().keySet().iterator();
    }

    boolean step() {
        for (int i = 0; i < 32; i++) {
            budget.check();
            if (current != null) {
                if (quotes == null ? current.price() : current.size()) current = null;
            } else if (keys != null) {
                if (keys.hasNext()) inspect(keys.next());
                else {
                    keys = null;
                    quotes = direct.values().iterator();
                }
            } else if (quotes != null) {
                if (quotes.hasNext()) {
                    current = quotes.next();
                    current.inputs = current.recipe.inputs().entrySet().iterator();
                    continue;
                }
                if (!useful) return true;
                quotes = null;
                matching = active.iterator();
            } else if (matching != null) {
                // Source selection can prefer the primer over the
                // carrier return. Do not mistake that branch for the
                // cycle(s) actually executed by the paid count model.
                if (active.size() != graph.recipes().size() ||
                        matching.hasNext() && !graph.recipes().containsKey(matching.next())) {
                    projection = GraphCompilation.forWitness(compiler, paid.target(), active, budget);
                } else if (matching.hasNext()) continue;
                matching = null;
            } else if (projection != null) {
                if (!projection.step()) continue;
                graph = projection.result();
                reserve(graph.estimatedBytes());
                projection.close();
                projection = null;
            } else if (uses == null) {
                reserve(256L + graph.recipes().size() * 176L);
                uses = active.iterator();
            } else if (region < graph.regions().size()) {
                var component = graph.regions().get(region);
                if (component.cyclic()) {
                    var rows = component.recipes();
                    var order = port == 0 ? new ArrayList<GraphRecipe<K>>() : groups.get(rows.get(0).id());
                    groups.put(rows.get(port++).id(), order);
                    if (port != rows.size()) continue;
                }
                region++;
                port = 0;
            } else if (uses.hasNext()) {
                var id = uses.next();
                var order = groups.get(id);
                if (order != null) order.add(graph.recipes().get(id));
            } else return true;
        }
        return false;
    }

    private void inspect(K key) {
        long reserved = paid.seeds().getOrDefault(key, 0L);
        if (reserved == 0) {
            // A partial final period may spend the initial carrier.
            var source = graph.selected().get(key);
            if (source != null && active.contains(source.id())) useful = true;
            return;
        }
        if (stock.getOrDefault(key, 0L) > reserved) useful = true;
        if (extra == 0) return;
        current = new Primer(key, reserved);
    }

    // Work can stop on any producer or port. Aggregate the price across
    // all carriers before allocating their shared terminal stock.
    private final class Primer {
        final K key;
        final long unit;
        Iterator<GraphRecipe<K>> sources;
        Iterator<Map.Entry<K, Long>> inputs;
        GraphRecipe<K> recipe;
        BigInteger batches;
        int copies = extra;

        Primer(K key, long unit) {
            this.key = key;
            this.unit = unit;
            sources = compiler.producers(key).iterator();
        }

        boolean price() {
            if (sources != null) {
                if (sources.hasNext()) {
                    var source = sources.next();
                    if (active.contains(source.id())) return false;
                    if (recipe != null || !source.configurationInputs().isEmpty() ||
                            source.hasInputReturns() || source.outputs().size() != 1) return unpriced();
                    recipe = source;
                    return false;
                }
                sources = null;
                if (recipe == null) return unpriced();
                inputs = recipe.inputs().entrySet().iterator();
            }
            if (inputs.hasNext()) {
                var input = inputs.next();
                if (batches == null) {
                    if (!compiler.producers(input.getKey()).isEmpty() || external.contains(input.getKey()))
                        return unpriced();
                } else {
                    var cost = BigInteger.valueOf(input.getValue()).multiply(batches);
                    price.merge(input.getKey(), cost, BigInteger::add);
                }
                return false;
            }
            if (batches != null) return true;
            reserve(256L + recipe.inputs().size() * 160L);
            direct.put(key, this);
            batches = BigInteger.valueOf(1 + (unit - 1) / recipe.outputs().get(key));
            inputs = recipe.inputs().entrySet().iterator();
            return false;
        }

        private boolean unpriced() {
            useful = true; // leave complex starters to ordinary bootstrap
            return true;
        }

        boolean size() {
            if (inputs.hasNext() && copies > 0) {
                K input = inputs.next().getKey();
                var room = PlanningInventory.exactAmount(stock, input)
                        .subtract(paid.initialExact().getOrDefault(input, BigInteger.ZERO));
                copies = room.signum() <= 0 ? 0 : (int) Math.min(copies, ExactAmounts.capped(room.divide(price.get(input))));
                return false;
            }
            inputs = null;
            long yield = recipe.outputs().get(key);
            if (yield > unit)
                copies = (int) Math.min(extra, ExactAmounts.capped(BigInteger.valueOf(copies)
                        .multiply(BigInteger.valueOf(yield)).divide(BigInteger.valueOf(unit))));
            useful |= copies > 0;
            return true;
        }
    }

    GraphCompiler.Compiled<K> graph() { return graph; }

    boolean useful() { return useful; }
    List<GraphRecipe<K>> order(GraphCompiler.Region<K> group) { return groups.get(group.recipes().get(0).id()); }

    int allowance(K key) {
        var primer = direct.get(key);
        return primer == null ? extra : primer.copies;
    }

    GraphRecipe<K> direct(K key) {
        var primer = direct.get(key);
        return primer == null ? null : primer.recipe;
    }

    private void reserve(long n) {
        budget.reserve(n);
        bytes += n;
    }

    @Override public void close() {
        if (projection != null) projection.close();
        projection = null;
        if (bytes > 0) budget.release(bytes);
        bytes = 0;
    }
}
