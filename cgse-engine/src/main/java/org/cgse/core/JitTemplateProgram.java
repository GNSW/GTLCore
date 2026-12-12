// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable coefficients for one verified period. Neither the order's inventory
 * nor any provider is captured. The original first recipe stays first, so the
 * same host grant can be used after any legal shrink.
 */
record JitTemplateProgram<K>(JitPeriodTemplate.Compact<K> original,
                             PlanStep.Sequence grouped, JitPeriodTemplate.Compact<K> alternative) {
    static <K> JitTemplateProgram<K> compile(PlanStep.Sequence body, Map<String, GraphRecipe<K>> recipes) {
        var original = JitPeriodTemplate.compile(body, recipes).compact();
        var counts = new LinkedHashMap<String, Long>();
        for (var step : body.children()) {
            var batch = (PlanStep.Batch) step;
            long before = counts.getOrDefault(batch.recipe(), 0L);
            if (before > Long.MAX_VALUE - batch.runs()) return new JitTemplateProgram<>(original, null, null);
            counts.put(batch.recipe(), before + batch.runs());
        }
        // Folding non-adjacent occurrences is an optional reordering, never an
        // inference from net balance. Certify its full prefix and peak separately.
        if (counts.size() == body.children().size() || counts.size() < 2)
            return new JitTemplateProgram<>(original, null, null);
        var blocks = new ArrayList<PlanStep>(counts.size());
        counts.forEach((id, count) -> blocks.add(new PlanStep.Batch(id, count)));
        var grouped = new PlanStep.Sequence(blocks);
        return new JitTemplateProgram<>(original, grouped, JitPeriodTemplate.compile(grouped, recipes).compact());
    }
}
