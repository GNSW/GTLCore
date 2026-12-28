// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.*;
import static org.cgse.core.CapturedProof.*;

/** Independent sufficient proof for forced target turnover. Try to delete
 * firings from the attested word while keeping its gain, mandatory final
 * inventory and fewer than the requested physical outputs. Even reordering
 * and batching this submultiset cannot bypass a contradiction here. */
final class CapturedTurnover {
    private CapturedTurnover() {}

    // The physical fold has already checked all references. A node in this
    // straight-line program may have multiple parents, or none at all.
    private static Map<String, BigInteger> counts(List<Instruction> program, Guard guard) {
        guard.keep(64L + 8L * program.size());
        var copies = new BigInteger[program.size()];
        copies[copies.length - 1] = ONE;
        Map<String, BigInteger> counts = new LinkedHashMap<>();
        for (int i = copies.length - 1; i >= 0; i--) {
            guard.work();
            if (copies[i] == null) continue;
            var op = program.get(i);
            if (op.times() == 0) continue;
            var times = copies[i].multiply(valueOf(op.times()));
            guard.integer(times);
            if (op.kind() == Kind.BATCH) {
                guard.keep(96);
                guard.integer(counts.merge(op.recipe(), times, BigInteger::add));
            }
            for (int child : op.children()) {
                guard.work();
                copies[child] = copies[child] == null ? times : copies[child].add(times);
                guard.integer(copies[child]);
            }
        }
        return counts;
    }

    static boolean indispensable(Witness word, Request request, BigInteger net, BigInteger amount, Guard guard) {
        var caps = counts(word.program(), guard);
        guard.terms(8L + 5L * caps.size());
        var recipes = new ArrayList<GraphRecipe<Integer>>();
        var rows = new ArrayList<CountProof.Row>();
        var debits = new LinkedHashMap<Integer, Map<Integer, BigInteger>>();
        Map<Integer, BigInteger> produced = new LinkedHashMap<>();
        var box = new CountProof.Box(caps.size(), guard::terms);
        for (var entry : caps.entrySet()) {
            int id = recipes.size();
            var recipe = word.recipes().get(entry.getKey());
            recipes.add(recipe);
            if (box.rejects(Map.of(id, ONE), entry.getValue())) return true;
            guard.terms(3L * (recipe.inputs().size() + (long) recipe.executionOutputs().size()));
            // Ignore configuration debits but never credit borrowed tools.
            for (var in : recipe.inputs().entrySet()) {
                long fixed = recipe.configurationInputs().getOrDefault(in.getKey(), 0L);
                debits.computeIfAbsent(in.getKey(), k -> new LinkedHashMap<>()).put(id, valueOf(in.getValue() - fixed));
            }
            for (var out : recipe.executionOutputs().entrySet()) {
                if (out.getKey() == request.target()) produced.put(id, valueOf(out.getValue()));
                debits.computeIfAbsent(out.getKey(), k -> new LinkedHashMap<>())
                        .merge(id, valueOf(-out.getValue()), BigInteger::add);
            }
        }
        rows.add(new CountProof.Row(produced, amount.subtract(ONE)));
        for (var entry : debits.entrySet()) {
            int key = entry.getKey();
            BigInteger before = word.initial().getOrDefault(key, ZERO);
            BigInteger goal = valueOf(request.requiredSeeds().getOrDefault(key, 0L));
            if (key == request.target()) goal = goal.add(amount).max(before.add(net));
            guard.integer(goal);
            rows.add(new CountProof.Row(entry.getValue(), before.subtract(goal)));
        }
        BitSet startup = new BitSet();
        boolean changed;
        do {
            changed = false;
            for (var row : rows) {
                if (box.rejects(row.terms(), row.upper())) return true;
                changed |= box.changed;
            }
            // The first use of a necessary column cannot depend on its
            // own output. Other columns may contribute every positive gain.
            for (int i = 0; i < recipes.size(); i++) {
                guard.work();
                if (startup.get(i) || !box.required(i)) continue;
                startup.set(i);
                for (var input : recipes.get(i).inputs().entrySet()) {
                    guard.work();
                    var need = valueOf(input.getValue()).subtract(word.initial().getOrDefault(input.getKey(), ZERO));
                    guard.integer(need);
                    if (need.signum() <= 0) continue;
                    var terms = debits.get(input.getKey());
                    guard.terms(2L + 2L * terms.size());
                    Map<Integer, BigInteger> gains = new LinkedHashMap<>();
                    for (var e : terms.entrySet()) if (e.getKey() != i && e.getValue().signum() < 0)
                        gains.put(e.getKey(), e.getValue());
                    rows.add(new CountProof.Row(gains, need.negate()));
                    changed = true;
                }
            }
        } while (changed);
        // No implication about gratuitous turnover or global infeasibility.
        return false;
    }
}
