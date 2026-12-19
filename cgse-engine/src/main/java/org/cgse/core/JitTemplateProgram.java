// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable coefficients for one verified period. Neither the order's inventory
 * nor any provider is captured. The original first recipe stays first, so the
 * same host grant can be used after any legal shrink.
 */
record JitTemplateProgram<K>(JitPeriodTemplate.Compact<K> original, PlanStep.Sequence grouped,
                             JitPeriodTemplate.Compact<K> alternative, List<Candidate<K>> alternatives) {
    record Candidate<K>(PlanStep.Sequence body, JitPeriodTemplate.Compact<K> guard) {}

    JitTemplateProgram {
        alternatives = List.copyOf(alternatives);
    }

    JitTemplateProgram(JitPeriodTemplate.Compact<K> original, PlanStep.Sequence grouped,
                       JitPeriodTemplate.Compact<K> alternative) {
        this(original, grouped, alternative, grouped == null ? List.of() : List.of(new Candidate<>(grouped, alternative)));
    }

    static <K> JitTemplateProgram<K> compile(PlanStep.Sequence body, Map<String, GraphRecipe<K>> recipes) {
        return compile(body, recipes, false);
    }

    static <K> JitTemplateProgram<K> compile(PlanStep.Sequence body, Map<String, GraphRecipe<K>> recipes,
                                             boolean advanced) {
        var original = JitPeriodTemplate.compile(body, recipes).compact();
        var counts = new LinkedHashMap<String, Long>();
        long ports = 0;
        for (var step : body.children()) {
            var batch = (PlanStep.Batch) step;
            long before = counts.getOrDefault(batch.recipe(), 0L);
            if (before > Long.MAX_VALUE - batch.runs()) return new JitTemplateProgram<>(original, null, null);
            counts.put(batch.recipe(), before + batch.runs());
            if (advanced) {
                var recipe = recipes.get(batch.recipe());
                if (!recipe.configurationInputs().isEmpty() || batch.runs() == 0)
                    return new JitTemplateProgram<>(original, null, null);
                ports += (long) recipe.inputs().size() + recipe.outputs().size();
            }
        }
        int size = body.children().size();
        if (counts.size() < 2) return new JitTemplateProgram<>(original, null, null);
        // A full candidate scan stays within one additional short-period port
        // and block budget. Keep the existing grouped candidate at the boundary.
        int budget = advanced ? (int) Math.min(4, Math.min(JitPeriodTemplate.MAX_BLOCKS / size, 512 / ports)) : 0;
        // Folding non-adjacent occurrences is an optional reordering, never an
        // inference from net balance. Certify its full prefix and peak separately.
        PlanStep.Sequence grouped = null;
        JitPeriodTemplate.Compact<K> alternative = null;
        if (counts.size() < size) {
            var blocks = new ArrayList<PlanStep>(counts.size());
            counts.forEach((id, count) -> blocks.add(new PlanStep.Batch(id, count)));
            grouped = new PlanStep.Sequence(blocks);
            alternative = JitPeriodTemplate.compile(grouped, recipes).compact();
        }
        if (budget == 0 || size <= 2 || (grouped != null && budget == 1))
            return new JitTemplateProgram<>(original, grouped, alternative);
        var candidates = new ArrayList<Candidate<K>>(budget);
        if (grouped != null) {
            candidates.add(new Candidate<>(grouped, alternative));
            // Moving only one repeat can leave a necessary replenishment
            // between two other uses of a scarce resource.
            var previous = new LinkedHashMap<String, Integer>();
            for (int i = 0; i < size && candidates.size() < budget; i++) {
                var batch = (PlanStep.Batch) body.children().get(i);
                Integer index = previous.put(batch.recipe(), i);
                if (index == null) continue;
                var blocks = new ArrayList<>(body.children());
                var first = (PlanStep.Batch) blocks.get(index);
                // The total for each recipe was checked above.
                blocks.set(index, new PlanStep.Batch(batch.recipe(), first.runs() + batch.runs()));
                blocks.remove(i);
                addDistinct(body, blocks, candidates, recipes);
            }
        }
        // Rotate the tail only. An alternative must never change the
        // binding to which the runtime's first preflight applies.
        for (int shift : new int[]{-1, 1}) {
            if (candidates.size() >= budget) break;
            var blocks = new ArrayList<>(body.children());
            Collections.rotate(blocks.subList(1, size), shift);
            addDistinct(body, blocks, candidates, recipes);
        }
        return new JitTemplateProgram<>(original, grouped, alternative, candidates);
    }

    private static <K> void addDistinct(PlanStep.Sequence original, List<PlanStep> blocks,
                                        List<Candidate<K>> candidates, Map<String, GraphRecipe<K>> recipes) {
        if (original.children().equals(blocks)) return;
        for (var candidate : candidates) if (candidate.body().children().equals(blocks)) return;
        var body = new PlanStep.Sequence(blocks);
        candidates.add(new Candidate<>(body, JitPeriodTemplate.compile(body, recipes).compact()));
    }
}
