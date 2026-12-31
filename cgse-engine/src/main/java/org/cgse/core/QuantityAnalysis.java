// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Integer supply bounds, exact resource certificates, and continuous prechecks. */
final class QuantityAnalysis<K> {

    private final GraphCompiler<K> compiler;
    private final List<GraphRecipe<K>> recipes;
    private final Map<K, Long> stock, goals;
    private final Set<K> external;
    private final Set<String> excluded;
    private final PlanningBudget budget;
    private final K target;
    private final long amount;
    private int phase = -1;
    private boolean blocked, needsMultipleSources;

    boolean needsMultipleSources() { return needsMultipleSources; }
    private boolean binaryChoices;
    private boolean largeChoices;
    private boolean recoveryChoices;
    private RecipeCountModel<K> model;
    private ExactLinearProgram linear;
    private ContinuousCoverability<K> continuous;
    private ConservationAnalysis<K> conservation;
    private CountBounds bounds;
    private MissingStockAnalysis<K> startup;
    private ReturnedStockBounds<K> returns;
    private BigInteger[] lower;
    private QuantityPotential<K> potential;
    private final boolean forceCraft;

    private static boolean finiteChoices(BigInteger[] lower, BigInteger[] upper) {
        return finiteChoices(lower, upper, BigInteger.valueOf(4096));
    }

    private static boolean finiteChoices(BigInteger[] lower, BigInteger[] upper, BigInteger maximumSpan) {
        int free = 0;
        for (int i = 0; i < lower.length; i++) {
            if (upper[i] == null) return false;
            BigInteger span = upper[i].subtract(lower[i]);
            if (span.signum() == 0) continue;
            if (span.signum() < 0 || maximumSpan != null && span.compareTo(maximumSpan) > 0) return false;
            free++;
        }
        return free >= 4 && free <= (maximumSpan == null ? 512 : 128);
    }

    QuantityAnalysis(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                     Map<K, Long> required, Set<String> excluded, PlanningBudget budget) {
        this(compiler, target, amount, stock, external, required, excluded, budget, false);
    }

    QuantityAnalysis(GraphCompiler<K> compiler, K target, long amount, Map<K, Long> stock, Set<K> external,
                     Map<K, Long> required, Set<String> excluded, PlanningBudget budget, boolean forceCraft) {
        this.compiler = compiler;
        recipes = excluded.isEmpty() ? compiler.catalog() :
                compiler.catalog().stream().filter(r -> !excluded.contains(r.id())).toList();
        this.stock = stock;
        this.external = external;
        this.excluded = excluded;
        this.budget = budget;
        goals = new LinkedHashMap<>(required);
        this.target = target;
        this.amount = amount;
        this.forceCraft = forceCraft;
    }

    boolean step() {
        if (phase == 4) return true;
        if (phase == -1) {
            budget.checkpoint();
            for (var certificate : compiler.quantityCertificates(excluded)) if (deficit(certificate.weights())) return finish(true);
            conservation = new ConservationAnalysis<>(compiler, target, amount, stock, external, goals, excluded, budget, recipes);
            phase = 5;
        }
        // This stage already charges its own step, including the first scan.
        if (phase == 5) {
            if (!conservation.deferForCountBounds()) {
                if (!conservation.step()) return false;
                if (conservation.blocked()) return finish(true);
                needsMultipleSources = conservation.needsMultipleSources(forceCraft);
                conservation = null;
            }
            if (conservation == null) {
                model = RecipeCountModel.forBounds(compiler, target, amount, stock, goals, external, excluded, budget);
                if (model == null) return finish(false);
            }
            startup = new MissingStockAnalysis<>(compiler, target, stock, external, goals.keySet(), excluded, forceCraft, budget);
            phase = 7;
            return false;
        }
        // Use the existing heavy phase, including the ordinary count scout.
        // A declined bounds workspace resumes the same conservation proof
        // directly. Neither case may restart its accumulated work.
        if (phase == 12) return conservation.step() && finish(conservation.blocked());
        if (phase == 8 && conservation != null) {
            if (!conservation.step()) return false;
            if (conservation.blocked()) return finish(true);
            conservation = null;
        }
        budget.check();
        if (phase == 7) {
            if (!startup.step()) return false;
            if (startup.blocked()) return finish(true);
            if (model == null) {
                model = RecipeCountModel.forBounds(compiler, target, amount, stock, goals, external, excluded, budget);
                // Decline optional reordering if the model would crowd out
                // the retained proof. No speculative dense allocation.
                if (model == null || budget.availableBytes() < conservation.workspaceBytes()) return finishBounds();
            }
            if (compiler.mode() == GraphMode.FULL) returns = new ReturnedStockBounds<>(model);
            phase = 10;
        }
        if (phase == 10) {
            if (returns != null && !returns.step()) return false;
            Set<String> unreachable = startup.unreachableRecipes();
            startup.close();
            startup = null;
            List<ExactLinearProgram.Constraint> rows = new ArrayList<>(model.constraints);
            if (returns != null && !returns.cuts().isEmpty()) {
                rows.addAll(returns.cuts());
                budget.note("quantity_returns", "retained_balance_rows=" + returns.cuts().size());
            }
            // A returned credential or catalyst has zero net consumption but
            // still has to exist before its first use. Transitions unreachable
            // even without consuming any input must execute zero times.
            for (int i = 0; i < model.recipes.size(); i++) {
                budget.check();
                if (unreachable.contains(model.recipes.get(i).id()))
                    rows.add(new ExactLinearProgram.Constraint(Map.of(i, BigInteger.ONE), BigInteger.ZERO));
            }
            if (forceCraft && !external.contains(target)) {
                // Stored target items do not fulfill a fresh crafting order.
                // Require gross physical production, not a stronger net-gain
                // assumption that could exclude valid target-recycling routes.
                Map<Integer, BigInteger> fresh = new LinkedHashMap<>();
                for (int i = 0; i < model.recipes.size(); i++) {
                    budget.check();
                    long output = model.recipes.get(i).executionOutputs().getOrDefault(target, 0L);
                    if (output != 0) fresh.put(i, BigInteger.valueOf(output).negate());
                }
                rows.add(new ExactLinearProgram.Constraint(fresh, BigInteger.valueOf(amount).negate()));
            }
            bounds = new CountBounds(model.recipes.size(), rows, budget);
            phase = 6;
            return false;
        }
        if (phase == 6) {
            if (!bounds.step()) return false;
            if (bounds.blocked()) {
                budget.note("quantity_bounds", "proven_blocked; recipes=" + model.recipes.size() + "; keys=" + model.keys.size());
                return finish(true);
            }
            lower = bounds.lowerBounds();
            phase = 11;
        }
        if (phase == 11) {
            if (returns != null) {
                if (!returns.prefixStep(lower)) return false;
                if (returns.prefixBlocked()) {
                    budget.note("quantity_returns", "proven_blocked; return prefix");
                    return finish(true);
                }
            }
            BigInteger[] low = lower, high = bounds.upperBounds();
            lower = null;
            binaryChoices = CountPartition.binaryChoices(low, high, 8) || finiteChoices(low, high);
            // A single final product can demand enormous intermediate batches.
            // Scout their finite count domains too; the raw graph may shrink
            // through recovery macros before the dense solver's size limits.
            largeChoices = finiteChoices(low, high, null) &&
                    Arrays.stream(high).anyMatch(value -> value != null && value.bitLength() >= 16);
            recoveryChoices = !binaryChoices && !largeChoices && CountRecoveryShape.compact(model, low, high, budget);
            bounds.close();
            bounds = null;
            if (returns != null) { returns.close(); returns = null; }
            if ((model.recipes.size() > 192 || model.keys.size() > 128) && !binaryChoices && !largeChoices && !recoveryChoices &&
                    !QuantityPotential.applicable(model, target, budget)) return finishBounds();
            // Keep the exact model, but let the caller try cheap executable
            // witnesses before paying for simplex and continuous coverability.
            phase = 8;
            return false;
        }
        if (phase == 8) {
            if (model.recipes.size() > 192 || model.keys.size() > 128) {
                if (!QuantityPotential.applicable(model, target, budget)) return finish(false);
                potential = new QuantityPotential<>(model, target, recipes, budget);
                phase = 9;
                return false;
            }
            linear = new ExactLinearProgram(model.recipes.size(), model.constraints, model.objective(false), budget);
            phase = 2;
            return false;
        }
        if (phase == 2) {
            if (!linear.step()) return false;
            if (linear.result() == ExactLinearProgram.Result.INFEASIBLE) {
                var weights = model.certificate(linear.certificate());
                if (deficit(weights) && valid(weights)) return certified(weights);
                return finish(false);
            }
            if (linear.result() != ExactLinearProgram.Result.OPTIMAL) return finish(false);
            continuous = new ContinuousCoverability<>(model, budget);
            phase = 3;
            return false;
        }
        if (phase == 3) {
            if (!continuous.step()) return false;
            return finish(continuous.result() == ContinuousCoverability.Result.BLOCKED);
        }
        if (phase == 9) {
            if (!potential.step()) return false;
            var weights = potential.certificate();
            // QuantityPotential receives the exact current goals and stock.
            // It checked the strict deficit and every allowed recipe. Only
            // cache hits on a later request require a fresh deficit check.
            return weights.isEmpty() ? finish(false) : certified(weights);
        }
        return true;
    }

    private boolean finishBounds() {
        if (conservation == null) return finish(false);
        if (startup != null) { startup.close(); startup = null; }
        if (model != null) { model.close(); model = null; }
        phase = 12;
        return false;
    }

    private boolean certified(Map<K, BigInteger> weights) {
        finish(true);
        PlanRetention.optional(budget, "quantity_cache", () -> compiler.rememberQuantityCertificate(excluded, weights));
        return true;
    }

    private boolean deficit(Map<K, BigInteger> weights) {
        BigInteger available = BigInteger.ZERO, required = BigInteger.ZERO;
        for (var entry : weights.entrySet()) {
            budget.check();
            K key = entry.getKey();
            BigInteger weight = entry.getValue();
            if (weight.signum() < 0 || external.contains(key) && weight.signum() != 0) return false;
            available = available.add(weight.multiply(PlanningInventory.exactAmount(stock, key)));
            required = required.add(weight.multiply(goal(key)));
        }
        return available.compareTo(required) < 0;
    }

    private boolean valid(Map<K, BigInteger> weights) {
        // Check every allowed effective recipe, including sources outside the
        // projected model. The certificate is independent of the simplex basis.
        for (GraphRecipe<K> recipe : recipes) {
            BigInteger delta = BigInteger.ZERO;
            for (var weight : weights.entrySet()) {
                budget.check();
                delta = delta.add(weight.getValue().multiply(RecipeCountModel.delta(recipe, weight.getKey())));
            }
            if (delta.signum() > 0) return false;
        }
        return true;
    }

    private BigInteger goal(K key) {
        BigInteger value = BigInteger.valueOf(goals.getOrDefault(key, 0L));
        return key.equals(target) ? value.add(BigInteger.valueOf(amount)) : value;
    }

    private boolean finish(boolean value) {
        blocked = value;
        phase = 4;
        if (linear != null) linear.close();
        if (continuous != null) continuous.close();
        if (conservation != null) conservation.close();
        if (model != null) model.close();
        if (bounds != null) bounds.close();
        if (startup != null) startup.close();
        if (returns != null) returns.close();
        if (potential != null) potential.close();
        startup = null;
        return true;
    }

    boolean blocked() {
        if (phase != 4) throw new IllegalStateException("Quantity analysis is incomplete");
        return blocked;
    }

    SupplySchedule<K> takeProposal() {
        return conservation == null ? null : conservation.takeProposal(forceCraft);
    }

    boolean readyForHeavyAnalysis() {
        return phase == 8;
    }

    boolean scoutCountsBeforeHeavyAnalysis() {
        // The sparse resource proof is optional. Its admission must not recruit
        // an unrelated count scout ahead of an executable stock path.
        return phase == 8 && (binaryChoices || largeChoices || recoveryChoices || model.recipes.size() <= 192 && model.keys.size() <= 128);
    }

    long quickSearchAllowance() {
        // Give inexpensive executable paths the work we would otherwise spend
        // on this optional proof before beginning its bounded search.
        return scoutCountsBeforeHeavyAnalysis() ? Math.min(16_384L, budget.remainingWork() / 8) : QuantityPotential.workAllowance(budget);
    }

    boolean sparsePotential() {
        return phase == 9 || phase == 8 && !binaryChoices && !largeChoices && !recoveryChoices &&
                (model.recipes.size() > 192 || model.keys.size() > 128);
    }

    boolean heavyAnalysisActive() {
        return phase == 8 || phase == 2 || phase == 3 || phase == 9;
    }

    boolean hasBinaryChoices() {
        return phase == 8 && binaryChoices;
    }

    boolean hasLargeChoices() {
        return phase == 8 && largeChoices;
    }

    void discard() {
        if (phase != 4) finish(false);
    }
}
