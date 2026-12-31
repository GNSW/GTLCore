// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Optional private-intermediate macro view. Failure never excludes original interleavings. */
final class CountRecovery<K> implements AutoCloseable {

    private final PlanningBudget budget;
    private final Map<String, PlanStep> bodies = new LinkedHashMap<>();
    private IntegerCountSearch<K> search;
    private final IntegerCountBranch<K> owner;
    private final Deque<Collection<GraphRecipe<K>>> candidates = new ArrayDeque<>();
    private CountRecoveryFuel<K> fuel;
    private CountRecoveryFuel<K>.Allocation allocation;
    private boolean expanded;
    private CountChainSchedule<K> entry;
    private Map<K, Long> entryStock;
    private boolean entryTried, entryActive;
    private CountRecoveryTemplates.Template<K> template;
    private Discovery discovery;
    private List<GraphRecipe<K>> interfaces;
    private boolean pricedFuel;
    private PlanStep witness;
    private long memory;

    private record Signature<K>(Map<K, Long> inputs, Map<K, Long> outputs) {}

    CountRecovery(IntegerCountBranch<K> branch) {
        owner = branch;
        budget = branch.budget;
        discovery = new Discovery(null);
    }

    private record Macro<K>(GraphRecipe<K> recipe, PlanStep body) {}

    /** Each successful pass replaces one producer and all its exits by the
     * same number of exits, so the number of active recipes strictly falls.
     * A second, optional traversal keeps the original interface calls too. */
    private final class Discovery {
        private final Map<String, GraphRecipe<K>> compiled = new LinkedHashMap<>();
        private final Map<K, Integer> producers = new HashMap<>();
        private final Map<K, List<GraphRecipe<K>>> consumers = new HashMap<>();
        private final boolean opening;
        private List<GraphRecipe<K>> ordered;
        private int cursor, aliases, stages;
        private boolean reusable = true;

        Discovery(List<GraphRecipe<K>> open) {
            opening = open != null;
            ordered = open;
        }

        boolean step() {
            if (ordered == null) {
                var model = owner.model;
                long entries = model.recipes.stream().mapToLong(CountRecovery::ports).sum();
                if (!reserve(2048L + 512L * model.recipes.size() + 384L * entries)) return true;
                template = model.recoveryTemplates == null ? null : model.recoveryTemplates.reuse(model);
                if (template != null) {
                    bodies.putAll(template.bodies);
                    budget.note("count_recovery_cache", "reused; recipes=" + template.recipes.size() +
                            "; macros=" + bodies.size() + "; structural_only");
                    activate(template.recipes, template.retained);
                    return true;
                }
                Set<Signature<K>> signatures = new HashSet<>();
                for (var recipe : model.recipes) {
                    budget.check();
                    if (ordinary(recipe) && !signatures.add(new Signature<>(recipe.inputs(), recipe.outputs()))) aliases++;
                    else compiled.put(recipe.id(), recipe);
                }
                index();
                return false;
            }
            if (opening && cursor == 0) index();
            while (cursor < ordered.size()) {
                var first = ordered.get(cursor++);
                budget.check();
                if (ordinary(first) && compiled.containsKey(first.id())) {
                    if (opening) open(first);
                    else contract(first);
                }
                if (budget.yieldRequested()) return false;
            }
            if (opening) {
                int calls = compiled.size() - ordered.size();
                if (calls > 0) {
                    budget.note("count_recovery_interfaces", "optional_calls=" + calls + "; primitive_phases_retained");
                    begin(compiled.values());
                }
                return true;
            }
            if (compiled.size() < ordered.size()) {
                // A stale incidence mentioning a removed recipe is retried
                // only in the next, strictly smaller graph.
                index();
                return false;
            }
            if (bodies.isEmpty() && aliases == 0) {
                // A raw-fed return/burn pair needs no private intermediate.
                fuel = CountRecoveryFuel.compile(owner.model, compiled.values(), budget);
                if (fuel != null) begin(fuel.recipes());
                return true;
            }
            budget.note("count_recovery", "recipes=" + owner.model.recipes.size() + "->" + compiled.size() +
                    "; macros=" + bodies.size() + "; aliases=" + aliases);
            var retained = retainingView(compiled.values());
            if (reusable && owner.model.recoveryTemplates != null)
                template = owner.model.recoveryTemplates.remember(owner.model, compiled.values(), retained, bodies);
            if (template == null) activate(List.copyOf(compiled.values()), retained);
            else activate(template.recipes, template.retained);
            return true;
        }

        private void index() {
            cursor = 0;
            producers.clear();
            consumers.clear();
            if (opening) ordered.forEach(recipe -> compiled.put(recipe.id(), recipe));
            for (var recipe : compiled.values()) {
                budget.check();
                recipe.inputs().keySet().forEach(key -> consumers.computeIfAbsent(key, unused -> new ArrayList<>()).add(recipe));
                if (!opening) recipe.outputs().keySet().forEach(key -> producers.merge(key, 1, Integer::sum));
            }
            if (opening) return;
            // Prefer internal stages before returns to keep a funded entry.
            ordered = new ArrayList<>(compiled.values());
            ordered.sort(Comparator.comparingInt(recipe -> recipe.outputs().size()));
        }

        private void contract(GraphRecipe<K> first) {
            for (K seam : first.outputs().keySet()) {
                budget.check();
                if (owner.model.goal(seam).signum() != 0 || owner.model.external.contains(seam) ||
                        producers.get(seam) != 1 || first.inputs().containsKey(seam)) continue;
                var exits = consumers.getOrDefault(seam, List.of());
                if (exits.isEmpty()) continue;
                var calls = new ArrayList<Macro<K>>();
                long start = memory, extra = -ports(first);
                for (var last : exits) {
                    budget.check();
                    if (!ordinary(last) || !compiled.containsKey(last.id()) || last.outputs().containsKey(seam)) break;
                    var call = link(first, last, seam, "@recovery/" + stages + "/" + calls.size());
                    if (call == null) break;
                    calls.add(call);
                    extra += ports(call.recipe()) - ports(last);
                }
                if (calls.size() != exits.size()) {
                    releaseTo(start);
                    continue;
                }
                compiled.remove(first.id());
                for (var exit : exits) compiled.remove(exit.id());
                for (var call : calls) add(call);
                stages++;
                // Only the new bodies and net port growth outlive the pass.
                releaseTo(start + 384L * (calls.size() + Math.max(0, extra)));
                return;
            }
        }

        private void open(GraphRecipe<K> first) {
            Set<String> seen = new HashSet<>();
            for (K seam : first.outputs().keySet()) {
                var exits = consumers.getOrDefault(seam, List.of());
                if (first.inputs().containsKey(seam) || exits.isEmpty() ||
                        owner.model.stock.getOrDefault(seam, 0L) == 0 && owner.model.goal(seam).signum() == 0 && exits.size() < 2)
                    continue;
                for (var last : exits) {
                    budget.check();
                    if (!ordinary(last) || last.outputs().containsKey(seam) ||
                            Collections.disjoint(last.outputs().keySet(), first.inputs().keySet()) || !seen.add(last.id())) continue;
                    long start = memory;
                    var call = link(first, last, seam, "@recovery/interface/" + stages++);
                    if (call == null) continue;
                    add(call);
                    releaseTo(start + 896L + 384L * ports(call.recipe()));
                }
            }
        }

        private void add(Macro<K> call) {
            compiled.put(call.recipe().id(), call.recipe());
            bodies.put(call.recipe().id(), call.body());
        }

        private Macro<K> link(GraphRecipe<K> first, GraphRecipe<K> last, K seam, String id) {
            long start = memory;
            if (!reserve(1536L + 768L * (ports(first) + ports(last)))) {
                reusable = false;
                return null;
            }
            long produced = first.outputs().get(seam), consumed = last.inputs().get(seam);
            long gcd = BigInteger.valueOf(produced).gcd(BigInteger.valueOf(consumed)).longValueExact();
            long starts = consumed / gcd, finishes = produced / gcd;
            var summary = SequenceSummary.recipe(first).repeat(starts).then(SequenceSummary.recipe(last).repeat(finishes));
            var inputs = new ArrayList<GraphRecipe.Slot<K>>();
            Map<K, Long> outputs = new LinkedHashMap<>();
            for (K key : summary.keys()) {
                budget.check();
                var input = summary.required(key);
                var output = input.add(summary.delta(key));
                if (input.compareTo(ExactAmounts.LONG_MAX) > 0 || output.compareTo(ExactAmounts.LONG_MAX) > 0) {
                    releaseTo(start);
                    return null;
                }
                if (input.signum() > 0) inputs.add(new GraphRecipe.Slot<>(key, input.longValueExact()));
                if (output.signum() > 0) outputs.put(key, output.longValueExact());
            }
            if (outputs.isEmpty()) { releaseTo(start); return null; }
            while (compiled.containsKey(id)) id += "/";
            var a = bodies.getOrDefault(first.id(), new PlanStep.Batch(first.id(), 1));
            var b = bodies.getOrDefault(last.id(), new PlanStep.Batch(last.id(), 1));
            var body = new PlanStep.Sequence(List.of(PlanStep.repeat(a, BigInteger.valueOf(starts)), PlanStep.repeat(b, BigInteger.valueOf(finishes))));
            return new Macro<>(new GraphRecipe<>(id, id, inputs, outputs), body);
        }
    }

    private static long ports(GraphRecipe<?> recipe) {
        return (long) recipe.inputs().size() + recipe.outputs().size();
    }

    private boolean reserve(long bytes) {
        if (!budget.tryReserve(bytes)) return false;
        memory += bytes;
        return true;
    }

    private void releaseTo(long retained) {
        budget.release(memory - retained);
        memory = retained;
    }

    private void activate(List<GraphRecipe<K>> complete, Collection<GraphRecipe<K>> retained) {
        if (retained.size() < complete.size()) candidates.addLast(retained);
        candidates.addLast(complete);
        interfaces = complete;
        fuel = CountRecoveryFuel.compile(owner.model, complete, budget);
        begin(fuel == null ? candidates.removeFirst() : fuel.recipes());
    }

    /** Prefer equal-cost returning exits, without excluding any original plan. */
    private Collection<GraphRecipe<K>> retainingView(Collection<GraphRecipe<K>> recipes) {
        Map<Map<K, Long>, Map<K, List<GraphRecipe<K>>>> groups = new HashMap<>();
        for (var recipe : recipes) if (ordinary(recipe)) {
            budget.check();
            var index = groups.computeIfAbsent(recipe.inputs(), unused -> new HashMap<>());
            for (K key : recipe.outputs().keySet()) index.computeIfAbsent(key, unused -> new ArrayList<>()).add(recipe);
        }
        Set<String> omitted = new HashSet<>();
        for (var first : recipes) if (ordinary(first)) {
            budget.check();
            var index = groups.get(first.inputs());
            List<GraphRecipe<K>> matching = null;
            for (K key : first.outputs().keySet()) {
                var options = index.get(key);
                if (matching == null || options.size() < matching.size()) matching = options;
            }
            if (matching == null) continue;
            for (var other : matching) {
                budget.check();
                if (first == other || omitted.contains(other.id()) || first.outputs().equals(other.outputs())) continue;
                if (first.outputs().entrySet().stream().allMatch(e -> other.outputs().getOrDefault(e.getKey(), 0L) >= e.getValue())) {
                    omitted.add(first.id());
                    break;
                }
            }
        }
        if (!omitted.isEmpty()) budget.note("count_recovery", "returning_candidate; optional_exits_deferred=" + omitted.size());
        return recipes.stream().filter(recipe -> !omitted.contains(recipe.id())).toList();
    }

    private void begin(Collection<GraphRecipe<K>> recipes) {
        expanded = false;
        GraphCompiler<K> compiler = template == null ? null : template.compiler(recipes);
        if (compiler == null) compiler = owner.model.derivedCompiler(List.copyOf(recipes));
        search = new IntegerCountSearch<>(compiler, owner.target, owner.amount,
                pricedFuel && fuel != null ? fuel.pricedStock() : entryActive ? entryStock : owner.stock,
                owner.seeds, owner.external, Set.of(), owner.preserve, owner.force, budget, owner.started, null, false);
        if (fuel == null) search.importProgramConflicts(owner.model, bodies, owner.knownChoices());
    }

    private static boolean ordinary(GraphRecipe<?> recipe) {
        return recipe.configurationInputs().isEmpty() && recipe.reusableInputs().isEmpty();
    }

    private boolean beginEntry() {
        entryTried = true;
        entry = CountChainSchedule.entries(owner.model, budget);
        return false;
    }

    private boolean activateEntry() {
        if (entryActive) return false;
        if (entryStock == null) return false;
        entryActive = true;
        fuel.initialStock(entryStock);
        return true;
    }

    boolean step() {
        if (discovery != null) {
            if (!discovery.step()) return false;
            discovery = null;
            return search == null;
        }
        if (search == null) return true;
        if (entry != null && entryStock == null) {
            if (!entry.step()) return false;
            entryStock = entry.entryStock();
            if (entryStock == null) { entry.close(); entry = null; }
            else budget.note("count_recovery_entries", "original_prefix_verified; stocked_phase_returns");
            return search.result() != null && search.result().feasible() ? afterFixed() : next();
        }
        if (allocation != null) {
            try (var costs = budget.trace(PlanningCostTrace.Stage.RESTORE)) {
                if (!allocation.step()) return false;
                var candidate = allocation.result();
                boolean repaired = allocation.isRepair();
                allocation.close();
                allocation = null;
                if (candidate != null) return publish(candidate);
                if (!repaired) return afterFixed();
                if (entryActive && !pricedFuel) {
                    entryActive = false;
                    fuel.initialStock(owner.model.stock);
                }
            }
            return next();
        }

        if (!search.step()) return false;
        if (search.terminalLimit() != null && budget.workRejected()) throw search.terminalLimit();
        var plan = search.result();
        if (plan == null || !plan.feasible()) return next();
        if (fuel == null) {
            try (var costs = budget.trace(PlanningCostTrace.Stage.RESTORE)) {
                return publish(plan.steps());
            }
        }
        allocation = fuel.fixed(plan, bytes -> memory += bytes);
        return false;
    }

    // Keep the submitted count solution live across entry construction and
    // both allocation cursors. Each allocation is scoped to one opening stock.
    private boolean afterFixed() {
        if (!entryTried) return beginEntry();
        if (activateEntry()) {
            expanded = pricedFuel;
            allocation = fuel.fixed(search.result(), bytes -> memory += bytes);
        } else if (pricedFuel || entryActive) {
            allocation = fuel.repair(search.result(), bytes -> memory += bytes);
        } else return next();
        return false;
    }

    private boolean publish(PlanStep candidate) {
        var body = PlanRewrite.batches(candidate, batch -> bodies.containsKey(batch.recipe()) ?
                PlanStep.repeat(bodies.get(batch.recipe()), BigInteger.valueOf(batch.runs())) : batch, budget, bytes -> memory += bytes);
        if (entryActive) {
            budget.reserve(128);
            memory += 128;
            body = new PlanStep.Sequence(List.of(entry.witness(), body));
        }
        witness = body;
        budget.note("count_recovery", "lifted_witness; macros=" + bodies.size());
        search.close();
        search = null;
        return true;
    }

    private boolean next() {
        if (pricedFuel && fuel != null && !entryTried) return beginEntry();
        search.close();
        search = null;
        if (pricedFuel && fuel != null && !entryActive) expanded = activateEntry();
        if (expanded) {
            pricedFuel = false;
            begin(fuel.recipes());
            return false;
        }
        if (fuel != null && !pricedFuel) {
            pricedFuel = true;
            begin(fuel.pricedRecipes());
            return false;
        }
        fuel = null;
        if (entry != null) { entry.close(); entry = null; entryStock = null; entryActive = false; }
        if (!candidates.isEmpty()) begin(candidates.removeFirst());
        else if (interfaces != null) {
            discovery = new Discovery(interfaces);
            interfaces = null;
        } else return true;
        return false;
    }

    PlanStep witness() {
        return witness;
    }

    @Override
    public void close() {
        discovery = null;
        interfaces = null;
        if (allocation != null) { allocation.close(); allocation = null; }
        if (entry != null) { entry.close(); entry = null; }
        if (search != null) search.close();
        search = null;
        budget.release(memory);
        memory = 0;
    }
}
