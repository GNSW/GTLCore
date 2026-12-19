// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

/** Construction-time factoring only. Never use plan-node structural equals/hashCode
 * on a DAG, and never visit an iteration to discover its contents. */
final class JitPeriodExtractor {
    private final IdentityHashMap<PlanStep, PlanStep> bodies = new IdentityHashMap<>();
    private final IdentityHashMap<PlanStep, Boolean> visited = new IdentityHashMap<>();
    private int[] prefix = new int[2 * JitPeriodTemplate.MAX_BLOCKS];
    private int remaining = 65_536;
    String reason = "NO_PERIOD";

    // A DAG can encode a huge power as [child, child] at every level.
    // Compare references before any descent, including inside a mixed root.
    PlanStep repeatedChild(PlanStep.Sequence sequence) {
        var parts = sequence.children();
        if (parts.size() < 2 || parts.get(0) instanceof PlanStep.Batch) return sequence;
        var child = parts.get(0);
        for (int i = 1; i < parts.size(); i++) if (parts.get(i) != child) return sequence;
        reason = "SHARED_SEQUENCE";
        return new PlanStep.Repeat(child, parts.size());
    }

    // A partial turn in front of a restored loop must remain outside the
    // multiplier. Inside a Repeat, only a factor of the ENTIRE body is valid.
    PlanStep normalize(PlanStep.Sequence sequence, boolean whole) {
        if (whole) {
            var cached = bodies.get(sequence);
            if (cached != null) return cached;
        }
        var shared = repeatedChild(sequence);
        if (shared != sequence) return shared;
        var word = explicit(sequence);
        if (word == null) return sequence;
        PlanStep result = word;
        var parts = word.children();
        if (parts.size() == 1) result = parts.get(0);
        else if (parts.size() >= 4) {
            int start = 0;
            ArrayList<PlanStep> output = null;
            for (int end = 0; end <= parts.size(); end++) {
                if (end < parts.size() && parts.get(end) instanceof PlanStep.Batch) continue;
                if (whole && end < parts.size()) return sequence;
                Match match = suffix(parts, start, end, whole);
                // One final nonperiodic delivery after the repeated region.
                if (!whole && end - start >= 5 && (match == null || match.start > start)) {
                    Match inner = suffix(parts, start, end - 1, false);
                    if (inner != null && (match == null || inner.length() > match.length())) match = inner;
                }
                // Small incidental repeats in an otherwise unrelated word
                // must not collapse independently dispatchable row positions.
                // Only infer a partial region when it spans a full certificate
                // window. Exact words (including short Repeat bodies) need no
                // such threshold.
                if (match != null && (match.length() == end - start ||
                        !whole && match.length() >= JitPeriodTemplate.MAX_BLOCKS)) {
                    var unit = new PlanStep.Sequence(parts.subList(match.start, match.start + match.width));
                    // Shape identity is independent of the cost of a certificate.
                    // Leave complex periods intact for the background analyzer.
                    var loop = new PlanStep.Repeat(unit, match.length() / match.width);
                    if (match.length() == parts.size()) { result = loop; break; }
                    if (output == null) {
                        output = new ArrayList<>();
                        output.addAll(parts.subList(0, start));
                    }
                    output.addAll(parts.subList(start, match.start));
                    output.add(loop);
                    start = match.end;
                }
                if (output != null) output.addAll(parts.subList(start, Math.min(parts.size(), end + 1)));
                start = end + 1;
            }
            if (output != null) result = FrozenPlanSteps.owned(output);
        }
        if (whole) bodies.put(sequence, result);
        return result;
    }

    /** Flatten explicit concatenations once. Opaque repeats delimit words.
     * A second reference to a sequence is not permission to copy its leaves. */
    private PlanStep.Sequence explicit(PlanStep.Sequence root) {
        var parts = root.children();
        if (!reserve(parts.size())) return null;
        boolean flat = true;
        for (var child : parts) {
            if (child instanceof PlanStep.Sequence || child instanceof PlanStep.Repeat r && r.times() == 1) {
                flat = false;
                break;
            }
        }
        if (flat) return root;
        var stack = new ArrayDeque<PlanStep>();
        var word = new ArrayList<PlanStep>();
        stack.push(root);
        while (!stack.isEmpty()) {
            var step = stack.pop();
            if (step instanceof PlanStep.Sequence s) {
                if (visited.put(s, true) != null) { reason = "SHARED_SEQUENCE"; return null; }
                var children = s.children();
                if (s != root && !reserve(children.size())) return null;
                for (int i = children.size() - 1; i >= 0; i--) stack.push(children.get(i));
            } else if (step instanceof PlanStep.Repeat r && r.times() == 1) {
                if (!reserve(1)) return null;
                stack.push(r.body());
            } else word.add(step);
        }
        return FrozenPlanSteps.owned(word);
    }

    private boolean reserve(int count) {
        if (count > remaining) { reason = "SCAN_LIMIT"; return false; }
        remaining -= count;
        return true;
    }

    private record Match(int start, int end, int width) {
        int length() { return end - start; }
    }

    /** Reverse KMP leaves a restored partial turn at the front. An explicit
     * word has no enclosing Repeat to feed the worker. Grow the failure table
     * only as needed by that already budgeted scan. Repeated bodies themselves
     * can continue long-word analysis off thread. */
    private Match suffix(List<PlanStep> parts, int start, int end, boolean repeated) {
        if (end - start < 4) return null;
        int last = end - 1, width = 1, length = 1, matched = 0;
        int best = 0, unit = 0;
        while (length < end - start) {
            var next = (PlanStep.Batch) parts.get(last - length);
            if (length == prefix.length && !repeated)
                prefix = java.util.Arrays.copyOf(prefix, Math.min(end - start, 2 * prefix.length));
            if (length < prefix.length) {
                while (matched > 0 && !next.equals(parts.get(last - matched))) matched = prefix[matched - 1];
                if (next.equals(parts.get(last - matched))) matched++;
                prefix[length] = matched;
                width = length + 1 - matched;
                if ((repeated && width > JitPeriodTemplate.MAX_BLOCKS) || width > (end - start) / 2) break;
            } else if (!next.equals(parts.get(last - length + width))) break;
            length++;
            if (width >= 2 && length >= 2 * width && length % width == 0) {
                best = length;
                unit = width;
            }
        }
        return best == 0 ? null : new Match(end - best, end, unit);
    }
}
